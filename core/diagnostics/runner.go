package diagnostics

import (
	"context"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/metacubex/mihomo/constant"

	"mihomoturbo-phone/core/model"
)

const (
	groupNameMain      = "节点选择"
	groupNameAI        = "AI 专用"
	groupNameStreaming = "流媒体解锁"
)

// NodeCandidate represents one persisted subscription proxy node available for isolated probing.
type NodeCandidate struct {
	ID          string
	Name        string
	DisplayName string
	Protocol    string
	CountryCode string
	CountryName string
	RawConfig   map[string]any
}

// VPNCandidate represents one VPN profile available for isolated or runtime probing.
type VPNCandidate struct {
	ID          string
	Name        string
	DisplayName string
	Protocol    string
	Enabled     bool
	OutboundMap map[string]any
	BuildErr    error
}

// RuntimeInspector decouples core/diagnostics from core/proxycore and core/bridge,
// enabling pure-Go offline unit testing without circular imports.
type RuntimeInspector interface {
	RuntimeStatus() model.ProxyRuntimeStatus
	MobileConfig() model.MobileConfig
	PrimaryGroupName() string
	EffectiveGroupChain(groupName string) (leaf string, chains []string, exists bool)
	HasAutoSwitchGroups() bool
	LookupRuntimeProxy(name string, nodeID string) (proxy constant.Proxy, runtimeName string, found bool)
	MatchRoute(ctx context.Context, host string, port uint16) model.RouteMatchInfo
	LookupCountryCodeOffline(ipStr string) string
	FindNodeTarget(id, name string) (NodeCandidate, bool)
	FindVPNTarget(id, name string) (VPNCandidate, bool)
	ListTargets() []model.DiagnosticsTargetOption
}

// ProbeEndpoints holds external diagnostic URLs and optional test transport hooks.
type ProbeEndpoints struct {
	ExitIPRiskURL   string
	ExitIPAPIIsURL  string
	ExitIPInfoURL   string
	ExitIPAPIComURL string
	ExitCFTraceURL  string

	NetflixNonOrigURL string
	NetflixOrigURL    string
	DisneyURL         string
	YouTubeURL        string
	TikTokURL         string
	SpotifyURL        string
	BilibiliHKMOTWURL string

	ChatGPTTraceURL    string
	ChatGPTURL         string
	ClaudeTraceURL     string
	ClaudeLoginURL     string
	GeminiURL          string
	PerplexityTraceURL string
	PerplexityURL      string
	CopilotURL         string

	// Optional overrides for deterministic offline tests.
	SiteURLOverrides     map[string]string
	ActiveProxyTransport http.RoundTripper
	DirectTransport      http.RoundTripper
	ProxyClientFactory   func(proxyName string, proxy constant.Proxy, timeout time.Duration) (*http.Client, func())
}

// DefaultEndpoints returns production probe URLs for IP purity, AI, and streaming checks.
func DefaultEndpoints() ProbeEndpoints {
	return ProbeEndpoints{
		ExitIPRiskURL:   "https://ip.net.coffee/api/iprisk/",
		ExitIPAPIIsURL:  "https://api.ipapi.is/",
		ExitIPInfoURL:   "https://ipinfo.io/json",
		ExitIPAPIComURL: "http://ip-api.com/json/?fields=status,message,country,countryCode,regionName,city,isp,org,as,hosting,proxy,query",
		ExitCFTraceURL:  "https://www.cloudflare.com/cdn-cgi/trace",

		NetflixNonOrigURL: "https://www.netflix.com/title/81280792",
		NetflixOrigURL:    "https://www.netflix.com/title/80057281",
		DisneyURL:         "https://www.disneyplus.com/",
		YouTubeURL:        "https://www.youtube.com/premium",
		TikTokURL:         "https://www.tiktok.com/",
		SpotifyURL:        "https://www.spotify.com/",
		BilibiliHKMOTWURL: "https://api.bilibili.com/pgc/player/web/playurl?avid=18281381&cid=29892777&qn=0&type=&otype=json&ep_id=183799&fourk=1&fnver=0&fnval=16",

		ChatGPTTraceURL:    "https://chatgpt.com/cdn-cgi/trace",
		ChatGPTURL:         "https://chatgpt.com/",
		ClaudeTraceURL:     "https://claude.ai/cdn-cgi/trace",
		ClaudeLoginURL:     "https://claude.ai/login",
		GeminiURL:          "https://gemini.google.com/app",
		PerplexityTraceURL: "https://www.perplexity.ai/cdn-cgi/trace",
		PerplexityURL:      "https://www.perplexity.ai/",
		CopilotURL:         "https://copilot.microsoft.com/",
	}
}

// Runner orchestrates exit IP risk checks, AI/streaming unlock probes, and 20-site routing tests.
type Runner struct {
	inspector RuntimeInspector

	epMu      sync.RWMutex
	endpoints ProbeEndpoints

	ipRiskMu    sync.RWMutex
	ipRiskCache map[string]ipRiskCacheEntry
}

// NewRunner constructs a diagnostics Runner bound to inspector.
func NewRunner(inspector RuntimeInspector) *Runner {
	return &Runner{
		inspector:   inspector,
		endpoints:   DefaultEndpoints(),
		ipRiskCache: make(map[string]ipRiskCacheEntry),
	}
}

// SetEndpoints replaces probe endpoints (used by offline unit and integration tests).
func (r *Runner) SetEndpoints(ep ProbeEndpoints) {
	r.epMu.Lock()
	r.endpoints = ep
	r.epMu.Unlock()
}

func (r *Runner) getEndpoints() ProbeEndpoints {
	r.epMu.RLock()
	ep := r.endpoints
	r.epMu.RUnlock()
	return ep
}

// ClearIPRiskCache flushes the in-memory ip.net.coffee risk response cache.
func (r *Runner) ClearIPRiskCache() {
	r.ipRiskMu.Lock()
	r.ipRiskCache = make(map[string]ipRiskCacheEntry)
	r.ipRiskMu.Unlock()
}

// ListTargets returns selectable subscription nodes and enabled VPN tunnels.
func (r *Runner) ListTargets() []model.DiagnosticsTargetOption {
	if r.inspector == nil {
		return []model.DiagnosticsTargetOption{}
	}
	list := r.inspector.ListTargets()
	if list == nil {
		return []model.DiagnosticsTargetOption{}
	}
	return list
}

type resolvedChannel struct {
	client     *http.Client
	cleanup    func()
	viaProxy   bool
	targetID   string
	targetName string
	targetType string // "node", "vpn", ""
	proxyMode  string
	running    bool
	extraNotes []string
}

type exitSlotSpec struct {
	slotKey    string
	roles      []string
	groupNames []string
	proxyName  string
	viaProxy   bool
}

