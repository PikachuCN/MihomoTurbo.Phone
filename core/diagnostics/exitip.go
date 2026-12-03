package diagnostics

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"

	"mihomoturbo-phone/core/model"
)

const (
	ipRiskCacheTTL        = 10 * time.Minute
	ipRiskCacheMaxEntries = 256
)

var errEndpointDisabled = errors.New("endpoint disabled")

type ipRiskCacheEntry struct {
	raw       exitIPRaw
	fetchedAt time.Time
}

// ProbeExitIP identifies the real egress IP, country, ASN/org, IP type, purity score,
// and risk intelligence through client.
//
// Primary source: Cloudflare trace IP discovery -> https://ip.net.coffee/api/iprisk/{ip}
// (cached in memory for 10 minutes, max 256 entries). Gracefully falls back to
// ipapi.is -> ipinfo.io -> ip-api.com -> cloudflare-trace + offline Country.mmdb.
func (r *Runner) ProbeExitIP(ctx context.Context, client *http.Client, timeout time.Duration) model.ExitIPInfo {
	if client == nil {
		return model.ExitIPInfo{
			RiskTags: []string{},
			Error:    "探测 HTTP 客户端未初始化",
		}
	}
	if timeout <= 0 {
		timeout = 10 * time.Second
	}
	perSource := min(timeout, 6*time.Second)

	ep := r.getEndpoints()

	type probeSource struct {
		name string
		fn   func(context.Context, *http.Client, ProbeEndpoints) (exitIPRaw, error)
	}

	fallbackSources := []probeSource{
		{name: "ipapi.is", fn: r.fetchIPAPIIs},
		{name: "ipinfo.io", fn: r.fetchIPInfo},
		{name: "ip-api.com", fn: r.fetchIPAPICom},
	}

	var (
		raw        exitIPRaw
		lastErr    error
		ok         bool
		triedCount int
	)

	riskBase := strings.TrimSpace(ep.ExitIPRiskURL)
	if riskBase != "" {
		// Step 1: Discover real egress IP with minimal quota usage.
		var discovered exitIPRaw
		if strings.TrimSpace(ep.ExitCFTraceURL) != "" && ctx.Err() == nil {
			sCtx, cancel := context.WithTimeout(ctx, min(perSource, 5*time.Second))
			got, err := r.fetchCloudflareTrace(sCtx, client, ep)
			cancel()
			if err == nil && strings.TrimSpace(got.IP) != "" {
				got.Provider = "cloudflare-trace"
				discovered = got
			} else if err != nil {
				lastErr = fmt.Errorf("cloudflare-trace: %w", err)
			}
		}

		if discovered.IP == "" {
			for i, src := range fallbackSources {
				if ctx.Err() != nil {
					lastErr = ctx.Err()
					break
				}
				triedCount = i + 1
				sCtx, cancel := context.WithTimeout(ctx, perSource)
				got, err := src.fn(sCtx, client, ep)
				cancel()
				if err == nil && strings.TrimSpace(got.IP) != "" {
					got.Provider = src.name
					discovered = got
					break
				}
				if err != nil && !errors.Is(err, errEndpointDisabled) {
					lastErr = fmt.Errorf("%s: %w", src.name, err)
				}
			}
		}

		// Step 2: Query https://ip.net.coffee/api/iprisk/{ip} as the primary purity & risk source.
		if discovered.IP != "" && ctx.Err() == nil {
			sCtx, cancel := context.WithTimeout(ctx, perSource)
			riskRaw, err := r.fetchIPNetCoffee(sCtx, client, ep, discovered.IP)
			cancel()
			if err == nil {
				// Preserve actual observed egress IP (ip.net.coffee caches by /24 CIDR).
				riskRaw.IP = strings.TrimSpace(discovered.IP)
				mergeExitIPRawFallback(&riskRaw, discovered)
				riskRaw.Provider = "ip.net.coffee"
				raw = riskRaw
				ok = true
			} else {
				lastErr = fmt.Errorf("ip.net.coffee: %w", err)
				if discovered.Provider == "cloudflare-trace" {
					for i := triedCount; i < len(fallbackSources); i++ {
						if ctx.Err() != nil {
							break
						}
						src := fallbackSources[i]
						sCtx, cancel := context.WithTimeout(ctx, perSource)
						got, fbErr := src.fn(sCtx, client, ep)
						cancel()
						if fbErr == nil && strings.TrimSpace(got.IP) != "" {
							got.Provider = src.name
							raw = got
							ok = true
							break
						}
						if fbErr != nil && !errors.Is(fbErr, errEndpointDisabled) {
							lastErr = fmt.Errorf("%s: %w", src.name, fbErr)
						}
					}
				}
				if !ok {
					raw = discovered
					ok = true
				}
			}
		} else if discovered.IP != "" {
			raw = discovered
			ok = true
		}
	} else {
		sources := append(fallbackSources, probeSource{name: "cloudflare-trace", fn: r.fetchCloudflareTrace})
		for _, src := range sources {
			if ctx.Err() != nil {
				lastErr = ctx.Err()
				break
			}
			sCtx, cancel := context.WithTimeout(ctx, perSource)
			got, err := src.fn(sCtx, client, ep)
			cancel()
			if err == nil && strings.TrimSpace(got.IP) != "" {
				raw = got
				raw.Provider = src.name
				ok = true
				break
			}
			if err != nil && !errors.Is(err, errEndpointDisabled) {
				lastErr = fmt.Errorf("%s: %w", src.name, err)
			}
		}
	}

	if !ok {
		errMsg := "所有出口 IP 探测源均不可用"
		if lastErr != nil {
			errMsg = lastErr.Error()
		}
		return model.ExitIPInfo{
			RiskTags: []string{},
			Error:    errMsg,
		}
	}

	return r.classifyExitIP(raw)
}

