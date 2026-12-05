package proxycore

import (
	"context"
	"errors"
	"fmt"
	"slices"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/metacubex/mihomo/adapter/outboundgroup"
	"github.com/metacubex/mihomo/common/observable"
	"github.com/metacubex/mihomo/component/dialer"
	"github.com/metacubex/mihomo/component/resolver"
	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub/executor"
	"github.com/metacubex/mihomo/listener"
	mihomolog "github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel"
	"github.com/metacubex/mihomo/tunnel/statistic"

	"mihomoturbo-phone/core/model"
	"mihomoturbo-phone/core/subscription"
	"mihomoturbo-phone/core/vpn"
)

const (
	maxTrafficSamples          = 60
	maxLogEntries              = 300
	logFlushInterval           = 250 * time.Millisecond
	logFlushMaxBatch           = 32
	realSpeedSubTickInterval   = 250 * time.Millisecond
	realSpeedSubTicksPerSample = 4
	pssSampleIntervalTicks     = 5
	startupTrimDelay           = 3 * time.Second
	maxGroupTestWorkers        = 8
)

const minimalShutdownYAML = `mixed-port: 0
port: 0
socks-port: 0
redir-port: 0
tproxy-port: 0
allow-lan: false
mode: rule
log-level: error
ipv6: false
find-process-mode: "off"
geodata-mode: false
geodata-loader: memconservative
geo-auto-update: false
external-ui: ""
external-ui-name: ""
profile:
  store-selected: false
  store-fake-ip: false
dns:
  enable: false
  default-nameserver:
    - 223.5.5.5
  fallback-filter:
    geoip: false
tun:
  enable: false
proxies: []
proxy-groups: []
rules: []
`

// VPNProvider supplies VPN profiles, decrypted credentials, and the live StatusTracker.
type VPNProvider interface {
	AllProfiles() []model.VPNProfileRecord
	EnabledRuntimeItems() []VPNRuntimeItem
	StatusTracker() *vpn.StatusTracker
}

// Manager controls the full lifecycle of the embedded Mihomo proxy core on Android.
type Manager struct {
	opMu   sync.Mutex
	coreMu sync.Mutex

	homeDir string
	mem     *MemoryController

	running         atomic.Bool
	recordRealSpeed atomic.Bool
	activeTunFD     atomic.Int32
	logLevel        atomic.Int32
	nextLogID       atomic.Int64
	latestBps       atomic.Int64

	realSpeed *realSpeedTracker

	stateMu         sync.RWMutex
	vpnProvider     VPNProvider
	protectSocketFn func(fd int) bool
	starting             bool
	startedAt            time.Time
	sessionBaseUpTotal   int64
	sessionBaseDownTotal int64
	activeCfg            model.MobileConfig
	built           *BuiltConfig
	tunActive       bool
	lastError       string
	delayCache      map[string]int

	onStatusChanged func(model.ProxyRuntimeStatus)
	onTrafficSample func(model.ProxyTrafficSample)
	onLogBatch      func(model.ProxyLogBatch)
	onRealSpeedPeak func(RealSpeedSample)

	trafficMu   sync.Mutex
	trafficBuf  *trafficRing
	trafficStop chan struct{}
	trafficDone chan struct{}

	logMu   sync.Mutex
	logBuf  *logRing
	logSub  observable.Subscription[mihomolog.Event]
	logStop chan struct{}
	logDone chan struct{}
}

// NewManager creates an embedded Mihomo runtime Manager rooted at homeDir.
func NewManager(homeDir string, initialCfg model.MobileConfig) *Manager {
	cfg := model.CloneMobileConfig(initialCfg)
	model.NormalizeMobileConfig(&cfg)

	targetHome := strings.TrimSpace(homeDir)
	if targetHome == "" {
		targetHome = DefaultHomeDir
	}
	_ = InitHomeDir(targetHome)

	m := &Manager{
		homeDir:    targetHome,
		activeCfg:  cfg,
		delayCache: make(map[string]int),
		realSpeed:  newRealSpeedTracker(),
		trafficBuf: newTrafficRing(maxTrafficSamples),
		logBuf:     newLogRing(maxLogEntries),
	}
	m.logLevel.Store(int32(parseMihomoLogLevel(cfg.LogLevel)))
	m.recordRealSpeed.Store(cfg.RecordRealSpeedPeak)
	m.mem = NewMemoryController(cfg.LowMemoryMode, cfg.MemoryLimitMB)
	m.mem.SetTrafficRateFn(m.latestBps.Load)
	return m
}

// HomeDir returns the isolated Mihomo HomeDir path.
func (m *Manager) HomeDir() string {
	return m.homeDir
}

// IsRunning reports lock-free whether the embedded Mihomo runtime is active.
func (m *Manager) IsRunning() bool {
	return m.running.Load()
}

// ActiveTunFD returns the active Android VpnService TUN file descriptor (0 if pure proxy mode or stopped).
func (m *Manager) ActiveTunFD() int {
	return int(m.activeTunFD.Load())
}

// SetVPNProvider attaches the VPNProvider supplying enabled VPN configs and StatusTracker.
func (m *Manager) SetVPNProvider(provider VPNProvider) {
	m.stateMu.Lock()
	m.vpnProvider = provider
	m.stateMu.Unlock()
}

func (m *Manager) getVPNProvider() VPNProvider {
	m.stateMu.RLock()
	defer m.stateMu.RUnlock()
	return m.vpnProvider
}

// SetSocketProtector registers the Android VpnService.protect(fd) callback used to protect
// Mihomo's outbound sockets against routing loops when TUN mode is active.
func (m *Manager) SetSocketProtector(fn func(fd int) bool) {
	m.stateMu.Lock()
	m.protectSocketFn = fn
	m.stateMu.Unlock()
	m.syncSocketHook()
}

func (m *Manager) syncSocketHook() {
	m.stateMu.RLock()
	fn := m.protectSocketFn
	m.stateMu.RUnlock()

	if fn != nil && m.activeTunFD.Load() > 0 {
		dialer.DefaultSocketHook = func(network, address string, conn syscall.RawConn) error {
			if conn == nil {
				return nil
			}
			var protectErr error
			ctrlErr := conn.Control(func(fd uintptr) {
				if !fn(int(fd)) {
					protectErr = fmt.Errorf("protectSocket(%d) failed for %s %s", int(fd), network, address)
				}
			})
			if ctrlErr != nil {
				return ctrlErr
			}
			return protectErr
		}
		return
	}
	dialer.DefaultSocketHook = nil
}

// SetOnStatusChanged registers a callback invoked whenever ProxyRuntimeStatus transitions.
func (m *Manager) SetOnStatusChanged(fn func(model.ProxyRuntimeStatus)) {
	m.stateMu.Lock()
	m.onStatusChanged = fn
	m.stateMu.Unlock()
}

// SetOnTrafficSample registers a callback invoked on each 1-second traffic and memory tick.
func (m *Manager) SetOnTrafficSample(fn func(model.ProxyTrafficSample)) {
	m.stateMu.Lock()
	m.onTrafficSample = fn
	m.stateMu.Unlock()
}

// SetOnLogBatch registers a callback invoked when throttled log batches are flushed.
func (m *Manager) SetOnLogBatch(fn func(model.ProxyLogBatch)) {
	m.stateMu.Lock()
	m.onLogBatch = fn
	m.stateMu.Unlock()
}