// RunExitRisk executes multi-group deduplicated Exit IP purity probes, 5 AI platform unlock probes,
// and anti-IP-jump evaluation for active / node / direct targets.
func (r *Runner) RunExitRisk(
	ctx context.Context,
	req model.DiagnosticsRequest,
	onProgress func(model.DiagnosticsProgressEvent),
) model.ExitRiskReport {
	if ctx == nil {
		ctx = context.Background()
	}
	start := time.Now()
	targetKind, validKind := normalizeTargetKind(req.TargetKind)
	timeoutSec := normalizeTimeoutSec(req.TimeoutSec)
	timeout := time.Duration(timeoutSec) * time.Second

	report := model.ExitRiskReport{
		GeneratedAt:  time.Now().UTC().Format(time.RFC3339),
		TargetKind:   targetKind,
		TargetID:     strings.TrimSpace(req.TargetID),
		TargetName:   strings.TrimSpace(req.TargetName),
		ExitSlots:    []model.ExitIPProfileSlot{},
		ExitIP:       model.ExitIPInfo{RiskTags: []string{}},
		RiskTags:     []string{},
		PositiveTags: []string{},
		Suggestions:  []string{},
		AITotalCount: 5,
		AI:           skippedAIUnlock(),
	}

	if !validKind {
		return finalizeExitRiskError(report, start, fmt.Sprintf("不支持的检测目标类型: %s", req.TargetKind))
	}
	if r.inspector == nil {
		return finalizeExitRiskError(report, start, "诊断运行时检视器未初始化")
	}

	status := r.inspector.RuntimeStatus()
	cfg := r.inspector.MobileConfig()
	manualSafe := !r.inspector.HasAutoSwitchGroups()
	mainGroup := strings.TrimSpace(r.inspector.PrimaryGroupName())
	if mainGroup == "" {
		mainGroup = groupNameMain
	}
	aiLeaf, _, hasAIGroup := r.inspector.EffectiveGroupChain(groupNameAI)
	streamLeaf, _, hasStreamGroup := r.inspector.EffectiveGroupChain(groupNameStreaming)
	aiRouting := hasAIGroup && aiLeaf != "" && !isDirectOrReject(aiLeaf)
	streamRouting := hasStreamGroup && streamLeaf != "" && !isDirectOrReject(streamLeaf)

	report.ManualSelectSafe = manualSafe
	report.AIRoutingEnabled = aiRouting
	report.StreamingRoutingEnabled = streamRouting

	ch, err := r.resolveTargetChannel(targetKind, req.TargetID, req.TargetName, req.TargetType, status, cfg, timeout)
	if err != nil {
		report.ViaProxy = ch.viaProxy
		if ch.targetName != "" {
			report.TargetName = ch.targetName
		}
		if ch.targetID != "" {
			report.TargetID = ch.targetID
		}
		return finalizeExitRiskError(report, start, err.Error())
	}
	defer ch.cleanup()

	report.ViaProxy = ch.viaProxy
	report.TargetID = ch.targetID
	report.TargetName = ch.targetName

	// Build deduplicated exit IP slots based on targetKind and active routing mode.
	slotSpecs, primarySlotKey, aiSlotKey, extraNotes := r.planExitSlots(targetKind, ch, mainGroup, status, aiLeaf, hasAIGroup, streamLeaf, hasStreamGroup)
	extraNotes = append(append([]string(nil), ch.extraNotes...), extraNotes...)
	report.PrimarySlotKey = primarySlotKey
	report.AISlotKey = aiSlotKey

	enrichAI := r.buildRouteEnrichFunc(targetKind, ch)

	// Overall guard context so a wedged endpoint never stalls the RPC indefinitely.
	runCtx, cancelRun := context.WithTimeout(ctx, max(timeout*3, 25*time.Second))
	defer cancelRun()

	slotsOut := make([]model.ExitIPProfileSlot, len(slotSpecs))
	var aiRes model.AIUnlock
	var slotsDone atomic.Int32

	var wg sync.WaitGroup
	// Concurrent Exit IP probes for each deduplicated landing slot.
	for idx, spec := range slotSpecs {
		wg.Add(1)
		go func(i int, sp exitSlotSpec) {
			defer wg.Done()
			var exitInfo model.ExitIPInfo
			defer func() {
				if rec := recover(); rec != nil {
					exitInfo = model.ExitIPInfo{
						RiskTags: []string{},
						Error:    fmt.Sprintf("出口 IP 探测异常: %v", rec),
					}
				}
				slotsOut[i] = buildExitIPProfileSlot(sp, exitInfo)
				doneCount := int(slotsDone.Add(1))
				emitProgress(onProgress, model.DiagnosticsProgressEvent{
					RunID:     req.RunID,
					Stage:     "exit_ip",
					Completed: doneCount,
					Total:     len(slotSpecs),
					Message:   fmt.Sprintf("出口 IP 检测完成 (%d/%d)", doneCount, len(slotSpecs)),
				})
			}()

			exitInfo = r.probeSlotExitIP(runCtx, targetKind, sp, ch, len(slotSpecs) > 1, primarySlotKey, timeout)
		}(idx, spec)
	}

	// Concurrent 5 AI platform unlock probes.
	wg.Add(1)
	go func() {
		defer wg.Done()
		defer func() {
			if rec := recover(); rec != nil {
				errSt := model.UnlockStatus{Status: "error", Note: fmt.Sprintf("AI 探测异常: %v", rec)}
				aiRes = model.AIUnlock{
					ChatGPT:    errSt,
					Claude:     errSt,
					Gemini:     errSt,
					Perplexity: errSt,
					Copilot:    errSt,
				}
			}
			emitProgress(onProgress, model.DiagnosticsProgressEvent{
				RunID:     req.RunID,
				Stage:     "ai",
				Completed: 5,
				Total:     5,
				Message:   "AI 平台解锁检测完成 (5/5)",
			})
		}()
		aiRes = r.ProbeAI(runCtx, ch.client, timeout, enrichAI)
	}()

	wg.Wait()

	report.ExitSlots = slotsOut
	report.AI = aiRes
	report.DurationMs = time.Since(start).Milliseconds()

	// Pick authoritative ExitIP for overall AI risk judgment:
	// prefer dedicated AI slot when present so IP profile matches AI unlock traffic.
	authSlotIdx := findSlotIndex(slotsOut, aiSlotKey)
	if authSlotIdx < 0 {
		authSlotIdx = findSlotIndex(slotsOut, primarySlotKey)
	}
	if authSlotIdx < 0 && len(slotsOut) > 0 {
		authSlotIdx = 0
	}
	if authSlotIdx >= 0 {
		report.ExitIP = slotsOut[authSlotIdx].ExitIP
	}

	modeIsDirect := targetKind == "active" && ch.proxyMode == "direct"
	evaluateExitRisk(&report, modeIsDirect, extraNotes)
	return report
}

// RunStreaming concurrently probes the 6 major streaming platforms for active / node / direct targets.
func (r *Runner) RunStreaming(
	ctx context.Context,
	req model.DiagnosticsRequest,
	onProgress func(model.DiagnosticsProgressEvent),
) model.StreamingReport {
	if ctx == nil {
		ctx = context.Background()
	}
	start := time.Now()
	targetKind, validKind := normalizeTargetKind(req.TargetKind)
	timeoutSec := normalizeTimeoutSec(req.TimeoutSec)
	timeout := time.Duration(timeoutSec) * time.Second

	report := model.StreamingReport{
		GeneratedAt: time.Now().UTC().Format(time.RFC3339),
		TargetKind:  targetKind,
		TargetID:    strings.TrimSpace(req.TargetID),
		TargetName:  strings.TrimSpace(req.TargetName),
		Streaming:   skippedStreamingUnlock(),
		TotalCount:  6,
	}

	if !validKind {
		report.DurationMs = time.Since(start).Milliseconds()
		report.Error = fmt.Sprintf("不支持的检测目标类型: %s", req.TargetKind)
		return report
	}
	if r.inspector == nil {
		report.DurationMs = time.Since(start).Milliseconds()
		report.Error = "诊断运行时检视器未初始化"
		return report
	}

	status := r.inspector.RuntimeStatus()
	cfg := r.inspector.MobileConfig()
	ch, err := r.resolveTargetChannel(targetKind, req.TargetID, req.TargetName, req.TargetType, status, cfg, timeout)
	if err != nil {
		report.ViaProxy = ch.viaProxy
		if ch.targetName != "" {
			report.TargetName = ch.targetName
		}
		if ch.targetID != "" {
			report.TargetID = ch.targetID
		}
		report.DurationMs = time.Since(start).Milliseconds()
		report.Error = err.Error()
		return report
	}
	defer ch.cleanup()

	report.ViaProxy = ch.viaProxy
	report.TargetID = ch.targetID
	report.TargetName = ch.targetName

	runCtx, cancelRun := context.WithTimeout(ctx, max(timeout*3, 25*time.Second))
	defer cancelRun()

	enrich := r.buildRouteEnrichFunc(targetKind, ch)
	res := r.ProbeStreaming(runCtx, ch.client, timeout, enrich)
	report.Streaming = res
	report.UnlockedCount = countStreamingUnlocked(res)
	report.DurationMs = time.Since(start).Milliseconds()

	emitProgress(onProgress, model.DiagnosticsProgressEvent{
		RunID:     req.RunID,
		Stage:     "streaming",
		Completed: 6,
		Total:     6,
		Message:   fmt.Sprintf("流媒体解锁检测完成 (%d/6 已解锁)", report.UnlockedCount),
	})

	return report
}