type exitIPRaw struct {
	IP             string
	CIDR           string
	CountryCode    string
	CountryName    string
	Region         string
	City           string
	ASN            uint
	Org            string
	ISP            string
	CompanyType    string
	ASNType        string
	RPKIStatus     string
	RDNS           string
	IsDatacenter   bool
	IsResidential  bool
	IsBroadcast    bool
	HasBroadcast   bool
	IsProxy        bool
	IsVPN          bool
	IsTor          bool
	IsAbuser       bool
	IsCrawler      bool
	IsMobile       bool
	HasRiskFlags   bool
	HasTrustScore  bool
	TrustScore     float64
	AbuserScore    string
	AbuserLevel    string
	RepThreat      int
	AIVerdictLabel string
	ThreatLabels   []string
	Provider       string
}

type flexUint uint

func (u *flexUint) UnmarshalJSON(data []byte) error {
	s := strings.TrimSpace(string(data))
	if s == "" || s == "null" {
		*u = 0
		return nil
	}
	if len(s) >= 2 && s[0] == '"' && s[len(s)-1] == '"' {
		unquoted, err := strconv.Unquote(s)
		if err != nil {
			*u = 0
			return nil
		}
		unquoted = strings.TrimSpace(strings.TrimPrefix(strings.ToUpper(unquoted), "AS"))
		if unquoted == "" {
			*u = 0
			return nil
		}
		n, err := strconv.ParseUint(unquoted, 10, 64)
		if err != nil {
			*u = 0
			return nil
		}
		*u = flexUint(n)
		return nil
	}
	n, err := strconv.ParseUint(s, 10, 64)
	if err != nil {
		f, fErr := strconv.ParseFloat(s, 64)
		if fErr != nil || f <= 0 {
			*u = 0
			return nil
		}
		*u = flexUint(uint(f))
		return nil
	}
	*u = flexUint(n)
	return nil
}

