package diagnostics

import (
	"context"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"time"

	"mihomoturbo-phone/core/model"
)

var (
	openAIUnsupportedCountries = map[string]bool{
		"CN": true, "HK": true, "MO": true, "RU": true, "BY": true,
		"IR": true, "KP": true, "SY": true, "CU": true, "VE": true,
		"AF": true, "LY": true, "SD": true, "SS": true, "CF": true,
		"CD": true, "ER": true, "ET": true, "ZW": true, "UZ": true,
		"TM": true, "TJ": true,
	}

	claudeUnsupportedCountries = map[string]bool{
		"CN": true, "HK": true, "MO": true, "RU": true, "BY": true,
		"IR": true, "KP": true, "SY": true, "CU": true, "AF": true,
		"CF": true, "CD": true, "ER": true, "LY": true, "ML": true,
		"NI": true, "SO": true, "SS": true, "SD": true, "VE": true,
		"YE": true, "ZW": true,
	}

	geminiUnsupportedCountries = map[string]bool{
		"CN": true, "HK": true, "MO": true, "RU": true, "BY": true,
		"IR": true, "KP": true, "SY": true, "CU": true,
	}
)

type routeEnrichFunc func(ctx context.Context, host string) (routeRule, outbound string, viaProxy bool)

// ProbeAI concurrently probes the five major AI platforms (ChatGPT, Claude, Gemini,
// Perplexity, Copilot) through client and enriches each result with regionZh and route metadata.
func (r *Runner) ProbeAI(
	ctx context.Context,
	client *http.Client,
	timeout time.Duration,
	enrichRoute routeEnrichFunc,
) model.AIUnlock {
	res := model.AIUnlock{
		ChatGPT:    model.UnlockStatus{Status: "skipped"},
		Claude:     model.UnlockStatus{Status: "skipped"},
		Gemini:     model.UnlockStatus{Status: "skipped"},
		Perplexity: model.UnlockStatus{Status: "skipped"},
		Copilot:    model.UnlockStatus{Status: "skipped"},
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

	run("chatgpt.com", &res.ChatGPT, r.probeChatGPT)
	run("claude.ai", &res.Claude, r.probeClaude)
	run("gemini.google.com", &res.Gemini, r.probeGemini)
	run("www.perplexity.ai", &res.Perplexity, r.probePerplexity)
	run("copilot.microsoft.com", &res.Copilot, r.probeCopilot)

	wg.Wait()
	return res
}

func (r *Runner) probeChatGPT(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()
	region := ""

	if strings.TrimSpace(ep.ChatGPTTraceURL) != "" {
		if traceResp, traceBody, err := probeHTTPGet(ctx, client, ep.ChatGPTTraceURL, min(timeout, 6*time.Second), true, maxSmallBodyBytes); err == nil && traceResp.StatusCode == http.StatusOK {
			kv := parseCFTrace(traceBody)
			region = strings.ToUpper(strings.TrimSpace(kv["loc"]))
		}
	}

	if region != "" && openAIUnsupportedCountries[region] {
		return model.UnlockStatus{
			Status:    "unsupported",
			Region:    region,
			Note:      fmt.Sprintf("OpenAI 不支持 %s 地区", region),
			LatencyMs: elapsedMs(start),
		}
	}

	if ctx.Err() != nil {
		return model.UnlockStatus{Status: "error", Region: region, Note: ctx.Err().Error(), LatencyMs: elapsedMs(start)}
	}
	resp, body, err := probeHTTPGet(ctx, client, ep.ChatGPTURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Region: region, Note: err.Error(), LatencyMs: elapsedMs(start)}
	}
	lowerBody := strings.ToLower(body)

	if strings.Contains(lowerBody, "unsupported_country") ||
		strings.Contains(lowerBody, "openai's services are not available in your country") ||
		strings.Contains(lowerBody, "not available in your country") {
		return model.UnlockStatus{
			Status:    "unsupported",
			Region:    region,
			Note:      "OpenAI 地区受限",
			LatencyMs: elapsedMs(start),
		}
	}
	if isCloudflareHardBlock(resp, lowerBody) || (strings.Contains(lowerBody, "vpn") && resp.StatusCode == http.StatusForbidden) {
		return model.UnlockStatus{
			Status:    "blocked",
			Region:    region,
			Note:      "IP 被 Cloudflare/OpenAI 封锁",
			LatencyMs: elapsedMs(start),
		}
	}
	if resp.StatusCode >= 200 && resp.StatusCode < 400 {
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "可用",
			LatencyMs: elapsedMs(start),
		}
	}
	if isCloudflareChallenge(resp, lowerBody) && region != "" && !openAIUnsupportedCountries[region] {
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "地区支持 (需浏览器 CF 验证)",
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

func (r *Runner) probeClaude(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()
	region := ""

	if strings.TrimSpace(ep.ClaudeTraceURL) != "" {
		if traceResp, traceBody, err := probeHTTPGet(ctx, client, ep.ClaudeTraceURL, min(timeout, 6*time.Second), true, maxSmallBodyBytes); err == nil && traceResp.StatusCode == http.StatusOK {
			kv := parseCFTrace(traceBody)
			region = strings.ToUpper(strings.TrimSpace(kv["loc"]))
		}
	}

	if region != "" && claudeUnsupportedCountries[region] {
		return model.UnlockStatus{
			Status:    "unsupported",
			Region:    region,
			Note:      fmt.Sprintf("Claude 不支持 %s 地区", region),
			LatencyMs: elapsedMs(start),
		}
	}

	if ctx.Err() != nil {
		return model.UnlockStatus{Status: "error", Region: region, Note: ctx.Err().Error(), LatencyMs: elapsedMs(start)}
	}
	resp, body, err := probeHTTPGet(ctx, client, ep.ClaudeLoginURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Region: region, Note: err.Error(), LatencyMs: elapsedMs(start)}
	}
	finalURL := ""
	if resp.Request != nil && resp.Request.URL != nil {
		finalURL = strings.ToLower(resp.Request.URL.String())
	}
	lowerBody := strings.ToLower(body)

	if strings.Contains(finalURL, "/unavailable") ||
		strings.Contains(lowerBody, "app unavailable") ||
		strings.Contains(lowerBody, "only available in certain regions") ||
		strings.Contains(lowerBody, "not available in your country") {
		return model.UnlockStatus{
			Status:    "unsupported",
			Region:    region,
			Note:      "Claude 地区受限",
			LatencyMs: elapsedMs(start),
		}
	}
	if isCloudflareHardBlock(resp, lowerBody) {
		return model.UnlockStatus{
			Status:    "blocked",
			Region:    region,
			Note:      "IP 被 Cloudflare 封锁",
			LatencyMs: elapsedMs(start),
		}
	}
	if resp.StatusCode >= 200 && resp.StatusCode < 400 {
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "可用",
			LatencyMs: elapsedMs(start),
		}
	}
	if isCloudflareChallenge(resp, lowerBody) && region != "" && !claudeUnsupportedCountries[region] {
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "地区支持 (需浏览器 CF 验证)",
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

func (r *Runner) probeGemini(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()
	resp, body, err := probeHTTPGet(ctx, client, ep.GeminiURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Note: err.Error(), LatencyMs: elapsedMs(start)}
	}

	finalURL := ""
	if resp.Request != nil && resp.Request.URL != nil {
		finalURL = strings.ToLower(resp.Request.URL.String())
	}
	lowerBody := strings.ToLower(body)
	region := extractJSONCountry(body)

	if strings.Contains(finalURL, "/unavailable") ||
		strings.Contains(finalURL, "available_regions") ||
		strings.Contains(finalURL, "google.cn") ||
		strings.Contains(lowerBody, "gemini isn't currently supported") ||
		strings.Contains(lowerBody, "not available in your country") ||
		(region != "" && geminiUnsupportedCountries[region]) {
		return model.UnlockStatus{
			Status:    "unsupported",
			Region:    region,
			Note:      "Gemini 地区不支持",
			LatencyMs: elapsedMs(start),
		}
	}

	if resp.StatusCode == http.StatusForbidden || resp.StatusCode == http.StatusUnavailableForLegalReasons {
		return model.UnlockStatus{
			Status:    "blocked",
			Region:    region,
			Note:      fmt.Sprintf("HTTP %d", resp.StatusCode),
			LatencyMs: elapsedMs(start),
		}
	}

	if resp.StatusCode >= 200 && resp.StatusCode < 400 {
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "可用",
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

func (r *Runner) probePerplexity(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()
	region := ""

	if strings.TrimSpace(ep.PerplexityTraceURL) != "" {
		if traceResp, traceBody, err := probeHTTPGet(ctx, client, ep.PerplexityTraceURL, min(timeout, 5*time.Second), true, maxSmallBodyBytes); err == nil && traceResp.StatusCode == http.StatusOK {
			kv := parseCFTrace(traceBody)
			region = strings.ToUpper(strings.TrimSpace(kv["loc"]))
		}
	}

	if ctx.Err() != nil {
		return model.UnlockStatus{Status: "error", Region: region, Note: ctx.Err().Error(), LatencyMs: elapsedMs(start)}
	}
	resp, body, err := probeHTTPGet(ctx, client, ep.PerplexityURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Region: region, Note: err.Error(), LatencyMs: elapsedMs(start)}
	}
	lowerBody := strings.ToLower(body)

	if resp.StatusCode == http.StatusUnavailableForLegalReasons || isCloudflareHardBlock(resp, lowerBody) {
		return model.UnlockStatus{
			Status:    "blocked",
			Region:    region,
			Note:      "Perplexity 访问受限",
			LatencyMs: elapsedMs(start),
		}
	}
	if resp.StatusCode >= 200 && resp.StatusCode < 400 {
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "可用",
			LatencyMs: elapsedMs(start),
		}
	}
	if isCloudflareChallenge(resp, lowerBody) && region != "" && region != "CN" && region != "RU" {
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    region,
			Note:      "可用 (需浏览器 CF 验证)",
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

func (r *Runner) probeCopilot(ctx context.Context, client *http.Client, ep ProbeEndpoints, timeout time.Duration) model.UnlockStatus {
	start := time.Now()
	resp, body, err := probeHTTPGet(ctx, client, ep.CopilotURL, timeout, true, maxStreamingBodyBytes)
	if err != nil {
		return model.UnlockStatus{Status: "error", Note: err.Error(), LatencyMs: elapsedMs(start)}
	}

	finalHost := ""
	if resp.Request != nil && resp.Request.URL != nil {
		finalHost = strings.ToLower(resp.Request.URL.Host)
	}
	lowerBody := strings.ToLower(body)

	if strings.Contains(finalHost, "cn.bing.com") ||
		resp.StatusCode == http.StatusForbidden ||
		resp.StatusCode == http.StatusUnavailableForLegalReasons ||
		strings.Contains(lowerBody, "not available in your region") ||
		strings.Contains(lowerBody, "copilot isn't available") {
		return model.UnlockStatus{
			Status:    "blocked",
			Note:      "Copilot 地区受限",
			LatencyMs: elapsedMs(start),
		}
	}

	if resp.StatusCode >= 200 && resp.StatusCode < 400 {
		return model.UnlockStatus{
			Status:    "unlocked",
			Region:    extractJSONCountry(body),
			Note:      "可用",
			LatencyMs: elapsedMs(start),
		}
	}

	return model.UnlockStatus{
		Status:    "blocked",
		Note:      fmt.Sprintf("HTTP %d", resp.StatusCode),
		LatencyMs: elapsedMs(start),
	}
}

func isCloudflareHardBlock(resp *http.Response, lowerBody string) bool {
	if resp == nil {
		return false
	}
	if isCloudflareChallenge(resp, lowerBody) {
		return false
	}
	if resp.StatusCode == http.StatusForbidden {
		if strings.Contains(lowerBody, "sorry, you have been blocked") ||
			strings.Contains(lowerBody, "access denied") ||
			strings.Contains(lowerBody, "error 1020") ||
			strings.Contains(lowerBody, "unable to access") ||
			strings.Contains(lowerBody, "cf-error-details") {
			return true
		}
	}
	return false
}

func isCloudflareChallenge(resp *http.Response, lowerBody string) bool {
	if resp == nil {
		return false
	}
	if strings.EqualFold(resp.Header.Get("cf-mitigated"), "challenge") {
		return true
	}
	if resp.StatusCode == http.StatusForbidden || resp.StatusCode == http.StatusServiceUnavailable {
		if strings.Contains(lowerBody, "just a moment") ||
			strings.Contains(lowerBody, "cf-browser-verification") ||
			strings.Contains(lowerBody, "challenge-platform") {
			return true
		}
	}
	return false
}