// RunSiteMatrix probes all 20 preset websites concurrently (bounded to 8 workers) and pushes
// a diagnostics:progress event immediately upon each site completion for live UI updates.
func (r *Runner) RunSiteMatrix(
	ctx context.Context,
	req model.DiagnosticsRequest,
	onProgress func(model.DiagnosticsProgressEvent),
) model.SiteConnectivityReport {
	if ctx == nil {
		ctx = context.Background()
	}
	start := time.Now()
	targetKind, validKind := normalizeTargetKind(req.TargetKind)
	timeoutSec := normalizeTimeoutSec(req.TimeoutSec)
	timeout := time.Duration(timeoutSec) * time.Second

	sites := PresetSites()
	report := model.SiteConnectivityReport{
		GeneratedAt: time.Now().UTC().Format(time.RFC3339),
		TargetKind:  targetKind,
		TargetID:    strings.TrimSpace(req.TargetID),
		TargetName:  strings.TrimSpace(req.TargetName),
		TotalCount:  len(sites),
		Items:       []model.SiteRouteItem{},
	}

	if !validKind {
		report.DurationMs = time.Since(start).Milliseconds()
		report.Error = fmt.Sprintf("不支持的检测目标类型: %s", req.TargetKind)
		return report
	}
	if r.inspector == nil {
		report.DurationMs = time.Since(start).Milliseconds()
		report.Error = "诊断运行时检视器未初始化"
		return report
	}

	status := r.inspector.RuntimeStatus()
	cfg := r.inspector.MobileConfig()
	report.ProxyRunning = status.Running
	report.ProxyMode = resolveEffectiveMode(status, cfg)

	ch, err := r.resolveTargetChannel(targetKind, req.TargetID, req.TargetName, req.TargetType, status, cfg, timeout)
	if err != nil {
		if ch.targetName != "" {
			report.TargetName = ch.targetName
		}
		if ch.targetID != "" {
			report.TargetID = ch.targetID
		}
		report.DurationMs = time.Since(start).Milliseconds()
		report.Error = err.Error()
		return report
	}
	defer ch.cleanup()

	report.TargetID = ch.targetID
	report.TargetName = ch.targetName

	ep := r.getEndpoints()
	items := make([]model.SiteRouteItem, len(sites))
	var completed atomic.Int32

	runCtx, cancelRun := context.WithTimeout(ctx, max(timeout*4, 35*time.Second))
	defer cancelRun()

	sem := make(chan struct{}, maxSiteWorkers)
	var wg sync.WaitGroup
	for idx, site := range sites {
		wg.Add(1)
		go func(i int, def PresetSiteDef) {
			defer wg.Done()
			select {
			case sem <- struct{}{}:
				defer func() { <-sem }()
			case <-runCtx.Done():
				routeInfo := r.resolveSiteRoute(runCtx, targetKind, ch, def.Host, def.Port)
				item := model.SiteRouteItem{
					ID:            def.ID,
					Name:          def.Name,
					Category:      def.Category,
					Host:          def.Host,
					URL:           def.URL,
					ExpectedRoute: def.ExpectedRoute,
					Route:         routeInfo,
					Error:         compactNetError(runCtx.Err()),
				}
				evaluateSiteRouteHealth(&item, targetKind, status.Running, report.ProxyMode)
				items[i] = item
				return
			}

			fetchURL := def.URL
			if len(ep.SiteURLOverrides) > 0 {
				if ov, ok := ep.SiteURLOverrides[def.ID]; ok && strings.TrimSpace(ov) != "" {
					fetchURL = strings.TrimSpace(ov)
				} else if ov, ok := ep.SiteURLOverrides[def.Host]; ok && strings.TrimSpace(ov) != "" {
					fetchURL = strings.TrimSpace(ov)
				}
			}

			routeInfo := r.resolveSiteRoute(runCtx, targetKind, ch, def.Host, def.Port)
			item := r.probeSiteItem(runCtx, ch.client, def, fetchURL, timeout, routeInfo, targetKind, status.Running, report.ProxyMode)
			items[i] = item

			doneCount := int(completed.Add(1))
			itemCopy := item
			emitProgress(onProgress, model.DiagnosticsProgressEvent{
				RunID:     req.RunID,
				Stage:     "site",
				Completed: doneCount,
				Total:     len(sites),
				SiteItem:  &itemCopy,
				Message:   fmt.Sprintf("已检测 %s (%d/%d)", def.Name, doneCount, len(sites)),
			})
		}(idx, site)
	}
	wg.Wait()

	for _, it := range items {
		if it.Reachable {
			report.ReachableCount++
		}
		switch it.Route.Action {
		case "direct":
			report.DirectCount++
		case "proxy":
			report.ProxyCount++
		}
		if it.RouteHealth == "warn" {
			report.WarnCount++
		}
	}

	report.Items = items
	report.DurationMs = time.Since(start).Milliseconds()
	return report
}