func (r *Runner) fetchIPNetCoffee(ctx context.Context, client *http.Client, ep ProbeEndpoints, targetIP string) (exitIPRaw, error) {
	base := strings.TrimSpace(ep.ExitIPRiskURL)
	if base == "" {
		return exitIPRaw{}, errEndpointDisabled
	}
	parsedIP := net.ParseIP(strings.TrimSpace(targetIP))
	if parsedIP == nil {
		return exitIPRaw{}, fmt.Errorf("invalid IP %q", targetIP)
	}
	cleanIP := parsedIP.String()
	targetURL := strings.TrimRight(base, "/") + "/" + cleanIP

	if cached, ok := r.getCachedIPRisk(targetURL); ok {
		cached.IP = cleanIP
		return cached, nil
	}

	body, status, err := fetchSmallBody(ctx, client, targetURL)
	if err != nil {
		return exitIPRaw{}, err
	}
	if status != http.StatusOK {
		return exitIPRaw{}, fmt.Errorf("HTTP %d", status)
	}

	var payload struct {
		IP             string   `json:"ip"`
		CIDR           string   `json:"cidr"`
		IsBogon        bool     `json:"is_bogon"`
		IsDatacenter   bool     `json:"is_datacenter"`
		IsResidential  bool     `json:"isResidential"`
		IsBroadcast    *bool    `json:"isBroadcast"`
		IsVPN          bool     `json:"is_vpn"`
		IsProxy        bool     `json:"is_proxy"`
		IsTor          bool     `json:"is_tor"`
		IsCrawler      bool     `json:"is_crawler"`
		IsAbuser       bool     `json:"is_abuser"`
		IsMobile       bool     `json:"is_mobile"`
		CompanyType    string   `json:"company_type"`
		CompanyName    string   `json:"company_name"`
		AbuserScore    string   `json:"abuser_score"`
		DatacenterName string   `json:"datacenter_name"`
		ASN            flexUint `json:"asn"`
		ASOrganization string   `json:"asOrganization"`
		Country        string   `json:"country"`
		CountryCode    string   `json:"countryCode"`
		Region         string   `json:"region"`
		City           string   `json:"city"`
		RDNS           string   `json:"rdns"`
		ASNKind        string   `json:"asn_kind"`
		RPKIStatus     string   `json:"rpki_status"`
		TrustScore     *float64 `json:"trust_score"`
		RepThreat      int      `json:"rep_threat"`
		AIVerdict      *struct {
			Label      string `json:"label"`
			Confidence int    `json:"confidence"`
			Reasoning  string `json:"reasoning"`
		} `json:"ai_verdict"`
		Intelligence *struct {
			Threats []struct {
				Label    string `json:"label"`
				Severity string `json:"severity"`
			} `json:"threats"`
			AbuserLevel    string `json:"abuser_level"`
			AbuserScoreRaw string `json:"abuser_score_raw"`
			RepThreat      int    `json:"rep_threat"`
		} `json:"intelligence"`
	}
	if err := json.Unmarshal(body, &payload); err != nil {
		return exitIPRaw{}, err
	}
	if strings.TrimSpace(payload.IP) == "" && payload.TrustScore == nil && payload.ASN == 0 && strings.TrimSpace(payload.CountryCode) == "" {
		return exitIPRaw{}, errors.New("empty iprisk response")
	}

	org := strings.TrimSpace(payload.ASOrganization)
	if org == "" {
		org = strings.TrimSpace(payload.CompanyName)
	}
	if org == "" {
		org = strings.TrimSpace(payload.DatacenterName)
	}
	isp := strings.TrimSpace(payload.CompanyName)
	if isp == "" {
		isp = org
	}

	abuserScore := strings.TrimSpace(payload.AbuserScore)
	abuserLevel := ""
	repThreat := payload.RepThreat
	var threats []string
	if payload.Intelligence != nil {
		if abuserScore == "" {
			abuserScore = strings.TrimSpace(payload.Intelligence.AbuserScoreRaw)
		}
		abuserLevel = strings.ToLower(strings.TrimSpace(payload.Intelligence.AbuserLevel))
		if repThreat == 0 && payload.Intelligence.RepThreat > 0 {
			repThreat = payload.Intelligence.RepThreat
		}
		for _, th := range payload.Intelligence.Threats {
			if lbl := strings.TrimSpace(th.Label); lbl != "" {
				threats = append(threats, lbl)
			}
		}
	}

	aiVerdictLabel := ""
	if payload.AIVerdict != nil {
		aiVerdictLabel = strings.TrimSpace(payload.AIVerdict.Label)
	}

	hasTrust := payload.TrustScore != nil
	trustVal := 0.0
	if hasTrust {
		trustVal = *payload.TrustScore
		if trustVal < 0 {
			trustVal = 0
		}
		if trustVal > 100 {
			trustVal = 100
		}
	}

	isBroadcast := false
	hasBroadcast := payload.IsBroadcast != nil
	if hasBroadcast {
		isBroadcast = *payload.IsBroadcast
	}

	out := exitIPRaw{
		IP:             cleanIP,
		CIDR:           strings.TrimSpace(payload.CIDR),
		CountryCode:    strings.ToUpper(strings.TrimSpace(payload.CountryCode)),
		CountryName:    strings.TrimSpace(payload.Country),
		Region:         strings.TrimSpace(payload.Region),
		City:           strings.TrimSpace(payload.City),
		ASN:            uint(payload.ASN),
		Org:            org,
		ISP:            isp,
		CompanyType:    strings.ToLower(strings.TrimSpace(payload.CompanyType)),
		ASNType:        strings.ToLower(strings.TrimSpace(payload.ASNKind)),
		RPKIStatus:     strings.ToLower(strings.TrimSpace(payload.RPKIStatus)),
		RDNS:           strings.TrimSpace(payload.RDNS),
		IsDatacenter:   payload.IsDatacenter,
		IsResidential:  payload.IsResidential,
		IsBroadcast:    isBroadcast,
		HasBroadcast:   hasBroadcast,
		IsProxy:        payload.IsProxy,
		IsVPN:          payload.IsVPN,
		IsTor:          payload.IsTor,
		IsAbuser:       payload.IsAbuser,
		IsCrawler:      payload.IsCrawler,
		IsMobile:       payload.IsMobile,
		HasRiskFlags:   true,
		HasTrustScore:  hasTrust,
		TrustScore:     trustVal,
		AbuserScore:    abuserScore,
		AbuserLevel:    abuserLevel,
		RepThreat:      repThreat,
		AIVerdictLabel: aiVerdictLabel,
		ThreatLabels:   threats,
		Provider:       "ip.net.coffee",
	}

	r.setCachedIPRisk(targetURL, out)
	return out, nil
}

