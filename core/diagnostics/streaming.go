package diagnostics

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"regexp"
	"strings"
	"sync"
	"time"

	"mihomoturbo-phone/core/model"
)

var (
	reCountryCodeJSON = regexp.MustCompile(`(?i)"(?:countryCode|country_code|INNERTUBE_CONTEXT_GL|market|region)"\s*:\s*"([A-Za-z]{2})"`)
	reURLRegionPath   = regexp.MustCompile(`^/([a-z]{2})(?:-[a-z]{2})?(?:/|$)`)
	reDisneyLocale    = regexp.MustCompile(`^/[a-z]{2}-([a-z]{2})(?:/|$)`)
)

// ProbeStreaming concurrently probes the six major streaming platforms (Netflix, Disney+,
// YouTube Premium, TikTok, Spotify, Bilibili HK/MO/TW) through client.
func (r *Runner) ProbeStreaming(
	ctx context.Context,
	client *http.Client,
	timeout time.Duration,
	enrichRoute routeEnrichFunc,
) model.StreamingUnlock {
	res := model.StreamingUnlock{
		Netflix:        model.UnlockStatus{Status: "skipped"},
		DisneyPlus:     model.UnlockStatus{Status: "skipped"},
		YouTube:        model.UnlockStatus{Status: "skipped"},
		TikTok:         model.UnlockStatus{Status: "skipped"},
		Spotify:        model.UnlockStatus{Status: "skipped"},
		BilibiliHKMOTW: model.UnlockStatus{Status: "skipped"},
	}
	if client == nil {
		return res
	}

	probeTimeout := min(max(timeout, 5*time.Second), 10*time.Second)
	ep := r.getEndpoints()

	var wg sync.WaitGroup
	run := func(host string, dst *model.UnlockStatus, fn func(context.Context, *http.Client, ProbeEndpoints, time.Duration) model.UnlockStatus) {
		wg.Add(1)
		go func() {
			defer wg.Done()
			var st model.UnlockStatus
			defer func() {
				if rec := recover(); rec != nil {
					st = model.UnlockStatus{Status: "error", Note: fmt.Sprintf("探测异常: %v", rec)}
				}
				st.RegionZh = formatRegionZh(st.Region)
				if enrichRoute != nil {
					st.RouteRule, st.Outbound, st.ViaProxy = enrichRoute(ctx, host)
				}
				*dst = st
			}()
			if ctx.Err() != nil {
				st = model.UnlockStatus{Status: "error", Note: ctx.Err().Error()}
				return
			}
			st = fn(ctx, client, ep, probeTimeout)
		}()
	}

	run("www.netflix.com", &res.Netflix, r.probeNetflix)
	run("www.disneyplus.com", &res.DisneyPlus, r.probeDisneyPlus)
	run("www.youtube.com", &res.YouTube, r.probeYouTube)
	run("www.tiktok.com", &res.TikTok, r.probeTikTok)
	run("www.spotify.com", &res.Spotify, r.probeSpotify)
	run("api.bilibili.com", &res.BilibiliHKMOTW, r.probeBilibiliHKMOTW)

	wg.Wait()
	return res
}

func (r *Runner) probeNetflix(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()

	nonOrigResp, nonOrigBody, err := probeHTTPGet(ctx, client, ep.NetflixNonOrigURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Note: err.Error(), LatencyMs: elapsedMs(start)}
	}
	if nonOrigResp.StatusCode == http.StatusOK {
		region := extractNetflixRegion(nonOrigResp, nonOrigBody)
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "完整解锁",
			LatencyMs: elapsedMs(start),
		}
	}
	if nonOrigResp.StatusCode == http.StatusForbidden {
		return model.UnlockStatus{
			Status:    "blocked",
			Note:      "Netflix 禁止代理访问 (403)",
			LatencyMs: elapsedMs(start),
		}
	}

	if ctx.Err() != nil {
		return model.UnlockStatus{Status: "error", Note: ctx.Err().Error(), LatencyMs: elapsedMs(start)}
	}
	origResp, origBody, err := probeHTTPGet(ctx, client, ep.NetflixOrigURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Note: err.Error(), LatencyMs: elapsedMs(start)}
	}
	if origResp.StatusCode == http.StatusOK {
		region := extractNetflixRegion(origResp, origBody)
		return model.UnlockStatus{
			Status:    "originals_only",
			Region:    region,
			Note:      "仅自制剧",
			LatencyMs: elapsedMs(start),
		}
	}

	return model.UnlockStatus{
		Status:    "blocked",
		Note:      fmt.Sprintf("未解锁 (HTTP %d/%d)", nonOrigResp.StatusCode, origResp.StatusCode),
		LatencyMs: elapsedMs(start),
	}
}