// RunCustomSite normalizes a user-supplied domain or URL and tests its routing and reachability.
func (r *Runner) RunCustomSite(ctx context.Context, req model.CustomSiteTestRequest) model.SiteRouteItem {
	if ctx == nil {
		ctx = context.Background()
	}
	host, port, testURL, parseErr := NormalizeCustomSiteInput(req.Input)
	if parseErr != nil {
		return model.SiteRouteItem{
			ID:            "custom",
			Name:          strings.TrimSpace(req.Input),
			Category:      "custom",
			ExpectedRoute: "any",
			Route:         model.RouteMatchInfo{Chains: []string{}},
			RouteHealth:   "warn",
			RouteNote:     "输入格式无效",
			Error:         parseErr.Error(),
		}
	}

	targetKind, validKind := normalizeTargetKind(req.TargetKind)
	if !validKind {
		return model.SiteRouteItem{
			ID:            "custom-" + host,
			Name:          host,
			Category:      "custom",
			Host:          host,
			URL:           testURL,
			ExpectedRoute: "any",
			Route:         model.RouteMatchInfo{Chains: []string{}},
			RouteHealth:   "warn",
			RouteNote:     "目标类型无效",
			Error:         fmt.Sprintf("不支持的检测目标类型: %s", req.TargetKind),
		}
	}
	if r.inspector == nil {
		return model.SiteRouteItem{
			ID:            "custom-" + host,
			Name:          host,
			Category:      "custom",
			Host:          host,
			URL:           testURL,
			ExpectedRoute: "any",
			Route:         model.RouteMatchInfo{Chains: []string{}},
			RouteHealth:   "warn",
			RouteNote:     "诊断模块未初始化",
			Error:         "诊断运行时检视器未初始化",
		}
	}

	timeout := time.Duration(normalizeTimeoutSec(req.TimeoutSec)) * time.Second
	status := r.inspector.RuntimeStatus()
	cfg := r.inspector.MobileConfig()
	proxyMode := resolveEffectiveMode(status, cfg)

	ch, err := r.resolveTargetChannel(targetKind, req.TargetID, req.TargetName, req.TargetType, status, cfg, timeout)
	if err != nil {
		routeInfo := r.resolveSiteRoute(ctx, targetKind, ch, host, port)
		return model.SiteRouteItem{
			ID:            "custom-" + host,
			Name:          host,
			Category:      "custom",
			Host:          host,
			URL:           testURL,
			ExpectedRoute: "any",
			Route:         routeInfo,
			RouteHealth:   "warn",
			RouteNote:     "代理通道不可用",
			Error:         err.Error(),
		}
	}
	defer ch.cleanup()

	def := PresetSiteDef{
		ID:            "custom-" + host,
		Name:          host,
		Category:      "custom",
		Host:          host,
		Port:          port,
		URL:           testURL,
		ExpectedRoute: "any",
	}

	fetchURL := testURL
	ep := r.getEndpoints()
	if len(ep.SiteURLOverrides) > 0 {
		if ov, ok := ep.SiteURLOverrides[host]; ok && strings.TrimSpace(ov) != "" {
			fetchURL = strings.TrimSpace(ov)
		}
	}

	routeInfo := r.resolveSiteRoute(ctx, targetKind, ch, host, port)
	return r.probeSiteItem(ctx, ch.client, def, fetchURL, timeout, routeInfo, targetKind, status.Running, proxyMode)
}

func (r *Runner) resolveTargetChannel(
	targetKind string,
	targetID string,
	targetName string,
	targetType string,
	status model.ProxyRuntimeStatus,
	cfg model.MobileConfig,
	timeout time.Duration,
) (resolvedChannel, error) {
	mode := resolveEffectiveMode(status, cfg)
	base := resolvedChannel{
		cleanup:    func() {},
		targetID:   strings.TrimSpace(targetID),
		targetName: strings.TrimSpace(targetName),
		targetType: strings.ToLower(strings.TrimSpace(targetType)),
		proxyMode:  mode,
		running:    status.Running,
	}

	ep := r.getEndpoints()

	switch targetKind {
	case "direct":
		var (
			client  *http.Client
			cleanup func()
		)
		if ep.DirectTransport != nil {
			client = &http.Client{Transport: ep.DirectTransport, Timeout: timeout}
			cleanup = func() {}
		} else {
			client, cleanup = BuildDirectClient(timeout)
		}
		base.client = client
		base.cleanup = cleanup
		base.viaProxy = false
		base.targetID = ""
		base.targetName = "本机直连"
		if status.TunActive {
			base.extraNotes = append(base.extraNotes, "已绕过虚拟网卡 (TUN) 直接通过物理网络检测本机真实出口。")
		}
		return base, nil

	case "active":
		if !status.Running {
			base.viaProxy = false
			base.targetName = "当前出口（代理未启动）"
			return base, fmt.Errorf("代理内核当前未运行，请先启动代理后再检测，或切换为指定节点或本机直连。")
		}

		port := status.MixedPort
		if port <= 0 {
			port = cfg.MixedPort
		}
		if port <= 0 {
			port = model.DefaultMixedPort
		}
		proxyURL := fmt.Sprintf("http://127.0.0.1:%d", port)

		var (
			client  *http.Client
			cleanup func()
			err     error
		)
		if ep.ActiveProxyTransport != nil {
			client = &http.Client{Transport: ep.ActiveProxyTransport, Timeout: timeout}
			cleanup = func() {}
		} else {
			client, cleanup, err = BuildMixedProxyClient(proxyURL, timeout)
			if err != nil {
				return base, fmt.Errorf("构建本地混合端口检测通道失败: %w", err)
			}
		}

		base.client = client
		base.cleanup = cleanup
		base.viaProxy = mode != "direct"
		base.targetID = ""

		mainGroup := strings.TrimSpace(r.inspector.PrimaryGroupName())
		if mainGroup == "" {
			mainGroup = groupNameMain
		}
		mainLeaf, _, _ := r.inspector.EffectiveGroupChain(mainGroup)
		if mainLeaf == "" {
			mainLeaf = strings.TrimSpace(status.SelectedNode)
		}
		switch mode {
		case "direct":
			base.targetName = fmt.Sprintf("当前出口（直连模式，端口 %d）", port)
			base.extraNotes = append(base.extraNotes, "代理内核当前处于直连模式，流量未经过代理节点转发，建议切回规则模式或全局模式。")
		case "global":
			globalLeaf, _, _ := r.inspector.EffectiveGroupChain("GLOBAL")
			if globalLeaf == "" {
				globalLeaf = mainLeaf
			}
			if globalLeaf != "" {
				base.targetName = fmt.Sprintf("全局出口 (%s)", globalLeaf)
			} else {
				base.targetName = fmt.Sprintf("全局出口 (127.0.0.1:%d)", port)
			}
		default:
			if mainLeaf != "" {
				base.targetName = fmt.Sprintf("当前出口 (%s)", mainLeaf)
			} else {
				base.targetName = fmt.Sprintf("当前出口 (127.0.0.1:%d)", port)
			}
		}
		return base, nil

	case "node":
		return r.resolveIsolatedNodeOrVPN(base, timeout)

	default:
		return base, fmt.Errorf("不支持的检测目标类型: %s", targetKind)
	}
}

func (r *Runner) resolveIsolatedNodeOrVPN(base resolvedChannel, timeout time.Duration) (resolvedChannel, error) {
	id := base.targetID
	name := base.targetName
	wantType := base.targetType

	if id == "" && name == "" {
		return base, fmt.Errorf("请先选择要检测的代理节点或 VPN 隧道。")
	}

	var (
		proxy            constant.Proxy
		resolvedName     string
		resolvedID       string
		resolvedType     string
		shouldCloseProxy bool
	)

	// Step 1: Identify target metadata (VPN vs subscription node).
	var (
		vpnCand   VPNCandidate
		hasVPN    bool
		nodeCand  NodeCandidate
		hasNode   bool
	)
	if wantType == "vpn" {
		vpnCand, hasVPN = r.inspector.FindVPNTarget(id, name)
	} else if wantType == "node" {
		nodeCand, hasNode = r.inspector.FindNodeTarget(id, name)
	} else {
		nodeCand, hasNode = r.inspector.FindNodeTarget(id, name)
		if !hasNode {
			vpnCand, hasVPN = r.inspector.FindVPNTarget(id, name)
		}
	}

	if hasVPN {
		resolvedID = vpnCand.ID
		resolvedName = vpnCand.Name
		resolvedType = "vpn"
	} else if hasNode {
		resolvedID = nodeCand.ID
		resolvedName = nodeCand.Name
		resolvedType = "node"
	} else {
		resolvedID = id
		resolvedName = name
		resolvedType = wantType
	}

	// Step 2: Prefer reusing the active live runtime proxy when already loaded.
	if liveProxy, runtimeName, found := r.inspector.LookupRuntimeProxy(resolvedName, resolvedID); found && liveProxy != nil {
		proxy = liveProxy
		if runtimeName != "" {
			resolvedName = runtimeName
		}
		shouldCloseProxy = false
	} else {
		// Step 3: Fall back to isolated adapter.ParseProxy without affecting live tunnel.
		if hasVPN {
			if vpnCand.BuildErr != nil {
				return base, fmt.Errorf("构建 VPN 隧道 %q 隔离通道失败: %w", vpnCand.Name, vpnCand.BuildErr)
			}
			parsed, err := ParseIsolatedNodeProxy(vpnCand.OutboundMap)
			if err != nil {
				return base, fmt.Errorf("初始化 VPN 隧道 %q 隔离适配器失败: %w", vpnCand.Name, err)
			}
			proxy = parsed
			shouldCloseProxy = true
		} else if hasNode {
			parsed, err := ParseIsolatedNodeProxy(nodeCand.RawConfig)
			if err != nil {
				return base, fmt.Errorf("解析代理节点 %q 失败: %w", nodeCand.Name, err)
			}
			proxy = parsed
			shouldCloseProxy = true
		} else {
			return base, fmt.Errorf("未找到目标节点或 VPN 隧道（ID: %s / 名称: %s）。", fallbackText(id, "空"), fallbackText(name, "空"))
		}
	}

	ep := r.getEndpoints()
	var (
		client *http.Client
		abort  func()
	)
	if ep.ProxyClientFactory != nil {
		client, abort = ep.ProxyClientFactory(resolvedName, proxy, timeout)
	} else {
		client, abort = BuildAbortableProxyClient(proxy, timeout)
	}

	base.client = client
	base.cleanup = func() {
		if abort != nil {
			abort()
		}
		if shouldCloseProxy && proxy != nil {
			SafeCloseProxy(proxy)
		}
	}
	base.viaProxy = true
	base.targetID = resolvedID
	base.targetName = resolvedName
	base.targetType = resolvedType
	return base, nil
}