func (r *Runner) getCachedIPRisk(key string) (exitIPRaw, bool) {
	r.ipRiskMu.RLock()
	defer r.ipRiskMu.RUnlock()
	if r.ipRiskCache == nil {
		return exitIPRaw{}, false
	}
	entry, ok := r.ipRiskCache[key]
	if !ok || time.Since(entry.fetchedAt) > ipRiskCacheTTL {
		return exitIPRaw{}, false
	}
	cp := entry.raw
	if len(entry.raw.ThreatLabels) > 0 {
		cp.ThreatLabels = append([]string(nil), entry.raw.ThreatLabels...)
	}
	return cp, true
}

func (r *Runner) setCachedIPRisk(key string, raw exitIPRaw) {
	r.ipRiskMu.Lock()
	defer r.ipRiskMu.Unlock()
	if r.ipRiskCache == nil {
		r.ipRiskCache = make(map[string]ipRiskCacheEntry)
	}
	now := time.Now()
	if len(r.ipRiskCache) >= ipRiskCacheMaxEntries {
		for k, v := range r.ipRiskCache {
			if now.Sub(v.fetchedAt) > ipRiskCacheTTL {
				delete(r.ipRiskCache, k)
			}
		}
		for len(r.ipRiskCache) >= ipRiskCacheMaxEntries {
			oldestKey := ""
			var oldestTime time.Time
			for k, v := range r.ipRiskCache {
				if oldestKey == "" || v.fetchedAt.Before(oldestTime) {
					oldestKey = k
					oldestTime = v.fetchedAt
				}
			}
			if oldestKey == "" {
				break
			}
			delete(r.ipRiskCache, oldestKey)
		}
	}
	cp := raw
	if len(raw.ThreatLabels) > 0 {
		cp.ThreatLabels = append([]string(nil), raw.ThreatLabels...)
	}
	r.ipRiskCache[key] = ipRiskCacheEntry{
		raw:       cp,
		fetchedAt: now,
	}
}

func mergeExitIPRawFallback(dst *exitIPRaw, src exitIPRaw) {
	if dst.CountryCode == "" {
		dst.CountryCode = src.CountryCode
	}
	if dst.CountryName == "" {
		dst.CountryName = src.CountryName
	}
	if dst.Region == "" {
		dst.Region = src.Region
	}
	if dst.City == "" {
		dst.City = src.City
	}
	if dst.ASN == 0 {
		dst.ASN = src.ASN
	}
	if dst.Org == "" {
		dst.Org = src.Org
	}
	if dst.ISP == "" {
		dst.ISP = src.ISP
	}
}

func (r *Runner) fetchIPAPIIs(ctx context.Context, client *http.Client, ep ProbeEndpoints) (exitIPRaw, error) {
	if strings.TrimSpace(ep.ExitIPAPIIsURL) == "" {
		return exitIPRaw{}, errEndpointDisabled
	}
	body, status, err := fetchSmallBody(ctx, client, ep.ExitIPAPIIsURL)
	if err != nil {
		return exitIPRaw{}, err
	}
	if status != http.StatusOK {
		return exitIPRaw{}, fmt.Errorf("HTTP %d", status)
	}

	var payload struct {
		IP           string `json:"ip"`
		IsDatacenter bool   `json:"is_datacenter"`
		IsProxy      bool   `json:"is_proxy"`
		IsVPN        bool   `json:"is_vpn"`
		IsTor        bool   `json:"is_tor"`
		IsAbuser     bool   `json:"is_abuser"`
		IsCrawler    bool   `json:"is_crawler"`
		IsMobile     bool   `json:"is_mobile"`
		Company      struct {
			Name        string `json:"name"`
			Type        string `json:"type"`
			AbuserScore string `json:"abuser_score"`
		} `json:"company"`
		ASN struct {
			ASN  uint   `json:"asn"`
			Org  string `json:"org"`
			Type string `json:"type"`
		} `json:"asn"`
		Location struct {
			CountryCode string `json:"country_code"`
			Country     string `json:"country"`
			State       string `json:"state"`
			City        string `json:"city"`
		} `json:"location"`
	}
	if err := json.Unmarshal(body, &payload); err != nil {
		return exitIPRaw{}, err
	}
	if strings.TrimSpace(payload.IP) == "" {
		return exitIPRaw{}, errors.New("empty IP")
	}

	isp := payload.Company.Name
	if isp == "" {
		isp = payload.ASN.Org
	}
	return exitIPRaw{
		IP:           strings.TrimSpace(payload.IP),
		CountryCode:  strings.ToUpper(strings.TrimSpace(payload.Location.CountryCode)),
		CountryName:  strings.TrimSpace(payload.Location.Country),
		Region:       strings.TrimSpace(payload.Location.State),
		City:         strings.TrimSpace(payload.Location.City),
		ASN:          payload.ASN.ASN,
		Org:          strings.TrimSpace(payload.ASN.Org),
		ISP:          strings.TrimSpace(isp),
		CompanyType:  strings.ToLower(strings.TrimSpace(payload.Company.Type)),
		ASNType:      strings.ToLower(strings.TrimSpace(payload.ASN.Type)),
		AbuserScore:  strings.TrimSpace(payload.Company.AbuserScore),
		IsDatacenter: payload.IsDatacenter,
		IsProxy:      payload.IsProxy,
		IsVPN:        payload.IsVPN,
		IsTor:        payload.IsTor,
		IsAbuser:     payload.IsAbuser,
		IsCrawler:    payload.IsCrawler,
		IsMobile:     payload.IsMobile,
		HasRiskFlags: true,
	}, nil
}

