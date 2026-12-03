package diagnostics

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/metacubex/mihomo/constant"

	"mihomoturbo-phone/core/model"
)

type roundTripFunc func(*http.Request) (*http.Response, error)

func (f roundTripFunc) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

// newHandlerTransport executes an http.Handler purely in-memory without opening TCP sockets,
// preserving full http.Client redirect handling, status codes, headers, and ctx cancellation.
func newHandlerTransport(h http.Handler) http.RoundTripper {
	return roundTripFunc(func(req *http.Request) (*http.Response, error) {
		if err := req.Context().Err(); err != nil {
			return nil, err
		}
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		resp := rec.Result()
		resp.Request = req
		return resp, nil
	})
}

func newHandlerClient(h http.Handler) *http.Client {
	return &http.Client{Transport: newHandlerTransport(h)}
}

type fakeInspector struct {
	status         model.ProxyRuntimeStatus
	cfg            model.MobileConfig
	primaryGroup   string
	groupChains    map[string][]string
	autoSwitch     bool
	runtimeProxies map[string]constant.Proxy
	routeMatchFn   func(host string, port uint16) model.RouteMatchInfo
	offlineGeo     map[string]string
	nodes          []NodeCandidate
	vpns           []VPNCandidate
	targets        []model.DiagnosticsTargetOption
}

func (f *fakeInspector) RuntimeStatus() model.ProxyRuntimeStatus { return f.status }
func (f *fakeInspector) MobileConfig() model.MobileConfig        { return f.cfg }
func (f *fakeInspector) PrimaryGroupName() string {
	if f.primaryGroup != "" {
		return f.primaryGroup
	}
	return groupNameMain
}
func (f *fakeInspector) EffectiveGroupChain(groupName string) (string, []string, bool) {
	ch, ok := f.groupChains[groupName]
	if !ok || len(ch) == 0 {
		return "", nil, false
	}
	return ch[len(ch)-1], append([]string(nil), ch...), true
}
func (f *fakeInspector) HasAutoSwitchGroups() bool { return f.autoSwitch }
func (f *fakeInspector) LookupRuntimeProxy(name, nodeID string) (constant.Proxy, string, bool) {
	if p, ok := f.runtimeProxies[name]; ok {
		return p, name, true
	}
	if p, ok := f.runtimeProxies[nodeID]; ok {
		return p, name, true
	}
	return nil, "", false
}
func (f *fakeInspector) MatchRoute(_ context.Context, host string, port uint16) model.RouteMatchInfo {
	if f.routeMatchFn != nil {
		return f.routeMatchFn(host, port)
	}
	return model.RouteMatchInfo{
		Mode:        "rule",
		RuleType:    "MATCH",
		RuleDisplay: "MATCH",
		TargetGroup: groupNameMain,
		Outbound:    "US-Node-01",
		Chains:      []string{groupNameMain, "US-Node-01"},
		Action:      "proxy",
	}
}
func (f *fakeInspector) LookupCountryCodeOffline(ipStr string) string {
	if f.offlineGeo == nil {
		return ""
	}
	return f.offlineGeo[ipStr]
}
func (f *fakeInspector) FindNodeTarget(id, name string) (NodeCandidate, bool) {
	for _, n := range f.nodes {
		if (id != "" && n.ID == id) || (name != "" && strings.EqualFold(n.Name, name)) {
			return n, true
		}
	}
	return NodeCandidate{}, false
}
func (f *fakeInspector) FindVPNTarget(id, name string) (VPNCandidate, bool) {
	for _, v := range f.vpns {
		if (id != "" && v.ID == id) || (name != "" && strings.EqualFold(v.Name, name)) {
			return v, true
		}
	}
	return VPNCandidate{}, false
}
func (f *fakeInspector) ListTargets() []model.DiagnosticsTargetOption {
	return f.targets
}