func (r *Runner) planExitSlots(
	targetKind string,
	ch resolvedChannel,
	mainGroup string,
	status model.ProxyRuntimeStatus,
	aiLeaf string,
	hasAIGroup bool,
	streamLeaf string,
	hasStreamGroup bool,
) (slots []exitSlotSpec, primarySlotKey string, aiSlotKey string, extraNotes []string) {
	switch targetKind {
	case "direct":
		return []exitSlotSpec{{
			slotKey:    "direct",
			roles:      []string{"本机直连"},
			groupNames: []string{},
			proxyName:  "DIRECT",
			viaProxy:   false,
		}}, "direct", "direct", nil

	case "node":
		role := "指定节点"
		if ch.targetType == "vpn" {
			role = "指定 VPN"
		}
		return []exitSlotSpec{{
			slotKey:    "node",
			roles:      []string{role},
			groupNames: []string{},
			proxyName:  ch.targetName,
			viaProxy:   true,
		}}, "node", "node", nil
	}

	// Active proxy mode
	switch ch.proxyMode {
	case "direct":
		return []exitSlotSpec{{
			slotKey:    "direct",
			roles:      []string{"直连出口"},
			groupNames: []string{},
			proxyName:  "DIRECT",
			viaProxy:   false,
		}}, "direct", "direct", nil

	case "global":
		globalLeaf, _, _ := r.inspector.EffectiveGroupChain("GLOBAL")
		if globalLeaf == "" {
			globalLeaf = strings.TrimSpace(status.SelectedNode)
		}
		if globalLeaf == "" {
			globalLeaf = "GLOBAL"
		}
		return []exitSlotSpec{{
			slotKey:    "main",
			roles:      []string{"全局出口"},
			groupNames: []string{"GLOBAL"},
			proxyName:  globalLeaf,
			viaProxy:   !isDirectOrReject(globalLeaf),
		}}, "main", "main", nil
	}

	// Rule mode: resolve primary, AI, and streaming leaf proxies and deduplicate by leaf proxy name.
	mainLeaf, _, _ := r.inspector.EffectiveGroupChain(mainGroup)
	if mainLeaf == "" {
		mainLeaf = strings.TrimSpace(status.SelectedNode)
	}
	if mainLeaf == "" {
		mainLeaf = mainGroup
	}

	type roleCandidate struct {
		slotKey   string
		roleLabel string
		groupName string
		leaf      string
	}
	candidates := []roleCandidate{
		{slotKey: "main", roleLabel: "主出口", groupName: mainGroup, leaf: mainLeaf},
	}
	if hasAIGroup && strings.TrimSpace(aiLeaf) != "" {
		candidates = append(candidates, roleCandidate{
			slotKey:   "ai",
			roleLabel: "AI 专用",
			groupName: groupNameAI,
			leaf:      strings.TrimSpace(aiLeaf),
		})
	}
	if hasStreamGroup && strings.TrimSpace(streamLeaf) != "" {
		candidates = append(candidates, roleCandidate{
			slotKey:   "streaming",
			roleLabel: "流媒体解锁",
			groupName: groupNameStreaming,
			leaf:      strings.TrimSpace(streamLeaf),
		})
	}

	slots = make([]exitSlotSpec, 0, len(candidates))
	byLeaf := make(map[string]int, len(candidates))

	primarySlotKey = "main"
	aiSlotKey = "main"

	for _, c := range candidates {
		leafKey := strings.TrimSpace(c.leaf)
		if idx, exists := byLeaf[leafKey]; exists {
			slots[idx].roles = appendUnique(slots[idx].roles, c.roleLabel)
			slots[idx].groupNames = appendUnique(slots[idx].groupNames, c.groupName)
			if c.slotKey == "ai" {
				aiSlotKey = slots[idx].slotKey
			}
			continue
		}
		idx := len(slots)
		byLeaf[leafKey] = idx
		slots = append(slots, exitSlotSpec{
			slotKey:    c.slotKey,
			roles:      []string{c.roleLabel},
			groupNames: []string{c.groupName},
			proxyName:  leafKey,
			viaProxy:   !isDirectOrReject(leafKey),
		})
		if c.slotKey == "ai" {
			aiSlotKey = c.slotKey
		}
	}

	if len(slots) > 1 && aiSlotKey != primarySlotKey {
		extraNotes = append(extraNotes,
			fmt.Sprintf("检测到「%s」与「%s」使用不同落地节点，已分别并发探测各自真实出口 IP；综合风险判定以「%s」实际出口为准。", groupNameAI, mainGroup, groupNameAI),
		)
	}

	return slots, primarySlotKey, aiSlotKey, extraNotes
}