func (r *Runner) fetchIPInfo(ctx context.Context, client *http.Client, ep ProbeEndpoints) (exitIPRaw, error) {
	if strings.TrimSpace(ep.ExitIPInfoURL) == "" {
		return exitIPRaw{}, errEndpointDisabled
	}
	body, status, err := fetchSmallBody(ctx, client, ep.ExitIPInfoURL)
	if err != nil {
		return exitIPRaw{}, err
	}
	if status != http.StatusOK {
		return exitIPRaw{}, fmt.Errorf("HTTP %d", status)
	}

	var payload struct {
		IP      string `json:"ip"`
		Country string `json:"country"`
		Region  string `json:"region"`
		City    string `json:"city"`
		Org     string `json:"org"`
	}
	if err := json.Unmarshal(body, &payload); err != nil {
		return exitIPRaw{}, err
	}
	if strings.TrimSpace(payload.IP) == "" {
		return exitIPRaw{}, errors.New("empty IP")
	}

	asn, org := splitASOrg(payload.Org)
	return exitIPRaw{
		IP:          strings.TrimSpace(payload.IP),
		CountryCode: strings.ToUpper(strings.TrimSpace(payload.Country)),
		Region:      strings.TrimSpace(payload.Region),
		City:        strings.TrimSpace(payload.City),
		ASN:         asn,
		Org:         org,
		ISP:         org,
	}, nil
}

func (r *Runner) fetchIPAPICom(ctx context.Context, client *http.Client, ep ProbeEndpoints) (exitIPRaw, error) {
	if strings.TrimSpace(ep.ExitIPAPIComURL) == "" {
		return exitIPRaw{}, errEndpointDisabled
	}
	body, status, err := fetchSmallBody(ctx, client, ep.ExitIPAPIComURL)
	if err != nil {
		return exitIPRaw{}, err
	}
	if status != http.StatusOK {
		return exitIPRaw{}, fmt.Errorf("HTTP %d", status)
	}

	var payload struct {
		Status      string `json:"status"`
		Message     string `json:"message"`
		Query       string `json:"query"`
		Country     string `json:"country"`
		CountryCode string `json:"countryCode"`
		RegionName  string `json:"regionName"`
		City        string `json:"city"`
		ISP         string `json:"isp"`
		Org         string `json:"org"`
		AS          string `json:"as"`
		Hosting     bool   `json:"hosting"`
		Proxy       bool   `json:"proxy"`
	}
	if err := json.Unmarshal(body, &payload); err != nil {
		return exitIPRaw{}, err
	}
	if payload.Status != "" && !strings.EqualFold(payload.Status, "success") {
		return exitIPRaw{}, fmt.Errorf("ip-api status %s: %s", payload.Status, payload.Message)
	}
	if strings.TrimSpace(payload.Query) == "" {
		return exitIPRaw{}, errors.New("empty IP")
	}

	asn, asOrg := splitASOrg(payload.AS)
	org := strings.TrimSpace(payload.Org)
	if org == "" {
		org = asOrg
	}
	return exitIPRaw{
		IP:           strings.TrimSpace(payload.Query),
		CountryCode:  strings.ToUpper(strings.TrimSpace(payload.CountryCode)),
		CountryName:  strings.TrimSpace(payload.Country),
		Region:       strings.TrimSpace(payload.RegionName),
		City:         strings.TrimSpace(payload.City),
		ASN:          asn,
		Org:          org,
		ISP:          strings.TrimSpace(payload.ISP),
		IsDatacenter: payload.Hosting,
		IsProxy:      payload.Proxy,
		HasRiskFlags: true,
	}, nil
}