// SetOnRealSpeedPeak registers a callback invoked whenever passive 2-second sustained traffic
// sets a new high-water mark on a proxy node.
func (m *Manager) SetOnRealSpeedPeak(fn func(RealSpeedSample)) {
	m.stateMu.Lock()
	m.onRealSpeedPeak = fn
	m.stateMu.Unlock()
}

// ApplyConfig updates non-restart runtime knobs (memory limits, log level, real speed recording).
func (m *Manager) ApplyConfig(cfg model.MobileConfig) {
	clean := model.CloneMobileConfig(cfg)
	model.NormalizeMobileConfig(&clean)
	m.mem.Configure(clean.LowMemoryMode, clean.MemoryLimitMB)
	m.SetLogLevel(clean.LogLevel)
	m.SetRecordRealSpeedPeak(clean.RecordRealSpeedPeak)

	m.stateMu.Lock()
	m.activeCfg = clean
	m.stateMu.Unlock()
}

// SetLogLevel updates both the in-memory log filter and Mihomo's global log level.
func (m *Manager) SetLogLevel(level string) {
	lvl := parseMihomoLogLevel(level)
	m.logLevel.Store(int32(lvl))
	if m.IsRunning() {
		mihomolog.SetLevel(lvl)
	}
	m.stateMu.Lock()
	m.activeCfg.LogLevel = lvl.String()
	m.stateMu.Unlock()
}

// SetRecordRealSpeedPeak toggles passive real-usage peak speed recording live.
func (m *Manager) SetRecordRealSpeedPeak(enabled bool) {
	prev := m.recordRealSpeed.Swap(enabled)
	m.stateMu.Lock()
	m.activeCfg.RecordRealSpeedPeak = enabled
	m.stateMu.Unlock()
	if prev != enabled && m.realSpeed != nil {
		m.realSpeed.ResetWindows()
	}
}

// ResetRealSpeedState clears tracked sliding windows and high-water marks.
func (m *Manager) ResetRealSpeedState() {
	if m.realSpeed != nil {
		m.realSpeed.Reset()
	}
}

// Start starts the embedded Mihomo core. When tunFd > 0, TUN is enabled with Android VpnService FD
// and dialer.DefaultSocketHook is bound to protectSocketFn. When tunFd <= 0, pure MixedPort proxy mode runs.
func (m *Manager) Start(ctx context.Context, tunFd int, input BuildInput) (model.ProxyRuntimeStatus, error) {
	input.TunFD = tunFd
	return m.applyRuntime(ctx, input, false)
}

// Reload recompiles and hot-reloads the embedded Mihomo core while preserving the active TUN FD.
func (m *Manager) Reload(ctx context.Context, input BuildInput) (model.ProxyRuntimeStatus, error) {
	if input.TunFD <= 0 {
		input.TunFD = m.ActiveTunFD()
	}
	return m.applyRuntime(ctx, input, true)
}

func (m *Manager) applyRuntime(ctx context.Context, input BuildInput, isReload bool) (model.ProxyRuntimeStatus, error) {
	if ctx != nil {
		if err := ctx.Err(); err != nil {
			return m.Status(), err
		}
	}

	m.opMu.Lock()
	defer m.opMu.Unlock()

	cfg := model.CloneMobileConfig(input.Config)
	model.NormalizeMobileConfig(&cfg)
	input.Config = cfg

	wasRunning := m.IsRunning()
	prevTunFD := m.ActiveTunFD()

	m.mem.Configure(cfg.LowMemoryMode, cfg.MemoryLimitMB)
	m.logLevel.Store(int32(parseMihomoLogLevel(cfg.LogLevel)))

	m.stateMu.Lock()
	m.starting = true
	m.lastError = ""
	m.stateMu.Unlock()
	m.notifyStatus()

	clearStarting := func(errMsg string) {
		m.stateMu.Lock()
		m.starting = false
		if errMsg != "" {
			m.lastError = errMsg
		}
		m.stateMu.Unlock()
		m.notifyStatus()
	}

	if err := InitHomeDir(m.homeDir); err != nil {
		clearStarting(err.Error())
		return m.Status(), err
	}

	var allVPNProfiles []model.VPNProfileRecord
	if vp := m.getVPNProvider(); vp != nil {
		if len(input.VPNItems) == 0 {
			input.VPNItems = vp.EnabledRuntimeItems()
		}
		allVPNProfiles = vp.AllProfiles()
	}

	built, err := BuildRuntimeConfig(input)
	if err != nil {
		clearStarting(err.Error())
		return m.Status(), err
	}

	m.startLogLoop()

	var prevVPNNames map[string]string
	if wasRunning {
		prevVPNNames = m.VPNRuntimeNames()
	}
	m.syncVPNTracker(allVPNProfiles, built.VPNProxyNames, true)

	// Install socket protector BEFORE ApplyConfig so initial VPN/DNS sockets are protected immediately.
	m.activeTunFD.Store(int32(built.TunFD))
	m.syncSocketHook()

	m.coreMu.Lock()
	var oldProxies map[string]constant.Proxy
	if wasRunning {
		oldProxies = tunnel.Proxies()
	}

	parsedCfg, parseErr := executor.ParseWithBytes([]byte(built.YAML))
	if parseErr != nil {
		m.coreMu.Unlock()
		m.activeTunFD.Store(int32(prevTunFD))
		m.syncSocketHook()
		if !wasRunning {
			m.stopLogLoop()
			m.markVPNTrackerStopped()
		} else {
			m.syncVPNTracker(allVPNProfiles, prevVPNNames, true)
		}
		err := fmt.Errorf("内核解析运行配置失败: %w", parseErr)
		clearStarting(err.Error())
		return m.Status(), err
	}

	executor.ApplyConfig(parsedCfg, true)
	closeReplacedProxies(oldProxies, parsedCfg.Proxies)

	ports := listener.GetPorts()
	tunConf := listener.GetTunConf()
	mixedOK := cfg.MixedPort == 0 || (ports != nil && ports.MixedPort == cfg.MixedPort)
	tunOK := !built.TunEnabled || tunConf.Enable

	if !mixedOK || !tunOK {
		var verifyErr error
		if !mixedOK {
			verifyErr = fmt.Errorf("混合代理端口 %d 启动监听失败，请检查端口是否被占用", cfg.MixedPort)
		} else {
			verifyErr = errors.New("虚拟网卡 (TUN) 启动失败，请确认 VpnService FD 有效")
		}

		needTeardown := !wasRunning || !mixedOK
		if needTeardown {
			m.applyShutdownConfigLocked()
			closeReplacedProxies(tunnel.Proxies(), nil)
			closeAllTrackedConnections()
			tunnel.OnSuspend()
			m.running.Store(false)
			m.activeTunFD.Store(0)
			m.syncSocketHook()
		} else {
			restoreSelectedNodesLocked(cfg.SelectedNodes)
			m.running.Store(true)
		}
		m.coreMu.Unlock()

		if needTeardown {
			m.stopTrafficLoop()
			m.mem.StopBackground()
			m.stopLogLoop()
			m.markVPNTrackerStopped()
			m.stateMu.Lock()
			m.tunActive = false
			m.startedAt = time.Time{}
			m.stateMu.Unlock()
		}
		clearStarting(verifyErr.Error())
		return m.Status(), verifyErr
	}

	restoreSelectedNodesLocked(cfg.SelectedNodes)
	m.coreMu.Unlock()

	builtCopy := built
	m.recordRealSpeed.Store(cfg.RecordRealSpeedPeak)
	if m.realSpeed != nil {
		m.realSpeed.ResetWindows()
	}

	m.stateMu.Lock()
	m.starting = false
	m.activeCfg = cfg
	m.built = &builtCopy
	m.tunActive = built.TunEnabled && tunConf.Enable
	m.lastError = ""
	if !wasRunning || m.startedAt.IsZero() {
		m.startedAt = time.Now()
		baseUp, baseDown := statistic.DefaultManager.Total()
		m.sessionBaseUpTotal = baseUp
		m.sessionBaseDownTotal = baseDown
	}
	if !isReload {
		m.delayCache = make(map[string]int)
	}
	m.running.Store(true)
	m.stateMu.Unlock()

	if !wasRunning {
		m.trafficMu.Lock()
		m.trafficBuf.Clear()
		m.trafficMu.Unlock()
	}

	m.startTrafficLoop()
	m.mem.StartIdleLoop(defaultIdleTrimInterval)
	if cfg.LowMemoryMode {
		reason := "proxy_started"
		if isReload {
			reason = "proxy_reloaded"
		}
		m.mem.ScheduleOptimize(startupTrimDelay, reason)
	}

	st := m.Status()
	m.notifyStatusWith(st)
	return st, nil
}