func (r *Runner) probeSlotExitIP(
	ctx context.Context,
	targetKind string,
	sp exitSlotSpec,
	ch resolvedChannel,
	multiSlot bool,
	primarySlotKey string,
	timeout time.Duration,
) model.ExitIPInfo {
	// Single-slot or node/direct mode uses the already resolved target channel directly.
	if targetKind != "active" || !multiSlot {
		return r.ProbeExitIP(ctx, ch.client, timeout)
	}

	upper := strings.ToUpper(strings.TrimSpace(sp.proxyName))
	if upper == "REJECT" || upper == "REJECT-DROP" {
		return model.ExitIPInfo{
			RiskTags: []string{},
			Error:    "该分组当前指向 REJECT，出站流量已被拦截",
		}
	}
	if upper == "DIRECT" {
		ep := r.getEndpoints()
		if ep.DirectTransport != nil {
			c := &http.Client{Transport: ep.DirectTransport, Timeout: timeout}
			return r.ProbeExitIP(ctx, c, timeout)
		}
		c, cleanup := BuildDirectClient(timeout)
		defer cleanup()
		return r.ProbeExitIP(ctx, c, timeout)
	}

	// Multi-slot active mode: probe each distinct leaf proxy through an isolated proxy client
	// so each slot observes its own true egress IP.
	ep := r.getEndpoints()
	if liveProxy, _, found := r.inspector.LookupRuntimeProxy(sp.proxyName, ""); found && liveProxy != nil {
		var (
			c     *http.Client
			abort func()
		)
		if ep.ProxyClientFactory != nil {
			c, abort = ep.ProxyClientFactory(sp.proxyName, liveProxy, timeout)
		} else {
			c, abort = BuildAbortableProxyClient(liveProxy, timeout)
		}
		defer func() {
			if abort != nil {
				abort()
			}
		}()
		return r.ProbeExitIP(ctx, c, timeout)
	}

	// Test hook fallback when fake inspector does not return a constant.Proxy.
	if ep.ProxyClientFactory != nil {
		c, abort := ep.ProxyClientFactory(sp.proxyName, nil, timeout)
		if c != nil {
			defer func() {
				if abort != nil {
					abort()
				}
			}()
			return r.ProbeExitIP(ctx, c, timeout)
		}
	}

	// Fallback: try parsing from stored node config if not in live runtime map.
	if cand, ok := r.inspector.FindNodeTarget("", sp.proxyName); ok && len(cand.RawConfig) > 0 {
		if parsed, err := ParseIsolatedNodeProxy(cand.RawConfig); err == nil {
			c, abort := BuildAbortableProxyClient(parsed, timeout)
			defer func() {
				if abort != nil {
					abort()
				}
				SafeCloseProxy(parsed)
			}()
			return r.ProbeExitIP(ctx, c, timeout)
		}
	}

	// Last resort for primary slot: fall back to MixedPort client.
	if sp.slotKey == primarySlotKey {
		return r.ProbeExitIP(ctx, ch.client, timeout)
	}
	return model.ExitIPInfo{
		RiskTags: []string{},
		Error:    fmt.Sprintf("无法建立分组落地节点 %q 的隔离出口探测通道", sp.proxyName),
	}
}

func (r *Runner) buildRouteEnrichFunc(targetKind string, ch resolvedChannel) routeEnrichFunc {
	switch targetKind {
	case "direct":
		return func(_ context.Context, _ string) (string, string, bool) {
			return "本机直连", "DIRECT", false
		}
	case "node":
		ruleLabel := "指定节点"
		if ch.targetType == "vpn" {
			ruleLabel = "指定 VPN"
		}
		outbound := ch.targetName
		return func(_ context.Context, _ string) (string, string, bool) {
			return ruleLabel, outbound, true
		}
	default:
		return func(ctx context.Context, host string) (string, string, bool) {
			if r.inspector == nil {
				return "", "", ch.viaProxy
			}
			m := r.inspector.MatchRoute(ctx, host, 443)
			return m.RuleDisplay, m.Outbound, m.Action == "proxy"
		}
	}
}

func (r *Runner) resolveSiteRoute(ctx context.Context, targetKind string, ch resolvedChannel, host string, port uint16) model.RouteMatchInfo {
	switch targetKind {
	case "direct":
		return model.RouteMatchInfo{
			Mode:        "direct",
			RuleType:    "DIRECT",
			RuleDisplay: "本机直连",
			TargetGroup: "DIRECT",
			Outbound:    "DIRECT",
			Chains:      []string{"DIRECT"},
			Action:      "direct",
		}
	case "node":
		ruleType := "NODE"
		ruleDisplay := "指定节点"
		if ch.targetType == "vpn" {
			ruleType = "VPN"
			ruleDisplay = "指定 VPN"
		}
		return model.RouteMatchInfo{
			Mode:        "global",
			RuleType:    ruleType,
			RulePayload: ch.targetName,
			RuleDisplay: ruleDisplay,
			TargetGroup: ch.targetName,
			Outbound:    ch.targetName,
			Chains:      []string{ch.targetName},
			Action:      "proxy",
		}
	default:
		if r.inspector == nil {
			return model.RouteMatchInfo{Mode: ch.proxyMode, Chains: []string{}, Action: "direct"}
		}
		info := r.inspector.MatchRoute(ctx, host, port)
		if info.Chains == nil {
			info.Chains = []string{}
		}
		return info
	}
}

func buildExitIPProfileSlot(sp exitSlotSpec, info model.ExitIPInfo) model.ExitIPProfileSlot {
	if info.RiskTags == nil {
		info.RiskTags = []string{}
	}
	purity := clampScore(info.PurityScore)
	if purity <= 0 && info.TrustScore > 0 {
		purity = clampScore(info.TrustScore)
	}

	riskTags, posTags := collectIPTags(info)
	riskLevel, verdict, verdictTitle := judgeSingleExitIP(info, purity)

	roles := append([]string(nil), sp.roles...)
	if roles == nil {
		roles = []string{}
	}
	groups := append([]string(nil), sp.groupNames...)
	if groups == nil {
		groups = []string{}
	}

	return model.ExitIPProfileSlot{
		SlotKey:      sp.slotKey,
		Roles:        roles,
		GroupNames:   groups,
		ProxyName:    sp.proxyName,
		ViaProxy:     sp.viaProxy,
		ExitIP:       info,
		PurityScore:  purity,
		RiskLevel:    riskLevel,
		Verdict:      verdict,
		VerdictTitle: verdictTitle,
		RiskTags:     riskTags,
		PositiveTags: posTags,
	}
}

func collectIPTags(exitIP model.ExitIPInfo) (riskTags []string, positiveTags []string) {
	riskTags = make([]string, 0, 8)
	riskSeen := make(map[string]struct{}, 8)
	addRisk := func(tag string) {
		t := strings.TrimSpace(tag)
		if t == "" {
			return
		}
		if _, dup := riskSeen[t]; dup {
			return
		}
		riskSeen[t] = struct{}{}
		riskTags = append(riskTags, t)
	}
	hasRiskSubstr := func(sub string) bool {
		for _, t := range riskTags {
			if strings.Contains(t, sub) {
				return true
			}
		}
		return false
	}

	for _, t := range exitIP.RiskTags {
		addRisk(t)
	}
	if exitIP.IsTor && !hasRiskSubstr("Tor") {
		addRisk("Tor 出口节点")
	}
	if exitIP.IsAbuser && !hasRiskSubstr("滥用") {
		addRisk("历史滥用记录")
	}
	if exitIP.IsProxy && !hasRiskSubstr("代理") {
		addRisk("共享代理特征")
	}
	if exitIP.IsVPN && !hasRiskSubstr("VPN") {
		addRisk("VPN 特征标记")
	}
	if exitIP.IsDatacenter && !hasRiskSubstr("机房") {
		addRisk("机房/托管商 IP")
	}
	if exitIP.IsBroadcast && !hasRiskSubstr("广播") {
		addRisk("广播 IP")
	}
	if exitIP.IsCrawler && !hasRiskSubstr("爬虫") {
		addRisk("爬虫行为特征")
	}
	if exitIP.RepThreat >= 25 && !hasRiskSubstr("信誉威胁") {
		addRisk(fmt.Sprintf("信誉威胁值 %d", exitIP.RepThreat))
	}
	if strings.EqualFold(exitIP.RPKIStatus, "invalid") && !hasRiskSubstr("RPKI") {
		addRisk("RPKI 校验无效")
	}
	if strings.TrimSpace(exitIP.IP) == "" {
		addRisk("出口 IP 画像未获取")
	}

	positiveTags = make([]string, 0, 6)
	posSeen := make(map[string]struct{}, 6)
	addPos := func(tag string) {
		t := strings.TrimSpace(tag)
		if t == "" {
			return
		}
		if _, dup := posSeen[t]; dup {
			return
		}
		posSeen[t] = struct{}{}
		positiveTags = append(positiveTags, t)
	}

	if exitIP.IsResidential {
		addPos("住宅家宽 IP")
	} else if strings.EqualFold(exitIP.IPType, "ISP") {
		addPos("ISP 宽带 IP")
	}
	if exitIP.IsNative && !exitIP.IsDatacenter {
		addPos("原生地区 IP")
	}
	if exitIP.IP != "" && !exitIP.IsProxy && !exitIP.IsVPN && !exitIP.IsTor && !exitIP.IsAbuser {
		addPos("无代理/滥用风险标记")
	}
	if strings.EqualFold(exitIP.RPKIStatus, "valid") {
		addPos("RPKI 路由有效")
	}

	return riskTags, positiveTags
}