func TestExitIPPrimaryNetCoffeeCacheAndClassification(t *testing.T) {
	var netCoffeeHits atomic.Int32
	client := newHandlerClient(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == "/cf-trace":
			_, _ = w.Write([]byte("fl=123\nip=73.15.42.99\nloc=US\n"))
		case strings.HasPrefix(r.URL.Path, "/iprisk/"):
			netCoffeeHits.Add(1)
			// Return a sibling /24 IP to verify observed IP preservation.
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ip":             "73.15.42.1",
				"cidr":           "73.15.42.0/24",
				"isResidential":  true,
				"isBroadcast":    false,
				"is_datacenter":  false,
				"is_proxy":       false,
				"is_vpn":         false,
				"is_tor":         false,
				"is_abuser":      false,
				"company_type":   "isp",
				"company_name":   "Comcast Cable",
				"asn":            "AS7922",
				"asOrganization": "Comcast Cable Communications",
				"country":        "United States",
				"countryCode":    "US",
				"region":         "California",
				"city":           "San Jose",
				"rdns":           "c-73-15-42-99.hsd1.ca.comcast.net",
				"asn_kind":       "residential",
				"rpki_status":    "valid",
				"trust_score":    96.5,
				"rep_threat":     0,
			})
		default:
			http.NotFound(w, r)
		}
	}))

	runner := NewRunner(&fakeInspector{})
	runner.SetEndpoints(ProbeEndpoints{
		ExitCFTraceURL: "http://mock.diag/cf-trace",
		ExitIPRiskURL:  "http://mock.diag/iprisk/",
	})

	info := runner.ProbeExitIP(context.Background(), client, 5*time.Second)
	if info.Error != "" {
		t.Fatalf("unexpected error: %s", info.Error)
	}
	if info.IP != "73.15.42.99" {
		t.Fatalf("expected observed IP 73.15.42.99 preserved, got %q", info.IP)
	}
	if info.CountryCode != "US" || info.CountryNameZh != "美国" {
		t.Fatalf("unexpected country: code=%q zh=%q", info.CountryCode, info.CountryNameZh)
	}
	if !info.IsResidential || !info.IsNative || info.IPType != "Residential" {
		t.Fatalf("unexpected classification: %+v", info)
	}
	if info.ASN != 7922 || info.PurityScore != 96.5 || info.TrustScore != 96.5 || info.Provider != "ip.net.coffee" {
		t.Fatalf("unexpected metadata/score: %+v", info)
	}
	if info.RiskLevel != "very_low" {
		t.Fatalf("expected very_low risk, got %q", info.RiskLevel)
	}
	if info.RiskTags == nil {
		t.Fatalf("expected non-nil RiskTags slice")
	}

	// Second call must hit 10-minute memory cache.
	info2 := runner.ProbeExitIP(context.Background(), client, 5*time.Second)
	if info2.IP != "73.15.42.99" || netCoffeeHits.Load() != 1 {
		t.Fatalf("expected ip.net.coffee cache hit (hits=%d), got %+v", netCoffeeHits.Load(), info2)
	}

	// Verify cache cap strictly <= ipRiskCacheMaxEntries (256).
	for i := 0; i < 300; i++ {
		runner.setCachedIPRisk(fmt.Sprintf("key-%d", i), exitIPRaw{IP: fmt.Sprintf("1.2.3.%d", i%255)})
	}
	runner.ipRiskMu.RLock()
	cacheLen := len(runner.ipRiskCache)
	runner.ipRiskMu.RUnlock()
	if cacheLen > ipRiskCacheMaxEntries {
		t.Fatalf("cache size %d exceeded cap %d", cacheLen, ipRiskCacheMaxEntries)
	}
}