func (r *Runner) fetchCloudflareTrace(ctx context.Context, client *http.Client, ep ProbeEndpoints) (exitIPRaw, error) {
	if strings.TrimSpace(ep.ExitCFTraceURL) == "" {
		return exitIPRaw{}, errEndpointDisabled
	}
	body, status, err := fetchSmallBody(ctx, client, ep.ExitCFTraceURL)
	if err != nil {
		return exitIPRaw{}, err
	}
	if status != http.StatusOK {
		return exitIPRaw{}, fmt.Errorf("HTTP %d", status)
	}

	kv := parseCFTrace(string(body))
	ip := strings.TrimSpace(kv["ip"])
	if ip == "" {
		return exitIPRaw{}, errors.New("trace missing ip")
	}
	return exitIPRaw{
		IP:          ip,
		CountryCode: strings.ToUpper(strings.TrimSpace(kv["loc"])),
	}, nil
}

func (r *Runner) classifyExitIP(raw exitIPRaw) model.ExitIPInfo {
	info := model.ExitIPInfo{
		IP:           strings.TrimSpace(raw.IP),
		CIDR:         strings.TrimSpace(raw.CIDR),
		CountryCode:  model.NormalizeCountryCode(raw.CountryCode),
		CountryName:  strings.TrimSpace(raw.CountryName),
		Region:       strings.TrimSpace(raw.Region),
		City:         strings.TrimSpace(raw.City),
		ASN:          raw.ASN,
		Org:          strings.TrimSpace(raw.Org),
		ISP:          strings.TrimSpace(raw.ISP),
		IsDatacenter: raw.IsDatacenter,
		IsProxy:      raw.IsProxy,
		IsVPN:        raw.IsVPN,
		IsTor:        raw.IsTor,
		IsAbuser:     raw.IsAbuser,
		IsCrawler:    raw.IsCrawler,
		IsMobile:     raw.IsMobile,
		IsBroadcast:  raw.IsBroadcast,
		AbuserScore:  strings.TrimSpace(raw.AbuserScore),
		RepThreat:    raw.RepThreat,
		CompanyType:  strings.ToLower(strings.TrimSpace(raw.CompanyType)),
		ASNKind:      strings.ToLower(strings.TrimSpace(raw.ASNType)),
		RPKIStatus:   strings.ToLower(strings.TrimSpace(raw.RPKIStatus)),
		RDNS:         strings.TrimSpace(raw.RDNS),
		Provider:     raw.Provider,
		RiskTags:     []string{},
	}

	// Enrich missing country code from local offline Country.mmdb when available.
	if info.CountryCode == "" && info.IP != "" && r.inspector != nil {
		if offlineCC := model.NormalizeCountryCode(r.inspector.LookupCountryCodeOffline(info.IP)); offlineCC != "" {
			info.CountryCode = offlineCC
		}
	}
	if info.CountryName == "" && info.CountryCode != "" {
		info.CountryName = countryNameFromCode(info.CountryCode)
	}
	if info.CountryCode != "" {
		info.CountryNameZh = formatRegionZh(info.CountryCode)
	}

	// Classify IP type (Residential / ISP / Native / Datacenter / Unknown).
	orgBlob := strings.ToLower(info.Org + " " + info.ISP)
	if !raw.HasRiskFlags {
		if looksLikeDatacenter(orgBlob) {
			info.IsDatacenter = true
		}
	}

	hasAnonymizer := info.IsProxy || info.IsVPN || info.IsTor
	switch {
	case info.IsDatacenter || raw.CompanyType == "hosting" || raw.ASNType == "hosting":
		info.IsDatacenter = true
		info.IPType = "Datacenter"
		info.IsNative = false
	case (raw.IsMobile || raw.IsResidential || raw.CompanyType == "isp" || raw.ASNType == "residential") && !hasAnonymizer:
		info.IsResidential = true
		info.IsNative = !info.IsBroadcast
		info.IPType = "Residential"
	case raw.CompanyType == "isp" || raw.ASNType == "isp" || raw.ASNType == "residential" || looksLikeResidentialISP(orgBlob):
		info.IsResidential = !hasAnonymizer && (raw.IsResidential || looksLikeResidentialISP(orgBlob))
		info.IsNative = !hasAnonymizer && !info.IsBroadcast
		if info.IsResidential {
			info.IPType = "Residential"
		} else {
			info.IPType = "ISP"
		}
	case raw.CompanyType == "business" || raw.CompanyType == "education" || raw.CompanyType == "government" || (raw.HasRiskFlags && !info.IsDatacenter && !hasAnonymizer):
		info.IsNative = !hasAnonymizer && !info.IsBroadcast
		if info.IsNative {
			info.IPType = "Native"
		} else {
			info.IPType = "Unknown"
		}
	default:
		info.IPType = "Unknown"
	}

	// Purity score (0..100).
	if raw.HasTrustScore {
		score := raw.TrustScore
		if score < 0 {
			score = 0
		}
		if score > 100 {
			score = 100
		}
		info.TrustScore = round2(score)
		info.PurityScore = round2(score)
	} else {
		score := 65.0
		switch info.IPType {
		case "Residential":
			score = 95.0
		case "ISP":
			score = 88.0
		case "Native":
			score = 82.0
		case "Datacenter":
			score = 55.0
		default:
			score = 65.0
		}
		if info.IsProxy {
			score -= 25.0
		}
		if info.IsVPN {
			score -= 20.0
		}
		if info.IsTor {
			score -= 30.0
		}
		if info.IsAbuser {
			score -= 25.0
		}
		if info.IsCrawler {
			score -= 8.0
		}
		if info.IsBroadcast {
			score -= 10.0
		}
		if info.IsNative && !info.IsDatacenter && !hasAnonymizer && !info.IsAbuser {
			score += 5.0
		}
		if score < 0 {
			score = 0
		}
		if score > 100 {
			score = 100
		}
		info.PurityScore = round2(score)
	}

	info.RiskLevel = deriveRiskLevel(raw, info)
	info.RiskTags = buildRiskTags(raw, info)
	return info
}