func judgeSingleExitIP(exitIP model.ExitIPInfo, purity float64) (riskLevel, verdict, verdictTitle string) {
	if strings.TrimSpace(exitIP.IP) == "" {
		return "high", "high_risk", "出口 IP 探测失败"
	}
	ipRiskLower := strings.ToLower(strings.TrimSpace(exitIP.RiskLevel))
	isHigh := exitIP.IsTor ||
		exitIP.IsAbuser ||
		exitIP.RepThreat >= 50 ||
		ipRiskLower == "high" ||
		ipRiskLower == "very_high" ||
		purity < 45

	isCaution := exitIP.IsDatacenter ||
		exitIP.IsProxy ||
		exitIP.IsVPN ||
		exitIP.IsBroadcast ||
		exitIP.IsCrawler ||
		ipRiskLower == "elevated" ||
		purity < 75

	switch {
	case isHigh:
		return "high", "high_risk", "高风险出口"
	case isCaution:
		return "medium", "caution", "谨慎使用"
	default:
		return "low", "safe", "纯净推荐"
	}
}

func evaluateExitRisk(report *model.ExitRiskReport, modeIsDirect bool, extraNotes []string) {
	exitIP := report.ExitIP
	ai := report.AI

	platforms := []struct {
		name   string
		status model.UnlockStatus
		core   bool
	}{
		{name: "ChatGPT", status: ai.ChatGPT, core: true},
		{name: "Claude", status: ai.Claude, core: true},
		{name: "Gemini", status: ai.Gemini, core: true},
		{name: "Perplexity", status: ai.Perplexity, core: false},
		{name: "Copilot", status: ai.Copilot, core: false},
	}

	var (
		unlockedCount    int
		blockedCount     int
		unsupportedCount int
		errorCount       int
		coreUnlocked     int
		coreBlocked      int
		blockedNames     []string
		unsupportedNames []string
	)
	for _, p := range platforms {
		switch strings.ToLower(strings.TrimSpace(p.status.Status)) {
		case "unlocked":
			unlockedCount++
			if p.core {
				coreUnlocked++
			}
		case "blocked":
			blockedCount++
			blockedNames = append(blockedNames, p.name)
			if p.core {
				coreBlocked++
			}
		case "unsupported":
			unsupportedCount++
			unsupportedNames = append(unsupportedNames, p.name)
		case "error":
			errorCount++
		}
	}

	report.AIUnlockedCount = unlockedCount
	report.AITotalCount = len(platforms)

	purity := clampScore(exitIP.PurityScore)
	if purity <= 0 && exitIP.TrustScore > 0 {
		purity = clampScore(exitIP.TrustScore)
	}
	report.PurityScore = purity

	riskTags, positiveTags := collectIPTags(exitIP)
	addUniqueTag := func(dst *[]string, tag string) {
		tag = strings.TrimSpace(tag)
		if tag == "" {
			return
		}
		for _, existing := range *dst {
			if existing == tag {
				return
			}
		}
		*dst = append(*dst, tag)
	}

	if coreBlocked > 0 {
		addUniqueTag(&riskTags, "主流 AI 平台封禁当前 IP")
	}
	if unsupportedCount >= 3 {
		addUniqueTag(&riskTags, "出口地区不受主流 AI 支持")
	}
	if modeIsDirect {
		addUniqueTag(&riskTags, "代理处于直连模式")
	}
	if !report.ManualSelectSafe {
		addUniqueTag(&riskTags, "存在自动测速跳 IP 风险")
	}

	if unlockedCount == len(platforms) {
		addUniqueTag(&positiveTags, "五大 AI 平台全解锁")
	} else if unlockedCount >= 3 {
		addUniqueTag(&positiveTags, fmt.Sprintf("%d/%d 个 AI 平台可用", unlockedCount, len(platforms)))
	}
	if report.ManualSelectSafe {
		addUniqueTag(&positiveTags, "纯手动 select 防跳 IP")
	}
	if report.AIRoutingEnabled {
		addUniqueTag(&positiveTags, "已启用 AI 专用分流")
	}
	if report.StreamingRoutingEnabled {
		addUniqueTag(&positiveTags, "已启用流媒体解锁分流")
	}

	report.RiskTags = riskTags
	report.PositiveTags = positiveTags

	// If both exit IP and AI probes failed completely, return clean error verdict.
	if strings.TrimSpace(exitIP.IP) == "" && unlockedCount == 0 && blockedCount == 0 && unsupportedCount == 0 {
		errMsg := strings.TrimSpace(exitIP.Error)
		if errMsg == "" && errorCount > 0 {
			errMsg = "出口 IP 与 AI 平台均无法连通，请检查当前代理节点或网络连接状态。"
		}
		if errMsg == "" {
			errMsg = "未能获取到有效的出口 IP 或 AI 平台探测结果。"
		}
		report.Error = errMsg
		report.RiskLevel = "high"
		report.Verdict = "high_risk"
		report.VerdictTitle = "检测失败，节点疑似不可用"
		report.VerdictSummary = errMsg
		suggestions := append([]string(nil), extraNotes...)
		suggestions = append(suggestions, "建议切换其他可用节点，或使用「网站分流」排查基础连通性。")
		report.Suggestions = suggestions
		return
	}

	ipRiskLower := strings.ToLower(strings.TrimSpace(exitIP.RiskLevel))
	isHighRisk := exitIP.IsTor ||
		exitIP.IsAbuser ||
		exitIP.RepThreat >= 50 ||
		ipRiskLower == "high" ||
		ipRiskLower == "very_high" ||
		(exitIP.IP != "" && purity < 45) ||
		blockedCount >= 2 ||
		(coreUnlocked == 0 && (coreBlocked > 0 || unsupportedCount >= 3)) ||
		(unlockedCount == 0 && (blockedCount > 0 || unsupportedCount > 0))

	isCaution := exitIP.IsDatacenter ||
		exitIP.IsProxy ||
		exitIP.IsVPN ||
		exitIP.IsBroadcast ||
		exitIP.IsCrawler ||
		ipRiskLower == "elevated" ||
		strings.TrimSpace(exitIP.IP) == "" ||
		(exitIP.IP != "" && purity < 75) ||
		blockedCount > 0 ||
		unsupportedCount > 0 ||
		modeIsDirect ||
		!report.ManualSelectSafe ||
		(exitIP.IP != "" && unlockedCount < 3)

	ipTypeZh := formatIPTypeZh(exitIP)
	antiJumpNote := "当前采用纯手动 select 策略组，可防止会话中途自动跳 IP"
	if !report.ManualSelectSafe {
		antiJumpNote = "检测到自动测速切换策略组，存在中途跳 IP 风控隐患"
	} else if report.AIRoutingEnabled {
		antiJumpNote = "已启用「AI 专用」分流与纯手动 select 锁定，防跳 IP 稳定性良好"
	}

	switch {
	case isHighRisk:
		report.RiskLevel = "high"
		report.Verdict = "high_risk"
		report.VerdictTitle = "高风险，建议更换节点"
		report.VerdictSummary = fmt.Sprintf(
			"当前出口为%s（纯净度 %.0f/100），AI 平台可用 %d/%d；存在明显风控或地区受限风险，不建议登录主力 AI 账号。",
			ipTypeZh, report.PurityScore, unlockedCount, report.AITotalCount,
		)
	case isCaution:
		report.RiskLevel = "medium"
		report.Verdict = "caution"
		report.VerdictTitle = "谨慎使用"
		report.VerdictSummary = fmt.Sprintf(
			"当前出口为%s（纯净度 %.0f/100），AI 平台可用 %d/%d；%s，日常查询可用但主力付费账号建议优先选用家宽或原生节点。",
			ipTypeZh, report.PurityScore, unlockedCount, report.AITotalCount, antiJumpNote,
		)
	default:
		report.RiskLevel = "low"
		report.Verdict = "safe"
		report.VerdictTitle = "安全推荐"
		report.VerdictSummary = fmt.Sprintf(
			"当前出口为%s（纯净度 %.0f/100），AI 平台可用 %d/%d；%s，适合长期稳定使用主流 AI 服务。",
			ipTypeZh, report.PurityScore, unlockedCount, report.AITotalCount, antiJumpNote,
		)
	}

	suggestions := make([]string, 0, 6)
	addSug := func(s string) {
		s = strings.TrimSpace(s)
		if s == "" {
			return
		}
		for _, existing := range suggestions {
			if existing == s {
				return
			}
		}
		suggestions = append(suggestions, s)
	}

	for _, note := range extraNotes {
		addSug(note)
	}
	if !report.ManualSelectSafe {
		addSug("检测到配置包含自动测速切换策略组（如 url-test），可能触发 AI 账号异常风控，建议使用智能分组的纯手动 select 模式锁定出口节点。")
	}
	if report.ViaProxy && !report.AIRoutingEnabled {
		addSug("建议在「AI 专用」分组固定绑定高纯净度住宅或原生节点，与日常流量隔离。")
	}
	if exitIP.IsTor || exitIP.IsAbuser || exitIP.RepThreat >= 50 {
		addSug("当前出口 IP 存在 Tor 节点或历史滥用信誉风险，极易触发封号与频繁验证，请立即切换干净节点。")
	} else if exitIP.IsDatacenter || exitIP.IsProxy || exitIP.IsVPN {
		addSug("当前出口带有托管机房或共享代理特征，若遇到人机验证或账号受限，建议更换住宅家宽或原生落地节点。")
	}
	if len(blockedNames) > 0 {
		addSug(fmt.Sprintf("%s 已封禁当前出口 IP，建议更换其他地区或更高纯净度的落地节点。", strings.Join(blockedNames, "、")))
	}
	if len(unsupportedNames) > 0 {
		addSug(fmt.Sprintf("%s 不支持当前出口所在地区，建议切换至美国、日本、新加坡或欧洲等受支持地区节点。", strings.Join(unsupportedNames, "、")))
	}
	if len(suggestions) == 0 {
		addSug("当前出口纯净度与解锁表现均处于理想状态，建议固定使用当前节点并避免短时间内跨国频繁切换。")
	}
	report.Suggestions = suggestions
}