func TestExitIPFallbackChainAndOfflineGeo(t *testing.T) {
	// Case 1: ip.net.coffee 500 -> falls back to ipapi.is with high-risk flags.
	client1 := newHandlerClient(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/cf-trace":
			_, _ = w.Write([]byte("ip=45.33.32.156\nloc=US\n"))
		case "/iprisk/45.33.32.156":
			http.Error(w, "upstream down", http.StatusInternalServerError)
		case "/ipapi":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ip":            "45.33.32.156",
				"is_datacenter": true,
				"is_proxy":      true,
				"is_tor":        true,
				"is_abuser":     true,
				"company":       map[string]any{"name": "Akamai Connected Cloud", "type": "hosting", "abuser_score": "0.12 (High)"},
				"asn":           map[string]any{"asn": 63949, "org": "Linode", "type": "hosting"},
				"location":      map[string]any{"country_code": "US", "country": "United States", "city": "Fremont"},
			})
		default:
			http.NotFound(w, r)
		}
	}))

	runner := NewRunner(&fakeInspector{})
	runner.SetEndpoints(ProbeEndpoints{
		ExitCFTraceURL: "http://mock.diag/cf-trace",
		ExitIPRiskURL:  "http://mock.diag/iprisk/",
		ExitIPAPIIsURL: "http://mock.diag/ipapi",
	})
	info1 := runner.ProbeExitIP(context.Background(), client1, 5*time.Second)
	if info1.Provider != "ipapi.is" || !info1.IsTor || !info1.IsDatacenter || info1.RiskLevel != "very_high" {
		t.Fatalf("expected ipapi.is fallback high risk, got %+v", info1)
	}
	if len(info1.RiskTags) < 3 {
		t.Fatalf("expected rich risk tags, got %v", info1.RiskTags)
	}

	// Case 2: All JSON providers fail -> falls back to cloudflare-trace + offline Country.mmdb enrichment.
	client2 := newHandlerClient(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/cf-trace" {
			_, _ = w.Write([]byte("ip=223.5.5.5\nloc=XX\n"))
			return
		}
		http.Error(w, "unavailable", http.StatusServiceUnavailable)
	}))

	runner2 := NewRunner(&fakeInspector{
		offlineGeo: map[string]string{"223.5.5.5": "CN"},
	})
	runner2.SetEndpoints(ProbeEndpoints{
		ExitCFTraceURL:  "http://mock.diag/cf-trace",
		ExitIPRiskURL:   "http://mock.diag/iprisk/",
		ExitIPAPIIsURL:  "http://mock.diag/ipapi",
		ExitIPInfoURL:   "http://mock.diag/ipinfo",
		ExitIPAPIComURL: "http://mock.diag/ipapicom",
	})
	info2 := runner2.ProbeExitIP(context.Background(), client2, 5*time.Second)
	if info2.IP != "223.5.5.5" || info2.CountryCode != "CN" || info2.CountryNameZh != "中国" || info2.Provider != "cloudflare-trace" {
		t.Fatalf("expected cloudflare-trace + offline GeoIP CN, got %+v", info2)
	}

	// Case 3: ipinfo.io and ip-api.com fallback when ExitIPRiskURL disabled.
	client3 := newHandlerClient(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/ipapi":
			http.Error(w, "rate limited", http.StatusTooManyRequests)
		case "/ipinfo":
			http.Error(w, "rate limited", http.StatusTooManyRequests)
		case "/ipapicom":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"status":      "success",
				"query":       "103.21.244.1",
				"country":     "Japan",
				"countryCode": "JP",
				"regionName":  "Tokyo",
				"city":        "Tokyo",
				"isp":         "NTT Communications",
				"org":         "NTT Communications",
				"as":          "AS2914 NTT Ltd.",
				"hosting":     false,
				"proxy":       false,
			})
		default:
			http.NotFound(w, r)
		}
	}))
	runner3 := NewRunner(&fakeInspector{})
	runner3.SetEndpoints(ProbeEndpoints{
		ExitIPAPIIsURL:  "http://mock.diag/ipapi",
		ExitIPInfoURL:   "http://mock.diag/ipinfo",
		ExitIPAPIComURL: "http://mock.diag/ipapicom",
	})
	info3 := runner3.ProbeExitIP(context.Background(), client3, 5*time.Second)
	if info3.Provider != "ip-api.com" || info3.CountryCode != "JP" || info3.CountryNameZh != "日本" || info3.ASN != 2914 {
		t.Fatalf("expected ip-api.com fallback JP AS2914, got %+v", info3)
	}
}