// Stop safely shuts down listeners, TUN, active connections, proxies, and background telemetry loops.
func (m *Manager) Stop() (model.ProxyRuntimeStatus, error) {
	m.opMu.Lock()
	defer m.opMu.Unlock()

	m.stateMu.RLock()
	lowMem := m.activeCfg.LowMemoryMode
	m.stateMu.RUnlock()

	m.stopTrafficLoop()
	m.mem.StopBackground()
	m.latestBps.Store(0)
	m.trafficMu.Lock()
	m.trafficBuf.Clear()
	m.trafficMu.Unlock()

	m.coreMu.Lock()
	ports := listener.GetPorts()
	hasOpenListener := (ports != nil && ports.MixedPort != 0) || listener.GetTunConf().Enable
	if m.IsRunning() || hasOpenListener {
		oldProxies := tunnel.Proxies()
		m.applyShutdownConfigLocked()
		closeReplacedProxies(oldProxies, tunnel.Proxies())
		closeAllTrackedConnections()
		tunnel.OnSuspend()
	}
	m.running.Store(false)
	m.activeTunFD.Store(0)
	m.syncSocketHook()
	m.coreMu.Unlock()

	m.stopLogLoop()
	m.markVPNTrackerStopped()

	m.stateMu.Lock()
	m.starting = false
	m.startedAt = time.Time{}
	m.tunActive = false
	m.lastError = ""
	m.stateMu.Unlock()

	if lowMem {
		m.mem.OptimizeNow("proxy_stopped")
	}

	st := m.Status()
	m.notifyStatusWith(st)
	return st, nil
}

// ResetNetwork closes stale tracked connections and flushes Mihomo's DNS caches when the mobile
// device switches between Wi-Fi and cellular networks.
func (m *Manager) ResetNetwork() int {
	closed := closeAllTrackedConnections()
	resolver.ClearCache()
	resolver.ResetConnection()
	m.AppendLog("info", fmt.Sprintf("[网络切换] 已重置网络状态：清理 DNS 缓存并断开 %d 条陈旧连接", closed))
	return closed
}

// SetMode switches the live Mihomo routing mode ("rule", "global", or "direct").
func (m *Manager) SetMode(mode string) (model.ProxyRuntimeStatus, error) {
	norm := strings.ToLower(strings.TrimSpace(mode))
	var tm tunnel.TunnelMode
	switch norm {
	case "rule":
		tm = tunnel.Rule
	case "global":
		tm = tunnel.Global
	case "direct":
		tm = tunnel.Direct
	default:
		return m.Status(), fmt.Errorf("不支持的代理模式: %q", mode)
	}

	m.coreMu.Lock()
	if m.IsRunning() {
		tunnel.SetMode(tm)
	}
	m.coreMu.Unlock()

	m.stateMu.Lock()
	m.activeCfg.Mode = norm
	m.stateMu.Unlock()

	st := m.Status()
	m.notifyStatusWith(st)
	return st, nil
}

// SelectProxy immediately switches the active outbound for a manual select proxy group.
func (m *Manager) SelectProxy(groupName, proxyName string) (model.ProxyRuntimeStatus, error) {
	group := strings.TrimSpace(groupName)
	proxy := strings.TrimSpace(proxyName)
	if group == "" || proxy == "" {
		return m.Status(), errors.New("策略组与节点名称均不能为空")
	}

	m.coreMu.Lock()
	if m.IsRunning() {
		proxies := tunnel.Proxies()
		target, ok := proxies[group]
		if !ok || target == nil {
			m.coreMu.Unlock()
			return m.Status(), fmt.Errorf("未找到策略组 %q", group)
		}
		if target.Type() != constant.Selector {
			m.coreMu.Unlock()
			return m.Status(), fmt.Errorf("策略组「%s」为订阅自动组，不支持手动固定切换", group)
		}
		selector, ok := target.Adapter().(outboundgroup.SelectAble)
		if !ok {
			m.coreMu.Unlock()
			return m.Status(), fmt.Errorf("策略组「%s」不支持手动切换", group)
		}
		if err := selector.Set(proxy); err != nil {
			m.coreMu.Unlock()
			return m.Status(), fmt.Errorf("策略组 %q 切换至 %q 失败: %w", group, proxy, err)
		}
	}
	m.coreMu.Unlock()

	m.stateMu.Lock()
	if m.activeCfg.SelectedNodes == nil {
		m.activeCfg.SelectedNodes = map[string]string{}
	}
	m.activeCfg.SelectedNodes[group] = proxy
	m.stateMu.Unlock()

	st := m.Status()
	m.notifyStatusWith(st)
	return st, nil
}

// ActiveProxyForGroup returns the currently effective leaf proxy name selected by groupName.
func (m *Manager) ActiveProxyForGroup(groupName string) (string, bool) {
	group := strings.TrimSpace(groupName)
	if group == "" {
		return "", false
	}

	if m.IsRunning() {
		return resolveActiveLeafFromMap(tunnel.Proxies(), group)
	}

	m.stateMu.RLock()
	defer m.stateMu.RUnlock()
	if sel, ok := m.activeCfg.SelectedNodes[group]; ok && strings.TrimSpace(sel) != "" {
		return strings.TrimSpace(sel), true
	}
	if m.built != nil {
		if members := m.built.GroupMembers[group]; len(members) > 0 {
			return members[0], true
		}
	}
	return "", false
}

// GetRuntimeProxy safely looks up an active Mihomo proxy adapter by exact runtime name while running.
func (m *Manager) GetRuntimeProxy(name string) (constant.Proxy, bool) {
	trimmed := strings.TrimSpace(name)
	if trimmed == "" || !m.IsRunning() {
		return nil, false
	}
	m.coreMu.Lock()
	defer m.coreMu.Unlock()
	if !m.IsRunning() {
		return nil, false
	}
	p, ok := tunnel.Proxies()[trimmed]
	if !ok || p == nil {
		return nil, false
	}
	return p, true
}

// VPNRuntimeNames returns a defensive copy of active profileID -> runtime proxy name mappings.
func (m *Manager) VPNRuntimeNames() map[string]string {
	if !m.IsRunning() {
		return nil
	}
	m.stateMu.RLock()
	defer m.stateMu.RUnlock()
	if m.built == nil || len(m.built.VPNProxyNames) == 0 {
		return nil
	}
	out := make(map[string]string, len(m.built.VPNProxyNames))
	for k, v := range m.built.VPNProxyNames {
		out[k] = v
	}
	return out
}