func extractNetflixRegion(resp *http.Response, body string) string {
	candidates := []string{
		resp.Header.Get("X-Originating-URL"),
		resp.Header.Get("Location"),
	}
	if resp.Request != nil && resp.Request.URL != nil {
		candidates = append(candidates, resp.Request.URL.Path)
	}
	for _, c := range candidates {
		if c == "" {
			continue
		}
		path := c
		if idx := strings.Index(path, "netflix.com"); idx >= 0 {
			path = path[idx+len("netflix.com"):]
		}
		if strings.HasPrefix(path, "/title/") {
			return "US"
		}
		if m := reURLRegionPath.FindStringSubmatch(strings.ToLower(path)); len(m) == 2 {
			code := strings.ToUpper(m[1])
			if code != "TI" {
				return code
			}
		}
	}
	if cc := extractJSONCountry(body); cc != "" {
		return cc
	}
	return "US"
}

func (r *Runner) probeDisneyPlus(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()
	resp, body, err := probeHTTPGet(ctx, client, ep.DisneyURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Note: err.Error(), LatencyMs: elapsedMs(start)}
	}

	finalURL := ""
	finalPath := ""
	if resp.Request != nil && resp.Request.URL != nil {
		finalURL = strings.ToLower(resp.Request.URL.String())
		finalPath = strings.ToLower(resp.Request.URL.Path)
	}
	lowerBody := strings.ToLower(body)

	if resp.StatusCode == http.StatusForbidden ||
		resp.StatusCode == http.StatusUnavailableForLegalReasons ||
		strings.Contains(finalURL, "/unavailable") ||
		strings.Contains(finalURL, "preview.disneyplus.com") ||
		strings.Contains(lowerBody, "not available in your region") ||
		strings.Contains(lowerBody, "disney+ is not available") {
		return model.UnlockStatus{
			Status:    "blocked",
			Note:      "地区不支持或已被封锁",
			LatencyMs: elapsedMs(start),
		}
	}

	if resp.StatusCode >= 200 && resp.StatusCode < 400 {
		region := ""
		if m := reDisneyLocale.FindStringSubmatch(finalPath); len(m) == 2 {
			region = strings.ToUpper(m[1])
		}
		if region == "" {
			region = extractJSONCountry(body)
		}
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "已解锁",
			LatencyMs: elapsedMs(start),
		}
	}

	return model.UnlockStatus{
		Status:    "blocked",
		Note:      fmt.Sprintf("HTTP %d", resp.StatusCode),
		LatencyMs: elapsedMs(start),
	}
}

func (r *Runner) probeYouTube(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()
	resp, body, err := probeHTTPGet(ctx, client, ep.YouTubeURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Note: err.Error(), LatencyMs: elapsedMs(start)}
	}

	finalHost := ""
	if resp.Request != nil && resp.Request.URL != nil {
		finalHost = strings.ToLower(resp.Request.URL.Host)
	}
	region := extractJSONCountry(body)
	lowerBody := strings.ToLower(body)

	if strings.Contains(finalHost, "google.cn") || region == "CN" {
		return model.UnlockStatus{
			Status:    "blocked",
			Region:    "CN",
			Note:      "YouTube 送中 (CN)",
			LatencyMs: elapsedMs(start),
		}
	}
	if strings.Contains(lowerBody, "premium is not available in your country") ||
		strings.Contains(lowerBody, "youtube premium is not available") {
		return model.UnlockStatus{
			Status:    "unsupported",
			Region:    region,
			Note:      "当前地区不支持 YouTube Premium",
			LatencyMs: elapsedMs(start),
		}
	}
	if resp.StatusCode >= 200 && resp.StatusCode < 400 {
		if region == "" {
			region = "US"
		}
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "YouTube Premium 可用",
			LatencyMs: elapsedMs(start),
		}
	}

	return model.UnlockStatus{
		Status:    "blocked",
		Region:    region,
		Note:      fmt.Sprintf("HTTP %d", resp.StatusCode),
		LatencyMs: elapsedMs(start),
	}
}