func deriveRiskLevel(raw exitIPRaw, info model.ExitIPInfo) string {
	rank := 0 // 0=unset, 1=very_low, 2=low, 3=elevated, 4=high, 5=very_high
	raise := func(level int) {
		if level > rank {
			rank = level
		}
	}

	lvlText := strings.ToLower(strings.TrimSpace(raw.AbuserLevel))
	if lvlText == "" {
		lvlText = extractAbuserLevelFromScore(raw.AbuserScore)
	}
	switch lvlText {
	case "very low", "very_low":
		raise(1)
	case "low":
		raise(2)
	case "elevated", "medium", "moderate":
		raise(3)
	case "high":
		raise(4)
	case "very high", "very_high", "critical":
		raise(5)
	}

	if info.IsTor {
		raise(5)
	}
	if (info.IsProxy && info.IsAbuser) || info.RepThreat >= 60 || (raw.HasTrustScore && info.PurityScore < 35) {
		raise(4)
	}
	if info.IsProxy || info.IsVPN || info.IsAbuser || info.RepThreat >= 25 || (raw.HasTrustScore && info.PurityScore < 55) {
		raise(3)
	}
	if info.IsCrawler || info.IsBroadcast || (raw.HasTrustScore && info.PurityScore < 75) {
		raise(2)
	}
	if rank == 0 {
		switch {
		case info.PurityScore >= 85 && !info.IsDatacenter:
			rank = 1
		case info.PurityScore >= 65:
			rank = 2
		case info.PurityScore >= 45:
			rank = 3
		case info.PurityScore >= 25:
			rank = 4
		default:
			rank = 5
		}
	}

	switch rank {
	case 1:
		return "very_low"
	case 2:
		return "low"
	case 3:
		return "elevated"
	case 4:
		return "high"
	default:
		return "very_high"
	}
}

func extractAbuserLevelFromScore(score string) string {
	s := strings.ToLower(strings.TrimSpace(score))
	if s == "" {
		return ""
	}
	if open := strings.IndexByte(s, '('); open >= 0 {
		if closeIdx := strings.IndexByte(s[open+1:], ')'); closeIdx >= 0 {
			return strings.TrimSpace(s[open+1 : open+1+closeIdx])
		}
	}
	return ""
}

func buildRiskTags(raw exitIPRaw, info model.ExitIPInfo) []string {
	tags := make([]string, 0, 8)
	seen := make(map[string]struct{}, 8)
	add := func(tag string) {
		tag = strings.TrimSpace(tag)
		if tag == "" {
			return
		}
		if _, exists := seen[tag]; exists {
			return
		}
		seen[tag] = struct{}{}
		tags = append(tags, tag)
	}
	hasSubstr := func(sub string) bool {
		for _, t := range tags {
			if strings.Contains(t, sub) {
				return true
			}
		}
		return false
	}

	for _, th := range raw.ThreatLabels {
		add(th)
	}
	if info.IsTor {
		add("Tor 出口")
	}
	if info.IsProxy {
		add("代理特征")
	}
	if info.IsVPN {
		add("VPN 特征")
	}
	if info.IsAbuser && !hasSubstr("滥用") {
		add("历史滥用记录")
	}
	if info.IsCrawler {
		add("爬虫特征")
	}
	if info.IsBroadcast {
		add("广播 IP")
	}
	if info.RepThreat > 0 && !hasSubstr("信誉威胁") {
		add(fmt.Sprintf("信誉威胁值 %d", info.RepThreat))
	}
	if info.RPKIStatus == "invalid" {
		add("RPKI 无效")
	}
	switch strings.ToLower(strings.TrimSpace(raw.AIVerdictLabel)) {
	case "suspicious":
		add("AI 研判可疑")
	case "malicious", "high risk", "high_risk", "risky":
		add("AI 研判高风险")
	}
	return tags
}