// ListProxyGroups returns all proxy groups and enriched proxy items for the Android Compose UI.
// Works both while running (live runtime state) and while stopped (synthesizes groups from BuildInput
// so users can browse and pre-select nodes before starting).
func (m *Manager) ListProxyGroups(input BuildInput) []model.ProxyGroupView {
	m.stateMu.RLock()
	built := cloneBuiltSnapshot(m.built)
	activeCfg := model.CloneMobileConfig(m.activeCfg)
	delays := make(map[string]int, len(m.delayCache))
	for k, v := range m.delayCache {
		delays[k] = v
	}
	m.stateMu.RUnlock()

	if !m.IsRunning() {
		cfg := model.CloneMobileConfig(input.Config)
		model.NormalizeMobileConfig(&cfg)
		activeCfg = cfg
		if len(input.Nodes) > 0 || len(input.VPNItems) > 0 {
			input.TunFD = 0
			if synthesized, err := BuildRuntimeConfig(input); err == nil {
				built = &synthesized
			}
		}
		if built == nil || len(built.GroupOrder) == 0 {
			return []model.ProxyGroupView{}
		}
		groupSet := make(map[string]struct{}, len(built.GroupOrder))
		for _, gName := range built.GroupOrder {
			groupSet[gName] = struct{}{}
		}
		out := make([]model.ProxyGroupView, 0, len(built.GroupOrder))
		for _, gName := range built.GroupOrder {
			members := built.GroupMembers[gName]
			now := activeCfg.SelectedNodes[gName]
			if len(members) > 0 && (now == "" || !slices.Contains(members, now)) {
				now = members[0]
			}
			items := make([]model.ProxyItemView, 0, len(members))
			for _, memberName := range members {
				items = append(items, buildProxyItemView(memberName, now, nil, built, groupSet, delays, input.RealSpeeds))
			}
			out = append(out, model.ProxyGroupView{
				Name:    gName,
				Type:    displayGroupType(built.GroupTypes[gName]),
				Now:     now,
				All:     append([]string(nil), members...),
				Items:   items,
				IconKey: groupIconKey(gName),
			})
		}
		return out
	}

	liveProxies := tunnel.Proxies()
	if len(liveProxies) == 0 {
		return []model.ProxyGroupView{}
	}

	groupOrder := make([]string, 0)
	seen := make(map[string]struct{})
	if built != nil {
		for _, gName := range built.GroupOrder {
			if p, ok := liveProxies[gName]; ok && p != nil {
				if _, isPG := p.Adapter().(outboundgroup.ProxyGroup); isPG {
					groupOrder = append(groupOrder, gName)
					seen[gName] = struct{}{}
				}
			}
		}
	}
	var extraGroups []string
	for name, p := range liveProxies {
		if name == "GLOBAL" || p == nil {
			continue
		}
		if _, dup := seen[name]; dup {
			continue
		}
		if _, isPG := p.Adapter().(outboundgroup.ProxyGroup); isPG {
			extraGroups = append(extraGroups, name)
		}
	}
	sort.Strings(extraGroups)
	groupOrder = append(groupOrder, extraGroups...)

	groupSet := make(map[string]struct{}, len(groupOrder))
	for _, gName := range groupOrder {
		groupSet[gName] = struct{}{}
	}

	out := make([]model.ProxyGroupView, 0, len(groupOrder))
	for _, gName := range groupOrder {
		p := liveProxies[gName]
		pg, ok := p.Adapter().(outboundgroup.ProxyGroup)
		if !ok {
			continue
		}
		now := pg.Now()
		all := make([]string, 0, len(pg.Proxies()))
		items := make([]model.ProxyItemView, 0, len(pg.Proxies()))
		for _, mp := range pg.Proxies() {
			if mp == nil {
				continue
			}
			memberName := mp.Name()
			all = append(all, memberName)
			items = append(items, buildProxyItemView(memberName, now, mp, built, groupSet, delays, input.RealSpeeds))
		}
		out = append(out, model.ProxyGroupView{
			Name:    gName,
			Type:    p.Type().String(),
			Now:     now,
			All:     all,
			Items:   items,
			Hidden:  pg.Hidden(),
			IconKey: groupIconKey(gName),
		})
	}
	return out
}

// TestProxyDelay executes a lightweight HTTP/URL-test RTT measurement on a single proxy.
func (m *Manager) TestProxyDelay(ctx context.Context, proxyName, testURL string, timeoutMs int) model.ProxyDelayResult {
	name := strings.TrimSpace(proxyName)
	if name == "" {
		return model.ProxyDelayResult{Error: "节点名称不能为空"}
	}
	if !m.IsRunning() {
		return model.ProxyDelayResult{Name: name, Error: "代理内核未运行"}
	}
	targetURL := strings.TrimSpace(testURL)
	if targetURL == "" {
		targetURL = DefaultTestURL
	}
	if timeoutMs <= 0 {
		timeoutMs = 5000
	} else if timeoutMs < 500 {
		timeoutMs = 500
	} else if timeoutMs > 15000 {
		timeoutMs = 15000
	}

	p, ok := tunnel.Proxies()[name]
	if !ok || p == nil {
		return model.ProxyDelayResult{Name: name, Error: "未找到目标节点"}
	}

	if ctx == nil {
		ctx = context.Background()
	}
	testCtx, cancel := context.WithTimeout(ctx, time.Duration(timeoutMs)*time.Millisecond)
	defer cancel()

	delay, err := p.URLTest(testCtx, targetURL, nil)
	if err != nil {
		m.stateMu.Lock()
		m.delayCache[name] = -1
		m.stateMu.Unlock()
		return model.ProxyDelayResult{
			Name:    name,
			Alive:   false,
			DelayMs: -1,
			Error:   err.Error(),
		}
	}

	ms := int(delay)
	if ms < 1 {
		ms = 1
	}
	m.stateMu.Lock()
	m.delayCache[name] = ms
	m.stateMu.Unlock()

	return model.ProxyDelayResult{
		Name:    name,
		Alive:   true,
		DelayMs: ms,
	}
}

// TestGroupDelay measures lightweight RTT latency concurrently (bounded to 8 workers)
// for all leaf proxies inside groupName.
func (m *Manager) TestGroupDelay(ctx context.Context, groupName, testURL string, timeoutMs int) []model.ProxyDelayResult {
	group := strings.TrimSpace(groupName)
	if group == "" || !m.IsRunning() {
		return []model.ProxyDelayResult{}
	}

	proxies := tunnel.Proxies()
	target, ok := proxies[group]
	if !ok || target == nil {
		return []model.ProxyDelayResult{}
	}
	pg, ok := target.Adapter().(outboundgroup.ProxyGroup)
	if !ok {
		return []model.ProxyDelayResult{}
	}

	candidates := make([]string, 0)
	seen := make(map[string]struct{})
	for _, mp := range pg.Proxies() {
		if mp == nil {
			continue
		}
		name := mp.Name()
		if _, dup := seen[name]; dup {
			continue
		}
		if _, isBuiltin := mihomoReservedTargets[name]; isBuiltin {
			continue
		}
		if _, isSubGroup := mp.Adapter().(outboundgroup.ProxyGroup); isSubGroup {
			continue
		}
		seen[name] = struct{}{}
		candidates = append(candidates, name)
	}
	if len(candidates) == 0 {
		return []model.ProxyDelayResult{}
	}

	results := make([]model.ProxyDelayResult, len(candidates))
	sem := make(chan struct{}, maxGroupTestWorkers)
	var wg sync.WaitGroup
	for idx, name := range candidates {
		wg.Add(1)
		sem <- struct{}{}
		go func(i int, pName string) {
			defer wg.Done()
			defer func() { <-sem }()
			results[i] = m.TestProxyDelay(ctx, pName, testURL, timeoutMs)
		}(idx, name)
	}
	wg.Wait()
	return results
}