func finalizeExitRiskError(report model.ExitRiskReport, start time.Time, errMsg string) model.ExitRiskReport {
	report.DurationMs = time.Since(start).Milliseconds()
	report.Error = errMsg
	report.RiskLevel = "high"
	report.Verdict = "high_risk"
	report.VerdictTitle = "检测未完成"
	report.VerdictSummary = errMsg
	report.Suggestions = []string{"请检查代理运行状态或目标节点配置后重试。"}
	if report.ExitSlots == nil {
		report.ExitSlots = []model.ExitIPProfileSlot{}
	}
	if report.RiskTags == nil {
		report.RiskTags = []string{}
	}
	if report.PositiveTags == nil {
		report.PositiveTags = []string{}
	}
	if report.ExitIP.RiskTags == nil {
		report.ExitIP.RiskTags = []string{}
	}
	return report
}

func countStreamingUnlocked(s model.StreamingUnlock) int {
	items := []model.UnlockStatus{
		s.Netflix,
		s.DisneyPlus,
		s.YouTube,
		s.TikTok,
		s.Spotify,
		s.BilibiliHKMOTW,
	}
	count := 0
	for _, it := range items {
		if strings.EqualFold(strings.TrimSpace(it.Status), "unlocked") {
			count++
		}
	}
	return count
}

func skippedAIUnlock() model.AIUnlock {
	sk := model.UnlockStatus{Status: "skipped"}
	return model.AIUnlock{
		ChatGPT:    sk,
		Claude:     sk,
		Gemini:     sk,
		Perplexity: sk,
		Copilot:    sk,
	}
}

func skippedStreamingUnlock() model.StreamingUnlock {
	sk := model.UnlockStatus{Status: "skipped"}
	return model.StreamingUnlock{
		Netflix:        sk,
		DisneyPlus:     sk,
		YouTube:        sk,
		TikTok:         sk,
		Spotify:        sk,
		BilibiliHKMOTW: sk,
	}
}

func normalizeTargetKind(raw string) (string, bool) {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "", "active", "active_proxy":
		return "active", true
	case "direct":
		return "direct", true
	case "node":
		return "node", true
	default:
		return strings.TrimSpace(raw), false
	}
}

func normalizeTimeoutSec(sec int) int {
	if sec <= 0 {
		return 10
	}
	if sec < 5 {
		return 5
	}
	if sec > 30 {
		return 30
	}
	return sec
}

func resolveEffectiveMode(status model.ProxyRuntimeStatus, cfg model.MobileConfig) string {
	mode := strings.ToLower(strings.TrimSpace(status.Mode))
	if mode == "" {
		mode = strings.ToLower(strings.TrimSpace(cfg.Mode))
	}
	if mode != "rule" && mode != "global" && mode != "direct" {
		mode = "rule"
	}
	return mode
}

func isDirectOrReject(name string) bool {
	switch strings.ToUpper(strings.TrimSpace(name)) {
	case "DIRECT", "REJECT", "REJECT-DROP":
		return true
	default:
		return false
	}
}

func clampScore(v float64) float64 {
	if v < 0 {
		return 0
	}
	if v > 100 {
		return 100
	}
	return round2(v)
}

func formatIPTypeZh(info model.ExitIPInfo) string {
	switch {
	case info.IsResidential && info.IsNative:
		return "原生住宅家宽 IP"
	case info.IsResidential:
		return "住宅家宽 IP"
	case strings.EqualFold(info.IPType, "ISP"):
		return "ISP 宽带 IP"
	case info.IsNative && !info.IsDatacenter:
		return "原生 IP"
	case info.IsDatacenter:
		return "机房/托管商 IP"
	default:
		return "常规网络 IP"
	}
}

func findSlotIndex(slots []model.ExitIPProfileSlot, key string) int {
	if key == "" {
		return -1
	}
	for i := range slots {
		if slots[i].SlotKey == key {
			return i
		}
	}
	return -1
}

func appendUnique(dst []string, val string) []string {
	val = strings.TrimSpace(val)
	if val == "" {
		return dst
	}
	for _, s := range dst {
		if s == val {
			return dst
		}
	}
	return append(dst, val)
}

func fallbackText(s, fallback string) string {
	if strings.TrimSpace(s) != "" {
		return strings.TrimSpace(s)
	}
	return fallback
}

func emitProgress(fn func(model.DiagnosticsProgressEvent), ev model.DiagnosticsProgressEvent) {
	if fn == nil {
		return
	}
	defer func() { _ = recover() }()
	fn(ev)
}