func TestProbeAIAllStatesAndRouteEnrichment(t *testing.T) {
	client := newHandlerClient(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/chatgpt/trace":
			_, _ = w.Write([]byte("ip=1.1.1.1\nloc=US\n"))
		case "/chatgpt":
			// Simulate Cloudflare JS challenge with supported US region -> unlocked with note.
			w.Header().Set("cf-mitigated", "challenge")
			w.WriteHeader(http.StatusForbidden)
			_, _ = w.Write([]byte("<html>Just a moment...</html>"))
		case "/claude/trace":
			_, _ = w.Write([]byte("ip=1.1.1.1\nloc=HK\n"))
		case "/claude/login":
			w.WriteHeader(http.StatusOK)
		case "/gemini":
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"countryCode":"JP","ok":true}`))
		case "/pplx/trace":
			_, _ = w.Write([]byte("ip=1.1.1.1\nloc=SG\n"))
		case "/pplx":
			w.WriteHeader(http.StatusForbidden)
			_, _ = w.Write([]byte("Sorry, you have been blocked (cf-error-details)"))
		case "/copilot":
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"market":"US"}`))
		default:
			http.NotFound(w, r)
		}
	}))

	runner := NewRunner(&fakeInspector{})
	runner.SetEndpoints(ProbeEndpoints{
		ChatGPTTraceURL:    "http://mock.diag/chatgpt/trace",
		ChatGPTURL:         "http://mock.diag/chatgpt",
		ClaudeTraceURL:     "http://mock.diag/claude/trace",
		ClaudeLoginURL:     "http://mock.diag/claude/login",
		GeminiURL:          "http://mock.diag/gemini",
		PerplexityTraceURL: "http://mock.diag/pplx/trace",
		PerplexityURL:      "http://mock.diag/pplx",
		CopilotURL:         "http://mock.diag/copilot",
	})

	ai := runner.ProbeAI(context.Background(), client, 5*time.Second, func(_ context.Context, host string) (string, string, bool) {
		return "DOMAIN-SUFFIX," + host, "US-AI-01", true
	})

	if ai.ChatGPT.Status != "unlocked" || ai.ChatGPT.Region != "US" || ai.ChatGPT.RegionZh != "美国" || !strings.Contains(ai.ChatGPT.Note, "CF 验证") {
		t.Fatalf("unexpected ChatGPT result: %+v", ai.ChatGPT)
	}
	if ai.Claude.Status != "unsupported" || ai.Claude.Region != "HK" || ai.Claude.RegionZh != "香港" {
		t.Fatalf("unexpected Claude result: %+v", ai.Claude)
	}
	if ai.Gemini.Status != "unlocked" || ai.Gemini.Region != "JP" || ai.Gemini.RegionZh != "日本" || ai.Gemini.Outbound != "US-AI-01" || !ai.Gemini.ViaProxy {
		t.Fatalf("unexpected Gemini result: %+v", ai.Gemini)
	}
	if ai.Perplexity.Status != "blocked" {
		t.Fatalf("unexpected Perplexity result: %+v", ai.Perplexity)
	}
	if ai.Copilot.Status != "unlocked" || ai.Copilot.Region != "US" {
		t.Fatalf("unexpected Copilot result: %+v", ai.Copilot)
	}
}

func TestProbeStreamingAllStates(t *testing.T) {
	client := newHandlerClient(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/nf/non-orig":
			w.WriteHeader(http.StatusNotFound)
		case "/nf/orig":
			w.Header().Set("X-Originating-URL", "https://www.netflix.com/jp-en/title/80057281")
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte("ok"))
		case "/disney":
			http.Redirect(w, r, "/en-jp/home", http.StatusFound)
		case "/en-jp/home":
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte("disney home"))
		case "/youtube":
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"INNERTUBE_CONTEXT_GL":"CN"}`))
		case "/tiktok":
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"region":"US"}`))
		case "/spotify":
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"countryCode":"SG"}`))
		case "/bili":
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"code":-10403,"message":"area limit"}`))
		default:
			http.NotFound(w, r)
		}
	}))

	runner := NewRunner(&fakeInspector{})
	runner.SetEndpoints(ProbeEndpoints{
		NetflixNonOrigURL: "http://mock.diag/nf/non-orig",
		NetflixOrigURL:    "http://mock.diag/nf/orig",
		DisneyURL:         "http://mock.diag/disney",
		YouTubeURL:        "http://mock.diag/youtube",
		TikTokURL:         "http://mock.diag/tiktok",
		SpotifyURL:        "http://mock.diag/spotify",
		BilibiliHKMOTWURL: "http://mock.diag/bili",
	})

	st := runner.ProbeStreaming(context.Background(), client, 5*time.Second, nil)
	if st.Netflix.Status != "originals_only" || st.Netflix.Region != "JP" || st.Netflix.RegionZh != "日本" {
		t.Fatalf("expected Netflix originals_only JP, got %+v", st.Netflix)
	}
	if st.DisneyPlus.Status != "unlocked" || st.DisneyPlus.Region != "JP" {
		t.Fatalf("expected Disney+ unlocked JP, got %+v", st.DisneyPlus)
	}
	if st.YouTube.Status != "blocked" || st.YouTube.Region != "CN" || !strings.Contains(st.YouTube.Note, "送中") {
		t.Fatalf("expected YouTube blocked CN, got %+v", st.YouTube)
	}
	if st.TikTok.Status != "unlocked" || st.TikTok.Region != "US" {
		t.Fatalf("expected TikTok unlocked US, got %+v", st.TikTok)
	}
	if st.Spotify.Status != "unlocked" || st.Spotify.Region != "SG" || st.Spotify.RegionZh != "新加坡" {
		t.Fatalf("expected Spotify unlocked SG, got %+v", st.Spotify)
	}
	if st.BilibiliHKMOTW.Status != "blocked" {
		t.Fatalf("expected Bilibili blocked -10403, got %+v", st.BilibiliHKMOTW)
	}
	if got := countStreamingUnlocked(st); got != 3 {
		t.Fatalf("expected 3 full unlocked streaming platforms (originals_only excluded), got %d", got)
	}
}