// GetConnections returns a sorted snapshot of active connections tracked by Mihomo's statistic manager.
func (m *Manager) GetConnections() model.ProxyConnectionsSnapshot {
	snap := statistic.DefaultManager.Snapshot()
	items := make([]model.ProxyConnectionItem, 0, len(snap.Connections))
	for _, info := range snap.Connections {
		if info == nil {
			continue
		}
		item := model.ProxyConnectionItem{
			ID:          info.UUID.String(),
			Rule:        info.Rule,
			RulePayload: info.RulePayload,
			Chains:      append([]string(nil), info.Chain...),
			Upload:      info.UploadTotal.Load(),
			Download:    info.DownloadTotal.Load(),
			Start:       info.Start.Format(time.RFC3339),
		}
		if info.Metadata != nil {
			meta := info.Metadata
			item.Network = meta.NetWork.String()
			item.Type = meta.Type.String()
			item.Process = meta.Process
			if meta.DstIP.IsValid() {
				item.DstIP = meta.DstIP.String()
			}
			if meta.DstPort > 0 {
				item.DstPort = strconv.Itoa(int(meta.DstPort))
			}
			if meta.SrcIP.IsValid() {
				item.SrcIP = meta.SrcIP.String()
			}
			if meta.SrcPort > 0 {
				item.SrcPort = strconv.Itoa(int(meta.SrcPort))
			}
			host := strings.TrimSpace(meta.Host)
			if host == "" {
				host = strings.TrimSpace(meta.SniffHost)
			}
			if host == "" {
				host = item.DstIP
			}
			item.Host = host
		}
		items = append(items, item)
	}

	sort.Slice(items, func(i, j int) bool {
		if items[i].Start != items[j].Start {
			return items[i].Start > items[j].Start
		}
		return items[i].ID < items[j].ID
	})

	upTotal, downTotal := m.sessionTrafficTotals(snap.UploadTotal, snap.DownloadTotal)
	return model.ProxyConnectionsSnapshot{
		DownloadTotal: downTotal,
		UploadTotal:   upTotal,
		ActiveCount:   len(items),
		MemoryBytes:   GetProcessRSSBytes(),
		Connections:   items,
		Timestamp:     time.Now().Format(time.RFC3339),
	}
}

// CloseConnection closes a single tracked connection by UUID.
func (m *Manager) CloseConnection(id string) bool {
	trimmed := strings.TrimSpace(id)
	if trimmed == "" {
		return false
	}
	c := statistic.DefaultManager.Get(trimmed)
	if c == nil {
		return false
	}
	_ = c.Close()
	return true
}

// CloseAllConnections closes all currently active proxy connections.
func (m *Manager) CloseAllConnections() int {
	return closeAllTrackedConnections()
}

// GetTrafficHistory returns up to 60 1-second telemetry samples in chronological order.
func (m *Manager) GetTrafficHistory() []model.ProxyTrafficSample {
	m.trafficMu.Lock()
	defer m.trafficMu.Unlock()
	return m.trafficBuf.Snapshot()
}

// GetRecentLogs returns up to limit recent Mihomo core log entries from the ring buffer.
func (m *Manager) GetRecentLogs(limit int) []model.ProxyLogEntry {
	m.logMu.Lock()
	defer m.logMu.Unlock()
	return m.logBuf.Recent(limit)
}

// ClearLogs empties the in-memory Mihomo core log ring buffer.
func (m *Manager) ClearLogs() {
	m.logMu.Lock()
	m.logBuf.Clear()
	m.logMu.Unlock()
}

// OptimizeMemoryNow runs Go GC + FreeOSMemory() immediately and returns updated MemoryStats.
func (m *Manager) OptimizeMemoryNow(reason string) model.MemoryStats {
	return m.mem.OptimizeNow(reason)
}

// Status returns a consistent point-in-time snapshot of the embedded proxy runtime status.
func (m *Manager) Status() model.ProxyRuntimeStatus {
	running := m.IsRunning()

	m.stateMu.RLock()
	starting := m.starting
	cfg := m.activeCfg
	built := m.built
	tunActive := m.tunActive
	startedAt := m.startedAt
	lastErr := m.lastError
	m.stateMu.RUnlock()

	mode := cfg.Mode
	if running {
		mode = tunnel.Mode().String()
	}

	var uptimeSec int64
	startedAtStr := ""
	if running && !startedAt.IsZero() {
		startedAtStr = startedAt.Format(time.RFC3339)
		uptimeSec = max(0, int64(time.Since(startedAt).Seconds()))
	}

	activeGroup := primaryGroupNameForBuilt(built)
	selectedNode := ""
	if leaf, ok := m.ActiveProxyForGroup(activeGroup); ok {
		selectedNode = leaf
	}

	activeConns := 0
	if running {
		statistic.DefaultManager.Range(func(_ statistic.Tracker) bool {
			activeConns++
			return true
		})
	}

	st := model.ProxyRuntimeStatus{
		Running:           running,
		Starting:          starting,
		Mode:              mode,
		MixedPort:         cfg.MixedPort,
		AllowLan:          cfg.AllowLan,
		TunActive:         running && tunActive,
		StartedAt:         startedAtStr,
		UptimeSec:         uptimeSec,
		ActiveGroup:       activeGroup,
		SelectedNode:      selectedNode,
		ActiveConnections: activeConns,
		LastError:         lastErr,
		MemoryStats:       m.mem.Stats(),
	}

	if built != nil {
		st.ConfigSourceActive = built.ConfigSourceActive
		st.GroupStrategyActive = built.GroupStrategyActive
		st.GroupTemplateName = built.GroupTemplateName
		st.ActiveProfileLabel = built.ActiveProfileLabel
		st.ProxyCount = built.ProxyCount
		st.GroupCount = built.GroupCount
		if running {
			st.VPNCount = built.VPNCount
			st.VPNRuleCount = built.VPNRuleCount
		}
	} else {
		st.GroupStrategyActive = cfg.GroupStrategy
		if st.GroupStrategyActive == "" {
			st.GroupStrategyActive = "smart"
		}
	}

	return st
}

// AppendLog records an application-generated log entry into the ring buffer and emits it.
func (m *Manager) AppendLog(level, payload string) {
	if m == nil {
		return
	}
	msg := strings.TrimSpace(payload)
	if msg == "" {
		return
	}
	lvl := parseMihomoLogLevel(level)
	minLvl := mihomolog.LogLevel(m.logLevel.Load())
	if minLvl == mihomolog.SILENT || lvl < minLvl {
		return
	}
	entry := model.ProxyLogEntry{
		ID:        m.nextLogID.Add(1),
		Timestamp: time.Now().Format(time.RFC3339),
		Level:     lvl.String(),
		Payload:   msg,
	}
	m.logMu.Lock()
	m.logBuf.Push(entry)
	m.logMu.Unlock()

	m.stateMu.RLock()
	cb := m.onLogBatch
	m.stateMu.RUnlock()
	if cb != nil {
		cb(model.ProxyLogBatch{Entries: []model.ProxyLogEntry{entry}})
	}
}