func fetchSmallBody(ctx context.Context, client *http.Client, targetURL string) ([]byte, int, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, targetURL, nil)
	if err != nil {
		return nil, 0, err
	}
	req.Header.Set("User-Agent", browserUserAgent)
	req.Header.Set("Accept", "application/json, text/plain, */*")

	resp, err := client.Do(req)
	if err != nil {
		return nil, 0, err
	}
	defer func() { _ = resp.Body.Close() }()

	body, err := io.ReadAll(io.LimitReader(resp.Body, maxSmallBodyBytes))
	if err != nil {
		return nil, resp.StatusCode, err
	}
	return body, resp.StatusCode, nil
}

func splitASOrg(s string) (uint, string) {
	s = strings.TrimSpace(s)
	if s == "" {
		return 0, ""
	}
	parts := strings.SplitN(s, " ", 2)
	if strings.HasPrefix(strings.ToUpper(parts[0]), "AS") {
		numStr := strings.TrimPrefix(strings.ToUpper(parts[0]), "AS")
		if n, err := strconv.ParseUint(numStr, 10, 32); err == nil {
			org := ""
			if len(parts) > 1 {
				org = strings.TrimSpace(parts[1])
			}
			return uint(n), org
		}
	}
	return 0, s
}

func parseCFTrace(body string) map[string]string {
	out := make(map[string]string, 12)
	for _, line := range strings.Split(body, "\n") {
		line = strings.TrimSpace(line)
		if k, v, ok := strings.Cut(line, "="); ok {
			out[strings.TrimSpace(k)] = strings.TrimSpace(v)
		}
	}
	return out
}

func looksLikeDatacenter(org string) bool {
	if org == "" {
		return false
	}
	keywords := []string{
		"amazon", "aws", "google cloud", "google llc", "microsoft", "azure",
		"digitalocean", "vultr", "choopa", "linode", "akamai connected", "hetzner",
		"ovh", "oracle", "alibaba", "aliyun", "tencent", "huawei cloud",
		"cloudflare", "m247", "datacamp", "leaseweb", "psychz", "zenlayer",
		"host", "cloud", "vps", "server", "datacenter", "data center", "cdn",
		"colocation", "racknerd", "bandwagon", "it7", "dmit", "misaka", "xtom",
	}
	for _, kw := range keywords {
		if strings.Contains(org, kw) {
			return true
		}
	}
	return false
}

func looksLikeResidentialISP(org string) bool {
	if org == "" {
		return false
	}
	keywords := []string{
		"comcast", "xfinity", "verizon", "at&t", "charter", "spectrum", "cox communications",
		"t-mobile", "bt group", "virgin media", "deutsche telekom", "vodafone", "orange",
		"telefonica", "ntt communications", "kddi", "softbank bb", "hkt", "pccw", "hkbn",
		"chunghwa", "hinet", "taiwan mobile", "singtel", "starhub", "m1 limited",
		"sk broadband", "kt corporation", "lg uplus", "bell canada", "rogers", "telstra",
		"broadband", "telecom", "communications", "fiber", "cable", "residential",
	}
	for _, kw := range keywords {
		if strings.Contains(org, kw) {
			return true
		}
	}
	return false
}

func countryNameFromCode(cc string) string {
	names := map[string]string{
		"CN": "China",
		"HK": "Hong Kong",
		"MO": "Macao",
		"TW": "Taiwan",
		"JP": "Japan",
		"SG": "Singapore",
		"US": "United States",
		"GB": "United Kingdom",
		"UK": "United Kingdom",
		"DE": "Germany",
		"FR": "France",
		"NL": "Netherlands",
		"KR": "South Korea",
		"CA": "Canada",
		"AU": "Australia",
		"IN": "India",
		"RU": "Russia",
		"TR": "Turkey",
		"CH": "Switzerland",
		"SE": "Sweden",
		"NO": "Norway",
		"FI": "Finland",
		"IT": "Italy",
		"ES": "Spain",
		"BR": "Brazil",
		"AR": "Argentina",
		"MY": "Malaysia",
		"TH": "Thailand",
		"VN": "Vietnam",
		"PH": "Philippines",
		"ID": "Indonesia",
		"AE": "United Arab Emirates",
		"IE": "Ireland",
		"PL": "Poland",
	}
	if name, ok := names[strings.ToUpper(strings.TrimSpace(cc))]; ok {
		return name
	}
	return ""
}