func TestMultiGroupExitSlotDeduplicationAndDivergence(t *testing.T) {
	makeMockHandler := func(ip, cc string, trust float64, residential, datacenter bool, hitCounter *atomic.Int32) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			switch {
			case r.URL.Path == "/cf-trace":
				if hitCounter != nil {
					hitCounter.Add(1)
				}
				_, _ = fmt.Fprintf(w, "ip=%s\nloc=%s\n", ip, cc)
			case strings.HasPrefix(r.URL.Path, "/iprisk/"):
				_ = json.NewEncoder(w).Encode(map[string]any{
					"ip":            ip,
					"isResidential": residential,
					"is_datacenter": datacenter,
					"countryCode":   cc,
					"trust_score":   trust,
					"rpki_status":   "valid",
				})
			default:
				w.WriteHeader(http.StatusOK)
				_, _ = w.Write([]byte(`{"countryCode":"US"}`))
			}
		})
	}

	// Case A: All 3 groups point to the SAME leaf node -> strictly 1 Exit IP slot and 1 trace call for exitip.
	var sameHits atomic.Int32
	trSame := newHandlerTransport(makeMockHandler("8.8.4.4", "US", 92, true, false, &sameHits))

	inspSame := &fakeInspector{
		status: model.ProxyRuntimeStatus{Running: true, Mode: "rule", MixedPort: 7890, SelectedNode: "Node-Shared"},
		cfg:    model.DefaultMobileConfig(),
		groupChains: map[string][]string{
			groupNameMain:      {groupNameMain, "Node-Shared"},
			groupNameAI:        {groupNameAI, "Node-Shared"},
			groupNameStreaming: {groupNameStreaming, "Node-Shared"},
		},
	}
	runnerSame := NewRunner(inspSame)
	runnerSame.SetEndpoints(ProbeEndpoints{
		ExitCFTraceURL:       "http://mock.same/cf-trace",
		ExitIPRiskURL:        "http://mock.same/iprisk/",
		ChatGPTTraceURL:      "http://mock.same/ai-trace",
		ChatGPTURL:           "http://mock.same/ok",
		ClaudeTraceURL:       "http://mock.same/ai-trace",
		ClaudeLoginURL:       "http://mock.same/ok",
		GeminiURL:            "http://mock.same/ok",
		PerplexityTraceURL:   "http://mock.same/ai-trace",
		PerplexityURL:        "http://mock.same/ok",
		CopilotURL:           "http://mock.same/ok",
		ActiveProxyTransport: trSame,
	})

	repSame := runnerSame.RunExitRisk(context.Background(), model.DiagnosticsRequest{
		RunID:      "run-same",
		TargetKind: "active",
		TimeoutSec: 5,
	}, nil)
	if repSame.Error != "" {
		t.Fatalf("unexpected error in same-node case: %s", repSame.Error)
	}
	if len(repSame.ExitSlots) != 1 {
		t.Fatalf("expected 1 deduplicated exit slot, got %d: %+v", len(repSame.ExitSlots), repSame.ExitSlots)
	}
	if sameHits.Load() != 1 {
		t.Fatalf("expected exactly 1 Exit IP cf-trace call for deduplicated slot, got %d", sameHits.Load())
	}
	if len(repSame.ExitSlots[0].Roles) != 3 {
		t.Fatalf("expected 3 merged roles on shared slot, got %v", repSame.ExitSlots[0].Roles)
	}
	if repSame.PrimarySlotKey != "main" || repSame.AISlotKey != "main" {
		t.Fatalf("unexpected slot keys: primary=%q ai=%q", repSame.PrimarySlotKey, repSame.AISlotKey)
	}
	if repSame.Verdict != "safe" || repSame.RiskLevel != "low" || !repSame.ManualSelectSafe {
		t.Fatalf("expected safe/low verdict, got verdict=%q risk=%q manualSafe=%v", repSame.Verdict, repSame.RiskLevel, repSame.ManualSelectSafe)
	}

	// Case B: Diverged landing nodes (Main=JP Datacenter 48, AI=US Residential 95, Streaming=SG Residential 88).
	clientMain := newHandlerClient(makeMockHandler("45.76.10.10", "JP", 48, false, true, nil))
	clientAI := newHandlerClient(makeMockHandler("73.20.11.22", "US", 95, true, false, nil))
	clientStream := newHandlerClient(makeMockHandler("118.200.1.5", "SG", 88, true, false, nil))

	inspDiv := &fakeInspector{
		status: model.ProxyRuntimeStatus{Running: true, Mode: "rule", MixedPort: 7890, SelectedNode: "JP-DC"},
		cfg:    model.DefaultMobileConfig(),
		groupChains: map[string][]string{
			groupNameMain:      {groupNameMain, "JP-DC"},
			groupNameAI:        {groupNameAI, "US-Resi"},
			groupNameStreaming: {groupNameStreaming, "SG-Stream"},
		},
		autoSwitch: true,
	}

	runnerDiv := NewRunner(inspDiv)
	runnerDiv.SetEndpoints(ProbeEndpoints{
		ExitCFTraceURL:       "http://mock.div/cf-trace",
		ExitIPRiskURL:        "http://mock.div/iprisk/",
		ChatGPTTraceURL:      "http://mock.div/cf-trace",
		ChatGPTURL:           "http://mock.div/ok",
		ClaudeTraceURL:       "http://mock.div/cf-trace",
		ClaudeLoginURL:       "http://mock.div/ok",
		GeminiURL:            "http://mock.div/ok",
		PerplexityTraceURL:   "http://mock.div/cf-trace",
		PerplexityURL:        "http://mock.div/ok",
		CopilotURL:           "http://mock.div/ok",
		ActiveProxyTransport: clientAI.Transport,
		ProxyClientFactory: func(proxyName string, _ constant.Proxy, _ time.Duration) (*http.Client, func()) {
			switch proxyName {
			case "JP-DC":
				return clientMain, func() {}
			case "US-Resi":
				return clientAI, func() {}
			case "SG-Stream":
				return clientStream, func() {}
			default:
				return clientMain, func() {}
			}
		},
	})

	repDiv := runnerDiv.RunExitRisk(context.Background(), model.DiagnosticsRequest{
		RunID:      "run-div",
		TargetKind: "active",
		TimeoutSec: 5,
	}, nil)
	if len(repDiv.ExitSlots) != 3 {
		t.Fatalf("expected 3 distinct exit slots, got %d: %+v", len(repDiv.ExitSlots), repDiv.ExitSlots)
	}
	if repDiv.PrimarySlotKey != "main" || repDiv.AISlotKey != "ai" {
		t.Fatalf("expected primary=main ai=ai, got primary=%q ai=%q", repDiv.PrimarySlotKey, repDiv.AISlotKey)
	}
	if repDiv.ExitIP.IP != "73.20.11.22" || repDiv.ExitIP.CountryCode != "US" {
		t.Fatalf("expected report.ExitIP anchored on AI slot 73.20.11.22, got %+v", repDiv.ExitIP)
	}
	if repDiv.ManualSelectSafe || repDiv.Verdict != "caution" {
		t.Fatalf("expected ManualSelectSafe=false & caution verdict, got manualSafe=%v verdict=%q", repDiv.ManualSelectSafe, repDiv.Verdict)
	}
}