// --- Background loops ---

func (m *Manager) startTrafficLoop() {
	m.trafficMu.Lock()
	if m.trafficStop != nil {
		m.trafficMu.Unlock()
		return
	}
	stopCh := make(chan struct{})
	doneCh := make(chan struct{})
	m.trafficStop = stopCh
	m.trafficDone = doneCh
	m.trafficMu.Unlock()

	go func() {
		defer close(doneCh)
		ticker := time.NewTicker(realSpeedSubTickInterval)
		defer ticker.Stop()

		subTickCount := 0
		sampleTickCount := 0
		var cachedPSSBytes uint64
		prevTrackers := make(map[string]*statistic.TrackerInfo)
		for {
			select {
			case <-stopCh:
				return
			case <-ticker.C:
				if !m.IsRunning() {
					clear(prevTrackers)
					continue
				}
				subTickCount++
				emitTraffic := subTickCount%realSpeedSubTicksPerSample == 0
				trackReal := m.recordRealSpeed.Load() && m.realSpeed != nil

				var connRecords []connTrafficRecord
				var currTrackers map[string]*statistic.TrackerInfo
				if trackReal {
					currTrackers = make(map[string]*statistic.TrackerInfo, len(prevTrackers))
				} else if len(prevTrackers) > 0 {
					clear(prevTrackers)
				}
				conns := 0
				if trackReal || emitTraffic {
					statistic.DefaultManager.Range(func(tr statistic.Tracker) bool {
						conns++
						if !trackReal || tr == nil {
							return true
						}
						info := tr.Info()
						if info == nil || len(info.Chain) == 0 {
							return true
						}
						id := info.UUID.String()
						isInner := info.Metadata != nil && info.Metadata.Type == constant.INNER
						if !isInner {
							currTrackers[id] = info
						}
						connRecords = append(connRecords, connTrafficRecord{
							ID:            id,
							LeafProxy:     m.extractLeafProxyFromChain(info.Chain),
							IsInner:       isInner,
							DownloadTotal: info.DownloadTotal.Load(),
							UploadTotal:   info.UploadTotal.Load(),
							Start:         info.Start,
						})
						return true
					})
				}

				if trackReal {
					for id, info := range prevTrackers {
						if _, stillOpen := currTrackers[id]; stillOpen || info == nil || len(info.Chain) == 0 {
							continue
						}
						isInner := info.Metadata != nil && info.Metadata.Type == constant.INNER
						connRecords = append(connRecords, connTrafficRecord{
							ID:            id,
							LeafProxy:     m.extractLeafProxyFromChain(info.Chain),
							IsInner:       isInner,
							DownloadTotal: info.DownloadTotal.Load(),
							UploadTotal:   info.UploadTotal.Load(),
							Start:         info.Start,
							Closed:        true,
						})
					}
					prevTrackers = currTrackers
				}

				now := time.Now()
				if trackReal {
					peaks, diags := m.realSpeed.ObserveSubTickDetailed(now, connRecords, m.lookupProxyMeta)
					if len(peaks) > 0 {
						m.emitRealSpeedPeaks(peaks)
					}
					for _, diag := range diags {
						m.AppendLog("info", "[实测网速] "+diag)
					}
				}

				if !emitTraffic {
					continue
				}

				sampleTickCount++
				goMemBytes := GetGoRuntimeMemoryBytes()
				if cachedPSSBytes == 0 || (sampleTickCount-1)%pssSampleIntervalTicks == 0 {
					cachedPSSBytes = GetProcessPSSBytes()
				}

				upBps, downBps := statistic.DefaultManager.Now()
				rawUpTotal, rawDownTotal := statistic.DefaultManager.Total()
				upTotal, downTotal := m.sessionTrafficTotals(rawUpTotal, rawDownTotal)
				m.latestBps.Store(upBps + downBps)

				sample := model.ProxyTrafficSample{
					Timestamp:         now.Format(time.RFC3339),
					UpBps:             upBps,
					DownBps:           downBps,
					UpTotal:           upTotal,
					DownTotal:         downTotal,
					ActiveConnections: conns,
					MemoryRSSBytes:    GetProcessRSSBytes(),
					MemoryGoBytes:     goMemBytes,
					MemoryPSSBytes:    cachedPSSBytes,
				}

				m.trafficMu.Lock()
				m.trafficBuf.Push(sample)
				m.trafficMu.Unlock()

				m.stateMu.RLock()
				cb := m.onTrafficSample
				m.stateMu.RUnlock()
				if cb != nil {
					cb(sample)
				}
			}
		}
	}()
}

func (m *Manager) stopTrafficLoop() {
	m.trafficMu.Lock()
	stopCh := m.trafficStop
	doneCh := m.trafficDone
	m.trafficStop = nil
	m.trafficDone = nil
	m.trafficMu.Unlock()

	if stopCh != nil {
		close(stopCh)
	}
	if doneCh != nil {
		<-doneCh
	}
}

func (m *Manager) startLogLoop() {
	m.logMu.Lock()
	if m.logSub != nil {
		m.logMu.Unlock()
		return
	}
	sub := mihomolog.Subscribe()
	stopCh := make(chan struct{})
	doneCh := make(chan struct{})
	m.logSub = sub
	m.logStop = stopCh
	m.logDone = doneCh
	m.logMu.Unlock()

	go func() {
		defer close(doneCh)
		ticker := time.NewTicker(logFlushInterval)
		defer ticker.Stop()

		pending := make([]model.ProxyLogEntry, 0, logFlushMaxBatch)
		flush := func() {
			if len(pending) == 0 {
				return
			}
			m.stateMu.RLock()
			cb := m.onLogBatch
			m.stateMu.RUnlock()
			if cb != nil {
				batch := make([]model.ProxyLogEntry, len(pending))
				copy(batch, pending)
				cb(model.ProxyLogBatch{Entries: batch})
			}
			pending = pending[:0]
		}

		for {
			select {
			case <-stopCh:
				flush()
				return
			case ev, ok := <-sub:
				if !ok {
					flush()
					return
				}
				if vp := m.getVPNProvider(); vp != nil {
					if tracker := vp.StatusTracker(); tracker != nil {
						tracker.ConsumeLog(ev.LogLevel.String(), ev.Payload)
					}
				}
				minLvl := mihomolog.LogLevel(m.logLevel.Load())
				if minLvl == mihomolog.SILENT || ev.LogLevel < minLvl {
					continue
				}
				entry := model.ProxyLogEntry{
					ID:        m.nextLogID.Add(1),
					Timestamp: time.Now().Format(time.RFC3339),
					Level:     ev.LogLevel.String(),
					Payload:   ev.Payload,
				}
				m.logMu.Lock()
				m.logBuf.Push(entry)
				m.logMu.Unlock()

				pending = append(pending, entry)
				if len(pending) >= logFlushMaxBatch {
					flush()
				}
			case <-ticker.C:
				flush()
			}
		}
	}()
}

func (m *Manager) stopLogLoop() {
	m.logMu.Lock()
	sub := m.logSub
	stopCh := m.logStop
	doneCh := m.logDone
	m.logSub = nil
	m.logStop = nil
	m.logDone = nil
	m.logMu.Unlock()

	if sub != nil {
		mihomolog.UnSubscribe(sub)
	}
	if stopCh != nil {
		close(stopCh)
	}
	if doneCh != nil {
		<-doneCh
	}
}