func (r *Runner) probeTikTok(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()
	resp, body, err := probeHTTPGet(ctx, client, ep.TikTokURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Note: err.Error(), LatencyMs: elapsedMs(start)}
	}

	lowerBody := strings.ToLower(body)
	if resp.StatusCode == http.StatusForbidden ||
		resp.StatusCode == http.StatusUnavailableForLegalReasons ||
		strings.Contains(lowerBody, "tiktok is not available") ||
		strings.Contains(lowerBody, "currently unavailable in your region") {
		return model.UnlockStatus{
			Status:    "blocked",
			Note:      "地区不可用或受限",
			LatencyMs: elapsedMs(start),
		}
	}

	region := extractJSONCountry(body)
	if region == "CN" || region == "HK" {
		return model.UnlockStatus{
			Status:    "blocked",
			Region:    region,
			Note:      fmt.Sprintf("TikTok 在 %s 不可用", region),
			LatencyMs: elapsedMs(start),
		}
	}

	if resp.StatusCode >= 200 && resp.StatusCode < 400 {
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "已解锁",
			LatencyMs: elapsedMs(start),
		}
	}

	return model.UnlockStatus{
		Status:    "blocked",
		Note:      fmt.Sprintf("HTTP %d", resp.StatusCode),
		LatencyMs: elapsedMs(start),
	}
}

func (r *Runner) probeSpotify(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()
	resp, body, err := probeHTTPGet(ctx, client, ep.SpotifyURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Note: err.Error(), LatencyMs: elapsedMs(start)}
	}

	finalPath := ""
	if resp.Request != nil && resp.Request.URL != nil {
		finalPath = strings.ToLower(resp.Request.URL.Path)
	}
	lowerBody := strings.ToLower(body)

	if resp.StatusCode == http.StatusForbidden ||
		resp.StatusCode == http.StatusUnavailableForLegalReasons ||
		strings.Contains(finalPath, "/unavailable") ||
		strings.Contains(lowerBody, "spotify is currently not available in your country") ||
		strings.Contains(lowerBody, "not available in your country") {
		return model.UnlockStatus{
			Status:    "blocked",
			Note:      "地区不支持 Spotify",
			LatencyMs: elapsedMs(start),
		}
	}

	if resp.StatusCode >= 200 && resp.StatusCode < 400 {
		region := ""
		if m := reURLRegionPath.FindStringSubmatch(finalPath); len(m) == 2 {
			code := strings.ToUpper(m[1])
			if code != "IN" || strings.Contains(finalPath, "/in-") {
				region = code
			}
		}
		if region == "" {
			region = extractJSONCountry(body)
		}
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "已解锁",
			LatencyMs: elapsedMs(start),
		}
	}

	return model.UnlockStatus{
		Status:    "blocked",
		Note:      fmt.Sprintf("HTTP %d", resp.StatusCode),
		LatencyMs: elapsedMs(start),
	}
}

func (r *Runner) probeBilibiliHKMOTW(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()
	resp, body, err := probeHTTPGet(ctx, client, ep.BilibiliHKMOTWURL, timeout, true, maxSmallBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Note: err.Error(), LatencyMs: elapsedMs(start)}
	}

	var payload struct {
		Code    int    `json:"code"`
		Message string `json:"message"`
	}
	if err := json.Unmarshal([]byte(body), &payload); err != nil {
		return model.UnlockStatus{
			Status:    "error",
			Note:      fmt.Sprintf("HTTP %d 解析失败", resp.StatusCode),
			LatencyMs: elapsedMs(start),
		}
	}

	switch payload.Code {
	case 0:
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    "HK/MO/TW",
			Note:      "港澳台番剧解锁",
			LatencyMs: elapsedMs(start),
		}
	case -10403:
		return model.UnlockStatus{
			Status:    "blocked",
			Note:      "非港澳台地区",
			LatencyMs: elapsedMs(start),
		}
	default:
		return model.UnlockStatus{
			Status:    "blocked",
			Note:      fmt.Sprintf("Bilibili code %d: %s", payload.Code, payload.Message),
			LatencyMs: elapsedMs(start),
		}
	}
}

func extractJSONCountry(body string) string {
	if m := reCountryCodeJSON.FindStringSubmatch(body); len(m) == 2 {
		return strings.ToUpper(m[1])
	}
	return ""
}