func TestSiteMatrixStreamingProgressAndRouteWarnings(t *testing.T) {
	tr := newHandlerTransport(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/fail" {
			w.WriteHeader(http.StatusBadGateway)
			return
		}
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte("ok"))
	}))

	overrides := make(map[string]string, 20)
	for _, s := range PresetSites() {
		overrides[s.ID] = "http://mock.site/ok"
	}
	overrides["reddit"] = "http://mock.site/fail"

	insp := &fakeInspector{
		status: model.ProxyRuntimeStatus{Running: true, Mode: "rule", MixedPort: 7890},
		cfg:    model.DefaultMobileConfig(),
		routeMatchFn: func(host string, _ uint16) model.RouteMatchInfo {
			switch host {
			case "www.baidu.com":
				return model.RouteMatchInfo{Mode: "rule", RuleType: "MATCH", RuleDisplay: "MATCH", TargetGroup: groupNameMain, Outbound: "US-01", Chains: []string{groupNameMain, "US-01"}, Action: "proxy"}
			case "www.google.com":
				return model.RouteMatchInfo{Mode: "rule", RuleType: "DOMAIN-SUFFIX", RulePayload: "google.com", RuleDisplay: "DOMAIN-SUFFIX,google.com", TargetGroup: "DIRECT", Outbound: "DIRECT", Chains: []string{"DIRECT"}, Action: "direct"}
			case "weixin.qq.com", "www.taobao.com", "www.bilibili.com", "captive.apple.com":
				return model.RouteMatchInfo{Mode: "rule", RuleType: "DOMAIN-SUFFIX", RulePayload: host, RuleDisplay: "DOMAIN-SUFFIX," + host, TargetGroup: "DIRECT", Outbound: "DIRECT", Chains: []string{"DIRECT"}, Action: "direct"}
			default:
				return model.RouteMatchInfo{Mode: "rule", RuleType: "MATCH", RuleDisplay: "MATCH", TargetGroup: groupNameMain, Outbound: "US-01", Chains: []string{groupNameMain, "US-01"}, Action: "proxy"}
			}
		},
	}

	runner := NewRunner(insp)
	runner.SetEndpoints(ProbeEndpoints{
		SiteURLOverrides:     overrides,
		ActiveProxyTransport: tr,
	})

	var mu sync.Mutex
	var events []model.DiagnosticsProgressEvent
	rep := runner.RunSiteMatrix(context.Background(), model.DiagnosticsRequest{
		RunID:      "site-run-1",
		TargetKind: "active",
		TimeoutSec: 5,
	}, func(ev model.DiagnosticsProgressEvent) {
		mu.Lock()
		events = append(events, ev)
		mu.Unlock()
	})

	if rep.TotalCount != 20 || len(rep.Items) != 20 {
		t.Fatalf("expected 20 preset sites, got total=%d len=%d", rep.TotalCount, len(rep.Items))
	}
	if rep.ReachableCount != 19 {
		t.Fatalf("expected 19 reachable (reddit 502 unreachable), got %d", rep.ReachableCount)
	}
	if rep.WarnCount != 2 {
		t.Fatalf("expected exactly 2 route warnings (baidu proxy + google direct), got %d", rep.WarnCount)
	}
	if len(events) != 20 {
		t.Fatalf("expected 20 streamed site progress events, got %d", len(events))
	}
	for _, ev := range events {
		if ev.RunID != "site-run-1" || ev.Stage != "site" || ev.SiteItem == nil || ev.Total != 20 {
			t.Fatalf("malformed site progress event: %+v", ev)
		}
	}

	for _, it := range rep.Items {
		switch it.ID {
		case "baidu":
			if it.RouteHealth != "warn" || !strings.Contains(it.RouteNote, "国内站点走代理") {
				t.Fatalf("expected baidu domestic-via-proxy warning, got %+v", it)
			}
		case "google":
			if it.RouteHealth != "warn" || !strings.Contains(it.RouteNote, "海外未走代理") {
				t.Fatalf("expected google overseas-direct warning, got %+v", it)
			}
		case "apple":
			if it.RouteHealth != "info" {
				t.Fatalf("expected apple direct to be info (not warn), got %+v", it)
			}
		case "reddit":
			if it.Reachable || it.StatusCode != 502 {
				t.Fatalf("expected reddit 502 unreachable, got %+v", it)
			}
		}
	}
}