// --- Internal helpers ---

func (m *Manager) syncVPNTracker(profiles []model.VPNProfileRecord, runtimeNames map[string]string, coreRunning bool) {
	vp := m.getVPNProvider()
	if vp == nil {
		return
	}
	if tracker := vp.StatusTracker(); tracker != nil {
		tracker.SyncProfiles(profiles, runtimeNames, coreRunning)
	}
}

func (m *Manager) markVPNTrackerStopped() {
	vp := m.getVPNProvider()
	if vp == nil {
		return
	}
	if tracker := vp.StatusTracker(); tracker != nil {
		tracker.MarkStopped()
	}
}

func (m *Manager) applyShutdownConfigLocked() {
	stopCfg, err := executor.ParseWithBytes([]byte(minimalShutdownYAML))
	if err != nil || stopCfg == nil {
		return
	}
	executor.ApplyConfig(stopCfg, true)
}

func (m *Manager) notifyStatus() {
	m.notifyStatusWith(m.Status())
}

func (m *Manager) notifyStatusWith(st model.ProxyRuntimeStatus) {
	m.stateMu.RLock()
	cb := m.onStatusChanged
	m.stateMu.RUnlock()
	if cb != nil {
		cb(st)
	}
}

func (m *Manager) lookupProxyMeta(name string) (ProxyRuntimeMeta, bool) {
	m.stateMu.RLock()
	defer m.stateMu.RUnlock()
	if m.built == nil || len(m.built.ProxyMeta) == 0 {
		return ProxyRuntimeMeta{}, false
	}
	if meta, ok := m.built.ProxyMeta[name]; ok {
		return meta, true
	}
	if trimmed := strings.TrimSpace(name); trimmed != name {
		if meta, ok := m.built.ProxyMeta[trimmed]; ok {
			return meta, true
		}
	}
	return ProxyRuntimeMeta{}, false
}

func (m *Manager) extractLeafProxyFromChain(chain []string) string {
	if len(chain) == 0 {
		return ""
	}
	first := strings.TrimSpace(chain[0])
	if len(chain) == 1 {
		return first
	}
	m.stateMu.RLock()
	built := m.built
	m.stateMu.RUnlock()
	if built == nil {
		return first
	}
	for _, raw := range chain {
		name := strings.TrimSpace(raw)
		if name == "" {
			continue
		}
		if _, isGroup := built.GroupMembers[name]; isGroup {
			continue
		}
		return name
	}
	return first
}

func (m *Manager) emitRealSpeedPeaks(peaks []RealSpeedSample) {
	m.stateMu.RLock()
	cb := m.onRealSpeedPeak
	m.stateMu.RUnlock()

	// Update in-memory built metadata immediately.
	m.stateMu.Lock()
	if m.built != nil && m.built.ProxyMeta != nil {
		for _, p := range peaks {
			if meta, ok := m.built.ProxyMeta[p.ProxyName]; ok {
				if p.DownloadMbps > meta.RealPeakDownloadMbps {
					meta.RealPeakDownloadMbps = p.DownloadMbps
				}
				if p.UploadMbps > meta.RealPeakUploadMbps {
					meta.RealPeakUploadMbps = p.UploadMbps
				}
				meta.RealPeakAt = p.ObservedAt
				m.built.ProxyMeta[p.ProxyName] = meta
			}
		}
	}
	m.stateMu.Unlock()

	if cb == nil {
		return
	}
	for _, sample := range peaks {
		func(s RealSpeedSample) {
			defer func() { _ = recover() }()
			cb(s)
		}(sample)
	}
}

func restoreSelectedNodesLocked(selected map[string]string) {
	if len(selected) == 0 {
		return
	}
	proxies := tunnel.Proxies()
	for groupName, proxyName := range selected {
		p, ok := proxies[groupName]
		if !ok || p == nil || p.Type() != constant.Selector {
			continue
		}
		if sel, ok := p.Adapter().(outboundgroup.SelectAble); ok {
			_ = sel.Set(proxyName)
		}
	}
}

func closeReplacedProxies(oldProxies, currentProxies map[string]constant.Proxy) {
	if len(oldProxies) == 0 {
		return
	}
	liveSet := make(map[constant.Proxy]struct{}, len(currentProxies))
	for _, p := range currentProxies {
		if p != nil {
			liveSet[p] = struct{}{}
		}
	}
	for name, p := range oldProxies {
		if p == nil {
			continue
		}
		if _, isBuiltin := mihomoReservedTargets[name]; isBuiltin {
			continue
		}
		if _, stillLive := liveSet[p]; stillLive {
			continue
		}
		func(target constant.Proxy) {
			defer func() { _ = recover() }()
			_ = target.Close()
		}(p)
	}
}

func closeAllTrackedConnections() int {
	var toClose []statistic.Tracker
	statistic.DefaultManager.Range(func(c statistic.Tracker) bool {
		if c != nil {
			toClose = append(toClose, c)
		}
		return true
	})
	for _, c := range toClose {
		_ = c.Close()
	}
	return len(toClose)
}

func resolveActiveLeafFromMap(proxies map[string]constant.Proxy, startGroup string) (string, bool) {
	curr := strings.TrimSpace(startGroup)
	if curr == "" {
		return "", false
	}
	visited := make(map[string]struct{}, 8)
	for depth := 0; depth < 8; depth++ {
		if _, seen := visited[curr]; seen {
			return curr, true
		}
		visited[curr] = struct{}{}
		p, ok := proxies[curr]
		if !ok || p == nil {
			if depth == 0 {
				return "", false
			}
			return curr, true
		}
		pg, isGroup := p.Adapter().(outboundgroup.ProxyGroup)
		if !isGroup {
			return curr, true
		}
		next := strings.TrimSpace(pg.Now())
		if next == "" {
			return "", false
		}
		curr = next
	}
	return curr, true
}

func buildProxyItemView(
	name string,
	selectedName string,
	liveProxy constant.Proxy,
	built *BuiltConfig,
	groupSet map[string]struct{},
	delays map[string]int,
	realSpeeds map[string]model.RealSpeedRecord,
) model.ProxyItemView {
	item := model.ProxyItemView{
		Name:        name,
		DisplayName: subscription.CleanNodeDisplayName(name),
		Selected:    name == selectedName,
		Alive:       true,
	}

	if _, isBuiltin := mihomoReservedTargets[name]; isBuiltin {
		item.Kind = "builtin"
		item.Type = name
	} else if _, isGroup := groupSet[name]; isGroup {
		item.Kind = "group"
		item.Type = "Selector"
		if built != nil && built.GroupTypes != nil {
			if gt := built.GroupTypes[name]; gt != "" {
				item.Type = displayGroupType(gt)
			}
		}
	} else {
		item.Kind = "direct"
	}

	if liveProxy != nil {
		item.Type = liveProxy.Type().String()
		item.SupportUDP = liveProxy.SupportUDP()
		if last := liveProxy.LastDelayForTestUrl(DefaultTestURL); last > 0 && last < 0xffff {
			item.DelayMs = int(last)
			item.Alive = true
		}
	}

	if built != nil {
		if meta, ok := built.ProxyMeta[name]; ok {
			item.Kind = meta.Kind
			if meta.Protocol != "" && item.Kind != "group" && item.Kind != "builtin" {
				item.Type = meta.Protocol
			}
			item.NodeID = meta.NodeID
			item.CountryCode = meta.CountryCode
			item.CountryName = subscription.ResolveCountryLabelZh(meta.CountryCode, meta.CountryName)
			item.SupportUDP = item.SupportUDP || meta.SupportUDP
			item.Alive = meta.Alive
			item.RealPeakDownloadMbps = meta.RealPeakDownloadMbps
			item.RealPeakUploadMbps = meta.RealPeakUploadMbps
			item.RealPeakAt = meta.RealPeakAt
			item.DownloadMbps = meta.RealPeakDownloadMbps
			item.UploadMbps = meta.RealPeakUploadMbps
		}
	}

	if realSpeeds != nil && item.NodeID != "" {
		if rs, ok := realSpeeds[item.NodeID]; ok {
			if rs.DownloadMbps > item.RealPeakDownloadMbps {
				item.RealPeakDownloadMbps = rs.DownloadMbps
				item.DownloadMbps = rs.DownloadMbps
			}
			if rs.UploadMbps > item.RealPeakUploadMbps {
				item.RealPeakUploadMbps = rs.UploadMbps
				item.UploadMbps = rs.UploadMbps
			}
			if rs.ObservedAt != "" {
				item.RealPeakAt = rs.ObservedAt
			}
		}
	}

	if cached, ok := delays[name]; ok {
		item.DelayMs = cached
		if cached > 0 {
			item.Alive = true
		} else if cached < 0 && item.Kind != "group" && item.Kind != "builtin" {
			item.Alive = false
		}
	}

	item.ShortProtocol = subscription.ShortProtocol(item.Type, item.Kind)
	return item
}

func displayGroupType(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "url-test", "urltest":
		return "URLTest"
	case "fallback":
		return "Fallback"
	case "load-balance", "loadbalance":
		return "LoadBalance"
	default:
		return "Selector"
	}
}

func primaryGroupNameForBuilt(built *BuiltConfig) string {
	if built == nil || len(built.GroupOrder) == 0 {
		return GroupNameMain
	}
	isSelect := func(name string) bool {
		if built.GroupTypes == nil {
			return true
		}
		gt := built.GroupTypes[name]
		return gt == "" || gt == "select"
	}
	if _, hasMain := built.GroupMembers[GroupNameMain]; hasMain && isSelect(GroupNameMain) {
		return GroupNameMain
	}
	for _, gName := range built.GroupOrder {
		if isSelect(gName) {
			return gName
		}
	}
	return built.GroupOrder[0]
}

func cloneBuiltSnapshot(src *BuiltConfig) *BuiltConfig {
	if src == nil {
		return nil
	}
	cp := *src
	if src.VPNProxyNames != nil {
		cp.VPNProxyNames = make(map[string]string, len(src.VPNProxyNames))
		for k, v := range src.VPNProxyNames {
			cp.VPNProxyNames[k] = v
		}
	}
	if src.GroupOrder != nil {
		cp.GroupOrder = append([]string(nil), src.GroupOrder...)
	}
	if src.GroupMembers != nil {
		cp.GroupMembers = make(map[string][]string, len(src.GroupMembers))
		for k, v := range src.GroupMembers {
			cp.GroupMembers[k] = append([]string(nil), v...)
		}
	}
	if src.GroupTypes != nil {
		cp.GroupTypes = make(map[string]string, len(src.GroupTypes))
		for k, v := range src.GroupTypes {
			cp.GroupTypes[k] = v
		}
	}
	if src.ProxyMeta != nil {
		cp.ProxyMeta = make(map[string]ProxyRuntimeMeta, len(src.ProxyMeta))
		for k, v := range src.ProxyMeta {
			cp.ProxyMeta[k] = v
		}
	}
	return &cp
}

func groupIconKey(groupName string) string {
	switch groupName {
	case GroupNameMain:
		return "globe"
	case GroupNameVPN:
		return "shield"
	case GroupNameAI:
		return "sparkles"
	case GroupNameStreaming:
		return "tv"
	case GroupNameDevGoogle:
		return "code"
	case GroupNameSocial:
		return "message-circle"
	case GroupNameAppleMicrosoft:
		return "layers"
	case GroupNameDomestic:
		return "home"
	case GroupNameFallback:
		return "compass"
	default:
		if strings.HasSuffix(groupName, "节点") {
			return "map-pin"
		}
		return "folder"
	}
}

func parseMihomoLogLevel(raw string) mihomolog.LogLevel {
	norm := strings.ToLower(strings.TrimSpace(raw))
	if norm == "warn" {
		norm = "warning"
	}
	if lvl, ok := mihomolog.LogLevelMapping[norm]; ok {
		return lvl
	}
	return mihomolog.INFO
}

// --- Fixed-capacity ring buffers ---

type trafficRing struct {
	buf   []model.ProxyTrafficSample
	head  int
	count int
}

func newTrafficRing(capacity int) *trafficRing {
	if capacity <= 0 {
		capacity = maxTrafficSamples
	}
	return &trafficRing{buf: make([]model.ProxyTrafficSample, capacity)}
}

func (r *trafficRing) Push(sample model.ProxyTrafficSample) {
	if len(r.buf) == 0 {
		return
	}
	if r.count < len(r.buf) {
		r.buf[(r.head+r.count)%len(r.buf)] = sample
		r.count++
		return
	}
	r.buf[r.head] = sample
	r.head = (r.head + 1) % len(r.buf)
}

func (m *Manager) sessionTrafficTotals(rawUp, rawDown int64) (int64, int64) {
	if !m.IsRunning() {
		return 0, 0
	}
	m.stateMu.RLock()
	baseUp, baseDown := m.sessionBaseUpTotal, m.sessionBaseDownTotal
	m.stateMu.RUnlock()
	up := rawUp - baseUp
	if up < 0 {
		up = 0
	}
	down := rawDown - baseDown
	if down < 0 {
		down = 0
	}
	return up, down
}

func (r *trafficRing) Snapshot() []model.ProxyTrafficSample {
	out := make([]model.ProxyTrafficSample, r.count)
	for i := 0; i < r.count; i++ {
		out[i] = r.buf[(r.head+i)%len(r.buf)]
	}
	return out
}

func (r *trafficRing) Clear() {
	clear(r.buf)
	r.head = 0
	r.count = 0
}

type logRing struct {
	buf   []model.ProxyLogEntry
	head  int
	count int
}

func newLogRing(capacity int) *logRing {
	if capacity <= 0 {
		capacity = maxLogEntries
	}
	return &logRing{buf: make([]model.ProxyLogEntry, capacity)}
}

func (r *logRing) Push(entry model.ProxyLogEntry) {
	if len(r.buf) == 0 {
		return
	}
	if r.count < len(r.buf) {
		r.buf[(r.head+r.count)%len(r.buf)] = entry
		r.count++
		return
	}
	r.buf[r.head] = entry
	r.head = (r.head + 1) % len(r.buf)
}

func (r *logRing) Recent(limit int) []model.ProxyLogEntry {
	n := r.count
	if limit > 0 && limit < n {
		n = limit
	}
	startOffset := r.count - n
	out := make([]model.ProxyLogEntry, n)
	for i := 0; i < n; i++ {
		out[i] = r.buf[(r.head+startOffset+i)%len(r.buf)]
	}
	return out
}

func (r *logRing) Clear() {
	r.head = 0
	r.count = 0
}