func TestNormalizeCustomSiteInputAndRunCustomSite(t *testing.T) {
	validCases := []struct {
		in       string
		wantHost string
		wantPort uint16
		wantPref string
	}{
		{"example.com", "example.com", 443, "https://example.com/"},
		{"https://sub.example.com/path?a=1", "sub.example.com", 443, "https://sub.example.com/path?a=1"},
		{"1.1.1.1:443", "1.1.1.1", 443, "https://1.1.1.1:443/"},
		{"1.1.1.1:80", "1.1.1.1", 80, "http://1.1.1.1:80/"},
		{"[2606:4700::1]", "2606:4700::1", 443, "https://[2606:4700::1]/"},
		{"[2606:4700::1]:8443/ping", "2606:4700::1", 8443, "https://[2606:4700::1]:8443/ping"},
		{"2606:4700::1", "2606:4700::1", 443, "https://[2606:4700::1]/"},
	}
	for _, tc := range validCases {
		host, port, u, err := NormalizeCustomSiteInput(tc.in)
		if err != nil {
			t.Fatalf("NormalizeCustomSiteInput(%q) unexpected error: %v", tc.in, err)
		}
		if host != tc.wantHost || port != tc.wantPort || u != tc.wantPref {
			t.Fatalf("NormalizeCustomSiteInput(%q) = (%q, %d, %q), want (%q, %d, %q)", tc.in, host, port, u, tc.wantHost, tc.wantPort, tc.wantPref)
		}
	}

	invalidCases := []string{"", "   ", "ftp://example.com", "bad host.com", "example.com:99999", "a..b.com"}
	for _, bad := range invalidCases {
		if _, _, _, err := NormalizeCustomSiteInput(bad); err == nil {
			t.Fatalf("expected error for invalid input %q", bad)
		}
	}

	tr := newHandlerTransport(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))

	runner := NewRunner(&fakeInspector{
		status: model.ProxyRuntimeStatus{Running: false},
		cfg:    model.DefaultMobileConfig(),
	})
	runner.SetEndpoints(ProbeEndpoints{
		DirectTransport: tr,
	})

	item := runner.RunCustomSite(context.Background(), model.CustomSiteTestRequest{
		Input:      "https://custom.example.org/check",
		TargetKind: "direct",
		TimeoutSec: 5,
	})
	if !item.Reachable || item.StatusCode != 204 || item.Category != "custom" || item.Route.Action != "direct" {
		t.Fatalf("unexpected RunCustomSite result: %+v", item)
	}
}

func TestIsolatedNodeParsingAndAbortableClient(t *testing.T) {
	proxy, err := ParseIsolatedNodeProxy(map[string]any{
		"name":     "SS-Iso-Test",
		"type":     "ss",
		"server":   "127.0.0.1",
		"port":     float64(8388),
		"cipher":   "aes-256-gcm",
		"password": "secret",
		"udp":      true,
	})
	if err != nil || proxy == nil {
		t.Fatalf("ParseIsolatedNodeProxy failed: %v", err)
	}
	defer SafeCloseProxy(proxy)

	// Verify activeConnTracker aborts tracked in-memory pipe connections cleanly.
	clientSide, serverSide := net.Pipe()
	defer func() { _ = serverSide.Close() }()

	tracker := newActiveConnTracker()
	tc, err := tracker.Track(clientSide)
	if err != nil {
		t.Fatalf("track: %v", err)
	}
	tracker.AbortAll()
	if !tracker.IsAborted() {
		t.Fatalf("expected tracker aborted=true")
	}
	buf := make([]byte, 1)
	if _, rErr := tc.Read(buf); rErr == nil {
		t.Fatalf("expected read error after AbortAll")
	}
}
