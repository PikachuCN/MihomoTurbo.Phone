package bridge

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/metacubex/mihomo/component/proxydialer"
	"github.com/metacubex/mihomo/constant"

	"mihomoturbo-phone/core/diagnostics"
	"mihomoturbo-phone/core/model"
	"mihomoturbo-phone/core/proxycore"
	"mihomoturbo-phone/core/store"
	"mihomoturbo-phone/core/subscription"
	"mihomoturbo-phone/core/vpn"
)

const (
	// EventProxyStatus is emitted whenever ProxyRuntimeStatus transitions.
	EventProxyStatus = "proxy:status"
	// EventProxyTraffic is emitted every 1s while the proxy core is running.
	EventProxyTraffic = "proxy:traffic"
	// EventProxyLogs is emitted in throttled batches for Mihomo core logs.
	EventProxyLogs = "proxy:logs"
	// EventVPNStatus is emitted whenever a VPN profile's live status/auth URL/node ID updates.
	EventVPNStatus = "vpn:status"
	// EventRealSpeedPeak is emitted whenever a node sets a new passive 2s sustained speed high-water mark.
	EventRealSpeedPeak = "real_speed:peak"
	// EventDiagnosticsProgress is emitted asynchronously while diagnostics probes execute.
	EventDiagnosticsProgress = "diagnostics:progress"
)

// InitResult summarizes core initialization state returned by Init / RPC "init".
type InitResult struct {
	DataDir            string                   `json:"dataDir"`
	HomeDir            string                   `json:"homeDir"`
	UsingKeystoreVault bool                     `json:"usingKeystoreVault"`
	VaultError         string                   `json:"vaultError,omitempty"`
	Status             model.ProxyRuntimeStatus `json:"status"`
	Config             model.MobileConfig       `json:"config"`
	GeoStatus          model.GeoDBStatus        `json:"geoStatus"`
	SubscriptionCount  int                      `json:"subscriptionCount"`
	NodeCount          int                      `json:"nodeCount"`
	VPNCount           int                      `json:"vpnCount"`
}

// SubscriptionListResult is returned by RPC "list_subscriptions".
type SubscriptionListResult struct {
	Subscriptions     []model.SubscriptionSource          `json:"subscriptions"`
	Templates         []model.SubscriptionTemplateSummary `json:"templates"`
	NodeCount         int                                 `json:"nodeCount"`
	RawNodeCount      int                                 `json:"rawNodeCount"`
	DedupRemovedCount int                                 `json:"dedupRemovedCount"`
	GroupStrategy     string                              `json:"groupStrategy"`
	TemplateSourceID  string                              `json:"groupTemplateSourceId"`
}

// SubscriptionMutationResult is returned by import_sub_url, import_sub_text, refresh_sub, refresh_all_subs, and delete_sub.
type SubscriptionMutationResult struct {
	Subscription      *model.SubscriptionSource           `json:"subscription,omitempty"`
	Subscriptions     []model.SubscriptionSource          `json:"subscriptions"`
	Templates         []model.SubscriptionTemplateSummary `json:"templates"`
	NodeCount         int                                 `json:"nodeCount"`
	RawNodeCount      int                                 `json:"rawNodeCount"`
	DedupRemovedCount int                                 `json:"dedupRemovedCount"`
	Warnings          []string                            `json:"warnings"`
}

type rpcSuccessEnvelope struct {
	OK   bool `json:"ok"`
	Data any  `json:"data"`
}

type rpcErrorEnvelope struct {
	OK    bool   `json:"ok"`
	Error string `json:"error"`
}

// App is the pure-Go (zero-CGO) application facade and unified JSON-RPC router
// bridging the Android Kotlin/JNI layer with store, subscription, vpn, and proxycore.
type App struct {
	mu             sync.RWMutex
	initialized    bool
	dataDir        string
	homeDir        string
	bundledGeoPath string

	store      *store.Store
	parser     *subscription.Parser
	vpnStore   *vpn.Store
	vpnVault   *vpn.SecretVault
	vpnTracker *vpn.StatusTracker
	manager    *proxycore.Manager
	geo        *proxycore.GeoUpdater
	diag       *diagnostics.Runner

	cbMu      sync.RWMutex
	emitFn    func(eventType, payloadJSON string)
	protectFn func(fd int) bool

	pushReloadMu    sync.Mutex
	pushReloadTimer *time.Timer
	pushReloadDelay time.Duration
	ovpnPushFetcher func(ctx context.Context, profile model.VPNProfileRecord, secrets vpn.VPNSecretBundle, dialFn func(ctx context.Context, network, addr string) (net.Conn, error)) (model.VPNPushedState, error)
}

// NewApp creates an uninitialized App instance. Call Init(...) before invoking business methods.
func NewApp() *App {
	return &App{}
}

// SetEventEmitter registers the callback that delivers asynchronous JSON events to Kotlin/tests.
func (a *App) SetEventEmitter(fn func(eventType, payloadJSON string)) {
	a.cbMu.Lock()
	a.emitFn = fn
	a.cbMu.Unlock()
}

// SetSocketProtector registers the Android VpnService.protect(fd) bridge callback.
func (a *App) SetSocketProtector(fn func(fd int) bool) {
	a.cbMu.Lock()
	a.protectFn = fn
	a.cbMu.Unlock()

	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	if mgr != nil {
		mgr.SetSocketProtector(a.protectSocket)
	}
}

// Emit serializes payload as JSON and invokes the registered event emitter safely.
func (a *App) Emit(eventType string, payload any) {
	a.cbMu.RLock()
	fn := a.emitFn
	a.cbMu.RUnlock()
	if fn == nil {
		return
	}
	var payloadJSON string
	switch v := payload.(type) {
	case string:
		payloadJSON = v
	default:
		raw, err := json.Marshal(v)
		if err != nil {
			return
		}
		payloadJSON = string(raw)
	}
	fn(eventType, payloadJSON)
}

func (a *App) protectSocket(fd int) bool {
	a.cbMu.RLock()
	fn := a.protectFn
	a.cbMu.RUnlock()
	if fn == nil {
		return true
	}
	return fn(fd)
}

// SetHTTPClient overrides the HTTP client used by subscription.Parser and proxycore.GeoUpdater (for tests).
func (a *App) SetHTTPClient(client *http.Client) {
	a.mu.RLock()
	p := a.parser
	g := a.geo
	a.mu.RUnlock()
	if p != nil && client != nil {
		p.SetHTTPClient(client)
	}
	if g != nil && client != nil {
		g.SetHTTPClient(client)
	}
}

// SetGeoMirrors overrides Country.mmdb download mirrors (for tests).
func (a *App) SetGeoMirrors(mirrors []string) {
	a.mu.RLock()
	g := a.geo
	a.mu.RUnlock()
	if g != nil {
		g.SetMirrors(mirrors)
	}
}

// SetDiagnosticsEndpoints overrides exit IP, unlock, and site probe endpoints (for tests).
func (a *App) SetDiagnosticsEndpoints(ep diagnostics.ProbeEndpoints) {
	a.mu.RLock()
	d := a.diag
	a.mu.RUnlock()
	if d != nil {
		d.SetEndpoints(ep)
	}
}

// Init initializes all persistent stores, the AES-256-GCM VPN secret vault (using Android Keystore
// masterKey when provided), bundled GeoIP synchronization, and the embedded Mihomo Manager.
func (a *App) Init(dataDir, bundledGeoPath string, vaultMasterKey []byte) (InitResult, error) {
	cleanDataDir := strings.TrimSpace(dataDir)
	if cleanDataDir == "" {
		return InitResult{}, errors.New("数据目录 dataDir 不能为空")
	}
	absDataDir, err := filepath.Abs(cleanDataDir)
	if err != nil {
		return InitResult{}, fmt.Errorf("解析数据目录失败: %w", err)
	}
	absDataDir = filepath.Clean(absDataDir)
	cleanBundled := strings.TrimSpace(bundledGeoPath)

	a.mu.Lock()
	defer a.mu.Unlock()

	// Idempotent re-init on the same dataDir: optionally upgrade/inject Keystore master key and re-sync bundled GeoIP.
	if a.initialized && a.dataDir == absDataDir {
		if len(vaultMasterKey) > 0 && a.vpnVault != nil {
			if err := a.vpnVault.SetMasterKey(vaultMasterKey); err != nil {
				return InitResult{}, fmt.Errorf("注入 VPN 密库主密钥失败: %w", err)
			}
		}
		if cleanBundled != "" && a.geo != nil {
			a.bundledGeoPath = cleanBundled
			a.geo.SyncBundled(cleanBundled)
		}
		return a.buildInitResultLocked(), nil
	}

	// Switching dataDir (mainly in tests): stop previous manager cleanly first.
	a.cancelDebouncedPushReload()
	if a.manager != nil {
		_, _ = a.manager.Stop()
	}

	if err := os.MkdirAll(absDataDir, 0o755); err != nil {
		return InitResult{}, fmt.Errorf("创建数据目录失败: %w", err)
	}

	homeDir := filepath.Join(absDataDir, "mihomo")
	if err := proxycore.InitHomeDir(homeDir); err != nil {
		return InitResult{}, fmt.Errorf("初始化 Mihomo 运行目录失败: %w", err)
	}

	st, err := store.New(absDataDir)
	if err != nil {
		return InitResult{}, fmt.Errorf("初始化配置存储失败: %w", err)
	}

	vpnStore, err := vpn.NewStore(filepath.Join(absDataDir, "vpn_profiles.json"))
	if err != nil {
		return InitResult{}, fmt.Errorf("初始化 VPN 配置存储失败: %w", err)
	}

	vaultPath := filepath.Join(absDataDir, "vpn_secrets.enc")
	var vpnVault *vpn.SecretVault
	if len(vaultMasterKey) > 0 {
		vpnVault, err = vpn.NewSecretVaultWithKey(vaultPath, vaultMasterKey)
	} else {
		vpnVault, err = vpn.NewSecretVault(vaultPath)
	}
	if err != nil && vpnVault == nil {
		return InitResult{}, fmt.Errorf("初始化 VPN 凭据密库失败: %w", err)
	}

	geoUpdater := proxycore.NewGeoUpdater(homeDir, cleanBundled)
	geoUpdater.SyncBundled(cleanBundled)

	vpnTracker := vpn.NewStatusTracker(func(upd model.VPNStatusUpdate) {
		a.Emit(EventVPNStatus, upd)
	})
	vpnTracker.SetOnOpenVPNPush(a.handlePassiveOpenVPNPush)

	cfg := st.GetConfig()
	mgr := proxycore.NewManager(homeDir, cfg)
	mgr.SetSocketProtector(a.protectSocket)
	mgr.SetOnStatusChanged(func(status model.ProxyRuntimeStatus) {
		a.Emit(EventProxyStatus, status)
	})
	mgr.SetOnTrafficSample(func(sample model.ProxyTrafficSample) {
		a.Emit(EventProxyTraffic, sample)
	})
	mgr.SetOnLogBatch(func(batch model.ProxyLogBatch) {
		a.Emit(EventProxyLogs, batch)
	})
	mgr.SetOnRealSpeedPeak(func(sample proxycore.RealSpeedSample) {
		a.mu.RLock()
		curStore := a.store
		a.mu.RUnlock()
		if curStore == nil {
			return
		}
		rec, improved, saveErr := curStore.ApplyRealSpeed(
			sample.NodeID,
			sample.ProxyName,
			sample.DownloadMbps,
			sample.UploadMbps,
			sample.ObservedAt,
		)
		if saveErr == nil && improved {
			a.Emit(EventRealSpeedPeak, rec)
		}
	})

	a.dataDir = absDataDir
	a.homeDir = homeDir
	a.bundledGeoPath = cleanBundled
	a.store = st
	a.parser = subscription.NewParser()
	a.vpnStore = vpnStore
	a.vpnVault = vpnVault
	a.vpnTracker = vpnTracker
	a.manager = mgr
	a.geo = geoUpdater
	a.diag = diagnostics.NewRunner(&diagInspectorAdapter{app: a})
	a.initialized = true

	mgr.SetVPNProvider(a)
	vpnTracker.SyncProfiles(vpnStore.List(), nil, false)

	return a.buildInitResultLocked(), nil
}

func (a *App) buildInitResultLocked() InitResult {
	vaultErr := ""
	usingKeystore := false
	if a.vpnVault != nil {
		usingKeystore = a.vpnVault.UsingExternalMasterKey()
		if err := a.vpnVault.LoadError(); err != nil {
			vaultErr = err.Error()
		}
	}
	return InitResult{
		DataDir:            a.dataDir,
		HomeDir:            a.homeDir,
		UsingKeystoreVault: usingKeystore,
		VaultError:         vaultErr,
		Status:             a.manager.Status(),
		Config:             a.store.GetConfig(),
		GeoStatus:          a.geo.Status(),
		SubscriptionCount:  len(a.store.ListSubscriptions()),
		NodeCount:          len(a.store.ListNodes()),
		VPNCount:           len(a.vpnStore.List()),
	}
}

// --- proxycore.VPNProvider implementation ---

// AllProfiles implements proxycore.VPNProvider.
func (a *App) AllProfiles() []model.VPNProfileRecord {
	a.mu.RLock()
	vs := a.vpnStore
	a.mu.RUnlock()
	if vs == nil {
		return nil
	}
	return vs.List()
}

// EnabledRuntimeItems implements proxycore.VPNProvider.
func (a *App) EnabledRuntimeItems() []proxycore.VPNRuntimeItem {
	a.mu.RLock()
	vs := a.vpnStore
	vv := a.vpnVault
	a.mu.RUnlock()
	if vs == nil {
		return nil
	}
	enabled := vs.ListEnabled()
	items := make([]proxycore.VPNRuntimeItem, 0, len(enabled))
	for _, rec := range enabled {
		var secrets vpn.VPNSecretBundle
		if vv != nil {
			secrets, _ = vv.Get(rec.ID)
		}
		items = append(items, proxycore.VPNRuntimeItem{
			Profile: rec,
			Secrets: secrets,
		})
	}
	return items
}

// StatusTracker implements proxycore.VPNProvider.
func (a *App) StatusTracker() *vpn.StatusTracker {
	a.mu.RLock()
	t := a.vpnTracker
	a.mu.RUnlock()
	return t
}

// --- Core Lifecycle Convenience Methods (used by JNI nativeStartCore / nativeStopCore) ---

// StartCore starts the embedded Mihomo proxy core using persisted subscriptions, VPNs, and config.
// When tunFd > 0, Android VpnService TUN takeover is enabled with socket protection;
// when tunFd <= 0, pure local MixedPort proxy mode is used.
func (a *App) StartCore(ctx context.Context, tunFd int) (model.ProxyRuntimeStatus, error) {
	mgr, input, err := a.prepareBuildInput(tunFd)
	if err != nil {
		return model.ProxyRuntimeStatus{}, err
	}
	return mgr.Start(ctx, tunFd, input)
}

// StopCore stops the embedded Mihomo proxy core cleanly.
func (a *App) StopCore() (model.ProxyRuntimeStatus, error) {
	a.cancelDebouncedPushReload()
	a.mu.RLock()
	mgr := a.manager
	initOK := a.initialized
	a.mu.RUnlock()
	if !initOK || mgr == nil {
		return model.ProxyRuntimeStatus{}, errors.New("核心尚未初始化，请先调用 init")
	}
	return mgr.Stop()
}

// ReloadCore recompiles and hot-reloads the running Mihomo core, preserving the active TUN FD when tunFd <= 0.
func (a *App) ReloadCore(ctx context.Context, tunFd int) (model.ProxyRuntimeStatus, error) {
	mgr, input, err := a.prepareBuildInput(tunFd)
	if err != nil {
		return model.ProxyRuntimeStatus{}, err
	}
	return mgr.Reload(ctx, input)
}

func (a *App) prepareBuildInput(tunFd int) (*proxycore.Manager, proxycore.BuildInput, error) {
	a.mu.RLock()
	initOK := a.initialized
	mgr := a.manager
	st := a.store
	geo := a.geo
	a.mu.RUnlock()

	if !initOK || mgr == nil || st == nil {
		return nil, proxycore.BuildInput{}, errors.New("核心尚未初始化，请先调用 init")
	}

	hasGeo := false
	if geo != nil {
		hasGeo = geo.HasVerifiedGeoIP()
	}

	input := proxycore.BuildInput{
		Subscriptions:    st.ListSubscriptions(),
		Nodes:            st.ListNodes(),
		RealSpeeds:       st.AllRealSpeeds(),
		Config:           st.GetConfig(),
		Templates:        st,
		VPNItems:         a.EnabledRuntimeItems(),
		HasVerifiedGeoIP: hasGeo,
		TunFD:            tunFd,
	}
	return mgr, input, nil
}

func (a *App) ensureInitialized() error {
	a.mu.RLock()
	ok := a.initialized
	a.mu.RUnlock()
	if !ok {
		return errors.New("核心尚未初始化，请先调用 init")
	}
	return nil
}

// --- Unified JSON-RPC Router ---

// Dispatch routes a method name and JSON payload to the corresponding Go core handler and returns
// a deterministic JSON envelope: {"ok":true,"data":...} or {"ok":false,"error":"..."}.
func (a *App) Dispatch(method, payloadJSON string) string {
	data, err := a.dispatchInternal(strings.TrimSpace(method), payloadJSON)
	if err != nil {
		return encodeError(err)
	}
	return encodeSuccess(data)
}

func encodeSuccess(data any) string {
	raw, err := json.Marshal(rpcSuccessEnvelope{OK: true, Data: data})
	if err != nil {
		return encodeError(fmt.Errorf("序列化响应失败: %w", err))
	}
	return string(raw)
}

func encodeError(err error) string {
	msg := "未知错误"
	if err != nil && strings.TrimSpace(err.Error()) != "" {
		msg = err.Error()
	}
	raw, mErr := json.Marshal(rpcErrorEnvelope{OK: false, Error: msg})
	if mErr != nil {
		return `{"ok":false,"error":"内部序列化错误"}`
	}
	return string(raw)
}

func decodePayload(payloadJSON string, dst any) error {
	trimmed := strings.TrimSpace(payloadJSON)
	if trimmed == "" || trimmed == "null" || trimmed == "{}" {
		return nil
	}
	if err := json.Unmarshal([]byte(trimmed), dst); err != nil {
		return fmt.Errorf("解析请求参数失败: %w", err)
	}
	return nil
}

func (a *App) dispatchInternal(method, payloadJSON string) (any, error) {
	if method == "" {
		return nil, errors.New("RPC 方法名不能为空")
	}

	if method == "init" {
		return a.handleInit(payloadJSON)
	}

	if err := a.ensureInitialized(); err != nil {
		return nil, err
	}

	switch method {
	// Proxy core lifecycle & control
	case "start_proxy":
		return a.handleStartProxy(payloadJSON)
	case "stop_proxy":
		return a.StopCore()
	case "reload_proxy":
		return a.handleReloadProxy(payloadJSON)
	case "reset_network":
		return a.handleResetNetwork()
	case "set_mode":
		return a.handleSetMode(payloadJSON)
	case "select_proxy":
		return a.handleSelectProxy(payloadJSON)
	case "test_node_delay":
		return a.handleTestNodeDelay(payloadJSON)
	case "test_group_delay":
		return a.handleTestGroupDelay(payloadJSON)
	case "list_groups":
		return a.handleListGroups()
	case "get_status":
		return a.handleGetStatus()
	case "optimize_memory":
		return a.handleOptimizeMemory(payloadJSON)
	case "get_traffic_history":
		return a.handleGetTrafficHistory()

	// Subscriptions
	case "list_subscriptions":
		return a.handleListSubscriptions()
	case "import_sub_url":
		return a.handleImportSubURL(payloadJSON)
	case "import_sub_text":
		return a.handleImportSubText(payloadJSON)
	case "refresh_sub":
		return a.handleRefreshSub(payloadJSON)
	case "refresh_all_subs":
		return a.handleRefreshAllSubs()
	case "delete_sub":
		return a.handleDeleteSub(payloadJSON)
	case "set_group_strategy":
		return a.handleSetGroupStrategy(payloadJSON)

	// VPN Center
	case "list_vpns":
		return a.handleListVPNs()
	case "get_vpn_detail":
		return a.handleGetVPNDetail(payloadJSON)
	case "save_vpn":
		return a.handleSaveVPN(payloadJSON)
	case "toggle_vpn":
		return a.handleToggleVPN(payloadJSON)
	case "delete_vpn":
		return a.handleDeleteVPN(payloadJSON)
	case "probe_vpn":
		return a.handleProbeVPN(payloadJSON)
	case "reset_vpn_state":
		return a.handleResetVPNState(payloadJSON)
	case "preview_vpn_yaml":
		return a.handlePreviewVPNYAML(payloadJSON)
	case "import_vpn_wireguard":
		return a.handleImportVPNWireGuard(payloadJSON)
	case "import_vpn_openvpn":
		return a.handleImportVPNOpenVPN(payloadJSON)
	case "import_vpn_yaml":
		return a.handleImportVPNYAML(payloadJSON)
	case "sync_vpn_pushed_routes":
		return a.handleSyncVPNPushedRoutes(payloadJSON)
	case "promote_vpn_pushed_routes":
		return a.handlePromoteVPNPushedRoutes(payloadJSON)

	// Config, telemetry, connections, logs, GeoIP
	case "get_config":
		return a.handleGetConfig()
	case "save_config":
		return a.handleSaveConfig(payloadJSON)
	case "reset_real_speeds":
		return a.handleResetRealSpeeds(payloadJSON)
	case "get_connections":
		return a.handleGetConnections()
	case "close_connection":
		return a.handleCloseConnection(payloadJSON)
	case "close_all_connections":
		return a.handleCloseAllConnections()
	case "get_logs":
		return a.handleGetLogs(payloadJSON)
	case "clear_logs":
		return a.handleClearLogs()
	case "get_geo_status":
		return a.handleGetGeoStatus()
	case "update_geo_db":
		return a.handleUpdateGeoDB()
	case "import_geo_db":
		return a.handleImportGeoDB(payloadJSON)

	// Exit IP risk, unlock & site routing diagnostics
	case "diag_list_targets":
		return a.handleDiagListTargets()
	case "diag_check_exit_risk":
		return a.handleDiagCheckExitRisk(payloadJSON)
	case "diag_check_streaming":
		return a.handleDiagCheckStreaming(payloadJSON)
	case "diag_check_sites":
		return a.handleDiagCheckSites(payloadJSON)
	case "diag_check_custom_site":
		return a.handleDiagCheckCustomSite(payloadJSON)

	default:
		return nil, fmt.Errorf("未知的 RPC 方法: %q", method)
	}
}

// --- RPC Handlers: Core Lifecycle & Proxy ---

func (a *App) handleInit(payloadJSON string) (InitResult, error) {
	var req struct {
		DataDir              string `json:"dataDir"`
		BundledGeoPath       string `json:"bundledGeoPath"`
		VaultMasterKeyBase64 string `json:"vaultMasterKeyBase64"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return InitResult{}, err
	}
	var masterKey []byte
	if k := strings.TrimSpace(req.VaultMasterKeyBase64); k != "" {
		decoded, err := base64.StdEncoding.DecodeString(k)
		if err != nil {
			return InitResult{}, fmt.Errorf("解码 vaultMasterKeyBase64 失败: %w", err)
		}
		masterKey = decoded
	}
	return a.Init(req.DataDir, req.BundledGeoPath, masterKey)
}

func (a *App) handleStartProxy(payloadJSON string) (model.ProxyRuntimeStatus, error) {
	var req struct {
		TunFD int `json:"tunFd"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.ProxyRuntimeStatus{}, err
	}
	return a.StartCore(context.Background(), req.TunFD)
}

func (a *App) handleReloadProxy(payloadJSON string) (model.ProxyRuntimeStatus, error) {
	var req struct {
		TunFD int `json:"tunFd"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.ProxyRuntimeStatus{}, err
	}
	return a.ReloadCore(context.Background(), req.TunFD)
}

func (a *App) handleResetNetwork() (map[string]any, error) {
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	closed := mgr.ResetNetwork()
	return map[string]any{"closedConnections": closed}, nil
}

func (a *App) handleSetMode(payloadJSON string) (model.ProxyRuntimeStatus, error) {
	var req struct {
		Mode string `json:"mode"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.ProxyRuntimeStatus{}, err
	}
	mode := strings.ToLower(strings.TrimSpace(req.Mode))
	if mode != "rule" && mode != "global" && mode != "direct" {
		return model.ProxyRuntimeStatus{}, fmt.Errorf("不支持的代理模式: %q", req.Mode)
	}

	a.mu.RLock()
	st := a.store
	mgr := a.manager
	a.mu.RUnlock()

	if _, err := st.UpdateConfig(func(cfg *model.MobileConfig) error {
		cfg.Mode = mode
		return nil
	}); err != nil {
		return model.ProxyRuntimeStatus{}, err
	}
	return mgr.SetMode(mode)
}

func (a *App) handleSelectProxy(payloadJSON string) (model.ProxyRuntimeStatus, error) {
	var req struct {
		Group string `json:"group"`
		Proxy string `json:"proxy"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.ProxyRuntimeStatus{}, err
	}
	group := strings.TrimSpace(req.Group)
	proxy := strings.TrimSpace(req.Proxy)
	if group == "" || proxy == "" {
		return model.ProxyRuntimeStatus{}, errors.New("策略组与节点名称不能为空")
	}

	a.mu.RLock()
	st := a.store
	mgr := a.manager
	a.mu.RUnlock()

	status, err := mgr.SelectProxy(group, proxy)
	if err != nil {
		return status, err
	}
	if _, saveErr := st.SetSelectedNode(group, proxy); saveErr != nil {
		return status, saveErr
	}
	return status, nil
}

func (a *App) handleTestNodeDelay(payloadJSON string) (model.ProxyDelayResult, error) {
	var req struct {
		Name      string `json:"name"`
		URL       string `json:"url"`
		TimeoutMs int    `json:"timeoutMs"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.ProxyDelayResult{}, err
	}
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	return mgr.TestProxyDelay(context.Background(), req.Name, req.URL, req.TimeoutMs), nil
}

func (a *App) handleTestGroupDelay(payloadJSON string) ([]model.ProxyDelayResult, error) {
	var req struct {
		Group     string `json:"group"`
		URL       string `json:"url"`
		TimeoutMs int    `json:"timeoutMs"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return nil, err
	}
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	res := mgr.TestGroupDelay(context.Background(), req.Group, req.URL, req.TimeoutMs)
	if res == nil {
		res = []model.ProxyDelayResult{}
	}
	return res, nil
}

func (a *App) handleListGroups() ([]model.ProxyGroupView, error) {
	mgr, input, err := a.prepareBuildInput(0)
	if err != nil {
		return nil, err
	}
	groups := mgr.ListProxyGroups(input)
	if groups == nil {
		groups = []model.ProxyGroupView{}
	}
	return groups, nil
}

func (a *App) handleGetStatus() (model.ProxyRuntimeStatus, error) {
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	return mgr.Status(), nil
}

func (a *App) handleOptimizeMemory(payloadJSON string) (model.MemoryStats, error) {
	var req struct {
		Reason string `json:"reason"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.MemoryStats{}, err
	}
	reason := strings.TrimSpace(req.Reason)
	if reason == "" {
		reason = "manual"
	}
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	return mgr.OptimizeMemoryNow(reason), nil
}

func (a *App) handleGetTrafficHistory() ([]model.ProxyTrafficSample, error) {
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	hist := mgr.GetTrafficHistory()
	if hist == nil {
		hist = []model.ProxyTrafficSample{}
	}
	return hist, nil
}

// --- RPC Handlers: Subscriptions ---

func (a *App) handleListSubscriptions() (SubscriptionListResult, error) {
	a.mu.RLock()
	st := a.store
	a.mu.RUnlock()

	subs := st.ListSubscriptions()
	if subs == nil {
		subs = []model.SubscriptionSource{}
	}
	templates := st.TemplateSummaries()
	if templates == nil {
		templates = []model.SubscriptionTemplateSummary{}
	}
	rawCount, removedCount := st.SubscriptionCounts()
	cfg := st.GetConfig()

	return SubscriptionListResult{
		Subscriptions:     subs,
		Templates:         templates,
		NodeCount:         len(st.ListNodes()),
		RawNodeCount:      rawCount,
		DedupRemovedCount: removedCount,
		GroupStrategy:     cfg.GroupStrategy,
		TemplateSourceID:  cfg.GroupTemplateSourceID,
	}, nil
}

func (a *App) handleImportSubURL(payloadJSON string) (SubscriptionMutationResult, error) {
	var req struct {
		Name      string `json:"name"`
		URL       string `json:"url"`
		UserAgent string `json:"userAgent"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return SubscriptionMutationResult{}, err
	}
	rawURL := strings.TrimSpace(req.URL)
	if rawURL == "" {
		return SubscriptionMutationResult{}, errors.New("订阅链接不能为空")
	}
	parsedURL, err := url.Parse(rawURL)
	if err != nil || (parsedURL.Scheme != "http" && parsedURL.Scheme != "https") || parsedURL.Host == "" {
		return SubscriptionMutationResult{}, errors.New("请输入有效的 http:// 或 https:// 订阅链接")
	}

	name := strings.TrimSpace(req.Name)
	if name == "" {
		name = parsedURL.Host
	}

	src := model.SubscriptionSource{
		ID:        generateSubID(),
		Name:      name,
		Type:      "url",
		URL:       rawURL,
		UserAgent: strings.TrimSpace(req.UserAgent),
		Enabled:   true,
	}
	return a.importOrUpdateSubscription(src, true)
}

func (a *App) handleImportSubText(payloadJSON string) (SubscriptionMutationResult, error) {
	var req struct {
		Name    string `json:"name"`
		Content string `json:"content"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return SubscriptionMutationResult{}, err
	}
	content := strings.TrimSpace(req.Content)
	if content == "" {
		return SubscriptionMutationResult{}, errors.New("导入的节点或订阅文本不能为空")
	}
	name := strings.TrimSpace(req.Name)
	if name == "" {
		name = "文本订阅 " + time.Now().Format("01-02 15:04")
	}

	src := model.SubscriptionSource{
		ID:         generateSubID(),
		Name:       name,
		Type:       "text",
		RawContent: content,
		Enabled:    true,
	}
	return a.importOrUpdateSubscription(src, true)
}

func (a *App) handleRefreshSub(payloadJSON string) (SubscriptionMutationResult, error) {
	var req struct {
		ID string `json:"id"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return SubscriptionMutationResult{}, err
	}
	id := strings.TrimSpace(req.ID)
	if id == "" {
		return SubscriptionMutationResult{}, errors.New("订阅 ID 不能为空")
	}

	a.mu.RLock()
	st := a.store
	a.mu.RUnlock()

	src, ok := st.GetSubscription(id)
	if !ok {
		return SubscriptionMutationResult{}, fmt.Errorf("未找到 ID 为 %q 的订阅源", id)
	}
	return a.importOrUpdateSubscription(src, false)
}

func (a *App) importOrUpdateSubscription(src model.SubscriptionSource, isNew bool) (SubscriptionMutationResult, error) {
	a.mu.RLock()
	st := a.store
	parser := a.parser
	a.mu.RUnlock()

	parsedNodes, tpl, hasTpl, warnings, err := parser.ParseSourceWithTemplate(context.Background(), src, src.UserAgent)
	if err != nil {
		if !isNew {
			src.LastError = err.Error()
			_ = st.UpsertSubscription(src)
		}
		return SubscriptionMutationResult{}, err
	}

	if len(parsedNodes) == 0 {
		parseErr := errors.New("未从订阅中解析到有效代理节点")
		if !isNew {
			src.LastError = parseErr.Error()
			_ = st.UpsertSubscription(src)
		}
		return SubscriptionMutationResult{}, parseErr
	}

	now := time.Now().Format(time.RFC3339)
	src.LastUpdated = now
	src.LastError = ""
	src.RawNodeCount = len(parsedNodes)
	src.HasTemplate = hasTpl && len(tpl.ProxyGroups) > 0

	if src.HasTemplate {
		tpl.SourceID = src.ID
		tpl.SourceName = src.Name
		tpl.UpdatedAt = now
		if err := st.UpsertTemplate(tpl); err != nil {
			warnings = append(warnings, fmt.Sprintf("保存订阅分组模板失败: %v", err))
		}
	} else {
		_ = st.DeleteTemplate(src.ID)
	}

	subs := st.ListSubscriptions()
	updated := false
	for i := range subs {
		if subs[i].ID == src.ID {
			subs[i] = src
			updated = true
			break
		}
	}
	if !updated {
		subs = append(subs, src)
	}

	// Preserve existing nodes from other subscriptions, resetting Name to OriginalName so re-dedup is idempotent.
	existingNodes := st.ListNodes()
	combinedRaw := make([]model.ProxyNode, 0, len(existingNodes)+len(parsedNodes))
	for _, n := range existingNodes {
		if n.SourceID == src.ID {
			continue
		}
		if strings.TrimSpace(n.OriginalName) != "" {
			n.Name = n.OriginalName
		}
		combinedRaw = append(combinedRaw, n)
	}
	if src.Enabled {
		combinedRaw = append(combinedRaw, parsedNodes...)
	}

	uniqueNodes, rawCount, removedCount := parser.Deduplicate(combinedRaw)
	recountSubscriptionNodes(subs, uniqueNodes)
	for i := range subs {
		if subs[i].ID == src.ID {
			src = subs[i]
			break
		}
	}

	if err := st.SaveSubscriptionsAndNodes(subs, uniqueNodes, rawCount, removedCount); err != nil {
		return SubscriptionMutationResult{}, err
	}

	if reloadWarn := a.reloadIfRunning(context.Background()); reloadWarn != "" {
		warnings = append(warnings, reloadWarn)
	}

	return a.buildSubMutationResult(&src, warnings), nil
}

func (a *App) handleRefreshAllSubs() (SubscriptionMutationResult, error) {
	a.mu.RLock()
	st := a.store
	parser := a.parser
	a.mu.RUnlock()

	subs := st.ListSubscriptions()
	if len(subs) == 0 {
		return a.buildSubMutationResult(nil, []string{"当前没有可刷新的订阅源"}), nil
	}

	existingBySource := make(map[string][]model.ProxyNode)
	for _, n := range st.ListNodes() {
		if strings.TrimSpace(n.OriginalName) != "" {
			n.Name = n.OriginalName
		}
		existingBySource[n.SourceID] = append(existingBySource[n.SourceID], n)
	}

	now := time.Now().Format(time.RFC3339)
	combinedRaw := make([]model.ProxyNode, 0)
	warnings := make([]string, 0)
	successCount := 0
	enabledCount := 0

	for i := range subs {
		if !subs[i].Enabled {
			continue
		}
		enabledCount++
		nodes, tpl, hasTpl, w, err := parser.ParseSourceWithTemplate(context.Background(), subs[i], subs[i].UserAgent)
		if len(w) > 0 {
			warnings = append(warnings, w...)
		}
		if err != nil {
			subs[i].LastError = err.Error()
			warnings = append(warnings, fmt.Sprintf("订阅「%s」刷新失败（已保留原有节点）: %v", subs[i].Name, err))
			combinedRaw = append(combinedRaw, existingBySource[subs[i].ID]...)
			continue
		}
		if len(nodes) == 0 {
			subs[i].LastError = "未解析到有效代理节点"
			warnings = append(warnings, fmt.Sprintf("订阅「%s」未返回有效节点（已保留原有节点）", subs[i].Name))
			combinedRaw = append(combinedRaw, existingBySource[subs[i].ID]...)
			continue
		}

		successCount++
		subs[i].LastUpdated = now
		subs[i].LastError = ""
		subs[i].RawNodeCount = len(nodes)
		subs[i].HasTemplate = hasTpl && len(tpl.ProxyGroups) > 0

		if subs[i].HasTemplate {
			tpl.SourceID = subs[i].ID
			tpl.SourceName = subs[i].Name
			tpl.UpdatedAt = now
			_ = st.UpsertTemplate(tpl)
		} else {
			_ = st.DeleteTemplate(subs[i].ID)
		}
		combinedRaw = append(combinedRaw, nodes...)
	}

	uniqueNodes, rawCount, removedCount := parser.Deduplicate(combinedRaw)
	recountSubscriptionNodes(subs, uniqueNodes)

	if err := st.SaveSubscriptionsAndNodes(subs, uniqueNodes, rawCount, removedCount); err != nil {
		return SubscriptionMutationResult{}, err
	}

	if enabledCount > 0 && successCount == 0 && len(uniqueNodes) == 0 {
		return SubscriptionMutationResult{}, errors.New("所有订阅源刷新均失败，请检查网络连接或订阅链接")
	}

	if reloadWarn := a.reloadIfRunning(context.Background()); reloadWarn != "" {
		warnings = append(warnings, reloadWarn)
	}

	return a.buildSubMutationResult(nil, warnings), nil
}

func (a *App) handleDeleteSub(payloadJSON string) (SubscriptionMutationResult, error) {
	var req struct {
		ID string `json:"id"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return SubscriptionMutationResult{}, err
	}
	id := strings.TrimSpace(req.ID)
	if id == "" {
		return SubscriptionMutationResult{}, errors.New("订阅 ID 不能为空")
	}

	a.mu.RLock()
	st := a.store
	parser := a.parser
	a.mu.RUnlock()

	subs := st.ListSubscriptions()
	nextSubs := make([]model.SubscriptionSource, 0, len(subs))
	found := false
	for _, sub := range subs {
		if sub.ID == id {
			found = true
			continue
		}
		nextSubs = append(nextSubs, sub)
	}
	if !found {
		return SubscriptionMutationResult{}, fmt.Errorf("未找到 ID 为 %q 的订阅源", id)
	}

	_ = st.DeleteTemplate(id)

	remainingRaw := make([]model.ProxyNode, 0)
	for _, n := range st.ListNodes() {
		if n.SourceID == id {
			continue
		}
		if strings.TrimSpace(n.OriginalName) != "" {
			n.Name = n.OriginalName
		}
		remainingRaw = append(remainingRaw, n)
	}

	uniqueNodes, rawCount, removedCount := parser.Deduplicate(remainingRaw)
	recountSubscriptionNodes(nextSubs, uniqueNodes)

	if err := st.SaveSubscriptionsAndNodes(nextSubs, uniqueNodes, rawCount, removedCount); err != nil {
		return SubscriptionMutationResult{}, err
	}

	cfg := st.GetConfig()
	if cfg.GroupTemplateSourceID == id {
		_, _ = st.UpdateConfig(func(c *model.MobileConfig) error {
			c.GroupTemplateSourceID = ""
			return nil
		})
	}

	warnings := []string{}
	if reloadWarn := a.reloadOrStopIfEmpty(context.Background()); reloadWarn != "" {
		warnings = append(warnings, reloadWarn)
	}

	return a.buildSubMutationResult(nil, warnings), nil
}

func (a *App) handleSetGroupStrategy(payloadJSON string) (map[string]any, error) {
	var req struct {
		Strategy         string `json:"strategy"`
		TemplateSourceID string `json:"templateSourceId"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return nil, err
	}
	strategy := strings.ToLower(strings.TrimSpace(req.Strategy))
	if !model.IsValidGroupStrategy(strategy) {
		return nil, fmt.Errorf("不支持的分组策略: %q（仅支持 smart、fine_grained、overseas_only、minimal 或 subscription）", req.Strategy)
	}

	a.mu.RLock()
	st := a.store
	mgr := a.manager
	a.mu.RUnlock()

	tplID := strings.TrimSpace(req.TemplateSourceID)
	if strategy == model.GroupStrategySubscription {
		if tplID != "" {
			if _, ok := st.GetTemplate(tplID); !ok {
				return nil, fmt.Errorf("未找到订阅源 %q 对应的分组模板", tplID)
			}
		} else if len(st.ListTemplates()) == 0 {
			return nil, errors.New("当前没有包含 Clash 分组模板的订阅源，请先导入 YAML 订阅")
		}
	}

	updatedCfg, err := st.UpdateConfig(func(cfg *model.MobileConfig) error {
		cfg.GroupStrategy = strategy
		if strategy == model.GroupStrategySubscription {
			cfg.GroupTemplateSourceID = tplID
		} else if req.TemplateSourceID != "" {
			cfg.GroupTemplateSourceID = tplID
		}
		return nil
	})
	if err != nil {
		return nil, err
	}

	status := mgr.Status()
	if mgr.IsRunning() {
		status, err = a.ReloadCore(context.Background(), 0)
		if err != nil {
			return nil, err
		}
	}
	return map[string]any{
		"config": updatedCfg,
		"status": status,
	}, nil
}

func (a *App) buildSubMutationResult(sub *model.SubscriptionSource, warnings []string) SubscriptionMutationResult {
	a.mu.RLock()
	st := a.store
	a.mu.RUnlock()

	subs := st.ListSubscriptions()
	if subs == nil {
		subs = []model.SubscriptionSource{}
	}
	templates := st.TemplateSummaries()
	if templates == nil {
		templates = []model.SubscriptionTemplateSummary{}
	}
	if warnings == nil {
		warnings = []string{}
	}
	rawCount, removedCount := st.SubscriptionCounts()

	return SubscriptionMutationResult{
		Subscription:      sub,
		Subscriptions:     subs,
		Templates:         templates,
		NodeCount:         len(st.ListNodes()),
		RawNodeCount:      rawCount,
		DedupRemovedCount: removedCount,
		Warnings:          warnings,
	}
}

func recountSubscriptionNodes(subs []model.SubscriptionSource, uniqueNodes []model.ProxyNode) {
	counts := make(map[string]int, len(subs))
	for _, n := range uniqueNodes {
		counts[n.SourceID]++
	}
	for i := range subs {
		subs[i].NodeCount = counts[subs[i].ID]
	}
}

// --- RPC Handlers: VPN Center ---

func (a *App) handleListVPNs() ([]model.VPNProfileSummary, error) {
	a.mu.RLock()
	vs := a.vpnStore
	vv := a.vpnVault
	vt := a.vpnTracker
	a.mu.RUnlock()

	profiles := vs.List()
	conflictsByID := vpn.DetectRoutingConflicts(profiles)
	out := make([]model.VPNProfileSummary, 0, len(profiles))
	for _, rec := range profiles {
		out = append(out, buildVPNSummary(rec, vv, vt, conflictsByID[rec.ID]))
	}
	return out, nil
}

func (a *App) handleGetVPNDetail(payloadJSON string) (model.VPNProfileDetail, error) {
	var req struct {
		ID string `json:"id"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.VPNProfileDetail{}, err
	}
	id := strings.TrimSpace(req.ID)
	if id == "" {
		return model.VPNProfileDetail{}, errors.New("VPN 配置 ID 不能为空")
	}

	a.mu.RLock()
	vs := a.vpnStore
	vv := a.vpnVault
	vt := a.vpnTracker
	a.mu.RUnlock()

	rec, ok := vs.Get(id)
	if !ok {
		return model.VPNProfileDetail{}, fmt.Errorf("未找到 ID 为 %q 的 VPN 配置", id)
	}
	return model.VPNProfileDetail{
		Profile:    rec,
		SecretMask: vv.HasSecretFlags(rec.ID),
		Runtime:    vt.Get(rec.ID),
	}, nil
}

func (a *App) handleSaveVPN(payloadJSON string) (model.VPNProfileDetail, error) {
	var input model.VPNProfileInput
	if err := decodePayload(payloadJSON, &input); err != nil {
		return model.VPNProfileDetail{}, err
	}

	a.mu.RLock()
	vs := a.vpnStore
	vv := a.vpnVault
	vt := a.vpnTracker
	mgr := a.manager
	a.mu.RUnlock()

	rec := input.ToRecord()
	if strings.TrimSpace(rec.ID) == "" {
		rec.ID = vpn.GenerateProfileID()
	}
	if err := vpn.NormalizeProfileRecord(&rec); err != nil {
		return model.VPNProfileDetail{}, err
	}

	existingSecrets, _ := vv.Get(rec.ID)
	mergedSecrets := vpn.MergeSecrets(existingSecrets, input.Secrets)

	if err := vpn.ValidateProfile(rec, mergedSecrets); err != nil {
		return model.VPNProfileDetail{}, err
	}

	saved, err := vs.Upsert(rec)
	if err != nil {
		return model.VPNProfileDetail{}, err
	}
	if err := vv.Set(saved.ID, mergedSecrets); err != nil {
		return model.VPNProfileDetail{}, err
	}

	vt.SyncProfiles(vs.List(), mgr.VPNRuntimeNames(), mgr.IsRunning())
	_ = a.reloadOrStopIfEmpty(context.Background())

	return model.VPNProfileDetail{
		Profile:    saved,
		SecretMask: vpn.MaskForBundle(mergedSecrets),
		Runtime:    vt.Get(saved.ID),
	}, nil
}

func (a *App) handleToggleVPN(payloadJSON string) (model.VPNProfileSummary, error) {
	var req struct {
		ID      string `json:"id"`
		Enabled bool   `json:"enabled"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.VPNProfileSummary{}, err
	}
	id := strings.TrimSpace(req.ID)
	if id == "" {
		return model.VPNProfileSummary{}, errors.New("VPN 配置 ID 不能为空")
	}

	a.mu.RLock()
	vs := a.vpnStore
	vv := a.vpnVault
	vt := a.vpnTracker
	mgr := a.manager
	a.mu.RUnlock()

	if req.Enabled {
		rec, ok := vs.Get(id)
		if !ok {
			return model.VPNProfileSummary{}, fmt.Errorf("未找到 ID 为 %q 的 VPN 配置", id)
		}
		secrets, _ := vv.Get(id)
		if err := vpn.ValidateProfile(rec, secrets); err != nil {
			return model.VPNProfileSummary{}, err
		}
	}

	updated, err := vs.SetEnabled(id, req.Enabled)
	if err != nil {
		return model.VPNProfileSummary{}, err
	}

	vt.SyncProfiles(vs.List(), mgr.VPNRuntimeNames(), mgr.IsRunning())
	_ = a.reloadOrStopIfEmpty(context.Background())

	conflictsByID := vpn.DetectRoutingConflicts(vs.List())
	return buildVPNSummary(updated, vv, vt, conflictsByID[updated.ID]), nil
}

func (a *App) handleDeleteVPN(payloadJSON string) (map[string]any, error) {
	var req struct {
		ID string `json:"id"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return nil, err
	}
	id := strings.TrimSpace(req.ID)
	if id == "" {
		return nil, errors.New("VPN 配置 ID 不能为空")
	}

	a.mu.RLock()
	vs := a.vpnStore
	vv := a.vpnVault
	vt := a.vpnTracker
	mgr := a.manager
	homeDir := a.homeDir
	a.mu.RUnlock()

	rec, existed := vs.Get(id)
	deleted, err := vs.Delete(id)
	if err != nil {
		return nil, err
	}
	if !deleted {
		return nil, fmt.Errorf("未找到 ID 为 %q 的 VPN 配置", id)
	}
	_ = vv.Delete(id)

	if existed && vpn.HasStateDir(rec.Protocol) {
		if subdir := vpn.StateSubdir(rec.Protocol, rec.ID, "vpn"); subdir != "" {
			_ = os.RemoveAll(filepath.Join(homeDir, filepath.FromSlash(subdir)))
		}
	}

	vt.SyncProfiles(vs.List(), mgr.VPNRuntimeNames(), mgr.IsRunning())
	_ = a.reloadOrStopIfEmpty(context.Background())

	return map[string]any{
		"deleted": true,
		"id":      id,
	}, nil
}

func (a *App) handleProbeVPN(payloadJSON string) (model.VPNProbeResult, error) {
	var req struct {
		ID        string `json:"id"`
		Mode      string `json:"mode"`
		Target    string `json:"target"`
		TimeoutMs int    `json:"timeoutMs"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.VPNProbeResult{}, err
	}
	id := strings.TrimSpace(req.ID)
	if id == "" {
		return model.VPNProbeResult{}, errors.New("VPN 配置 ID 不能为空")
	}

	a.mu.RLock()
	vs := a.vpnStore
	vv := a.vpnVault
	vt := a.vpnTracker
	mgr := a.manager
	a.mu.RUnlock()

	rec, ok := vs.Get(id)
	if !ok {
		return model.VPNProbeResult{}, fmt.Errorf("未找到 ID 为 %q 的 VPN 配置", id)
	}

	probeCfg := rec.Probe
	if m := strings.TrimSpace(req.Mode); m != "" {
		probeCfg.Mode = m
	}
	if t := strings.TrimSpace(req.Target); t != "" {
		probeCfg.Target = t
	}
	if req.TimeoutMs > 0 {
		probeCfg.TimeoutMs = req.TimeoutMs
	}

	var res model.VPNProbeResult
	if mgr.IsRunning() {
		if names := mgr.VPNRuntimeNames(); len(names) > 0 {
			if runtimeName := names[id]; runtimeName != "" {
				if proxy, found := mgr.GetRuntimeProxy(runtimeName); found {
					res = vpn.ProbeProxy(context.Background(), proxy, probeCfg)
					res.ProfileID = id
					res = reconcileWakeAuthProbeResult(res, vt.Get(id))
					vt.RecordProbe(id, res)
					return res, nil
				}
			}
		}
	}

	secrets, _ := vv.Get(id)
	res = vpn.ProbeProfileIsolated(context.Background(), rec, secrets, probeCfg)
	res = reconcileWakeAuthProbeResult(res, vt.Get(id))
	vt.RecordProbe(id, res)
	return res, nil
}

func reconcileWakeAuthProbeResult(res model.VPNProbeResult, rt model.VPNRuntimeInfo) model.VPNProbeResult {
	if res.Mode != "wake" || res.OK || rt.State != model.VPNStateAuthRequired {
		return res
	}
	res.OK = true
	res.Error = ""
	res.RTTMs = 0
	switch {
	case strings.TrimSpace(rt.AuthURL) != "":
		res.Message = "已唤醒隧道，请点击卡片上的授权链接在浏览器完成登录"
	case strings.TrimSpace(rt.ZeroTierNodeID) != "":
		res.Message = fmt.Sprintf("已唤醒 ZeroTier 节点（%s），请复制节点 ID 前往控制台勾选授权", rt.ZeroTierNodeID)
	default:
		res.Message = "已唤醒隧道，请按卡片提示完成设备授权"
	}
	return res
}

func (a *App) handleResetVPNState(payloadJSON string) (map[string]any, error) {
	var req struct {
		ID string `json:"id"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return nil, err
	}
	id := strings.TrimSpace(req.ID)
	if id == "" {
		return nil, errors.New("VPN 配置 ID 不能为空")
	}

	a.mu.RLock()
	vs := a.vpnStore
	vt := a.vpnTracker
	mgr := a.manager
	homeDir := a.homeDir
	a.mu.RUnlock()

	rec, ok := vs.Get(id)
	if !ok {
		return nil, fmt.Errorf("未找到 ID 为 %q 的 VPN 配置", id)
	}

	stateCleared := false
	if vpn.HasStateDir(rec.Protocol) {
		if subdir := vpn.StateSubdir(rec.Protocol, rec.ID, "vpn"); subdir != "" {
			fullPath := filepath.Join(homeDir, filepath.FromSlash(subdir))
			if err := os.RemoveAll(fullPath); err != nil {
				return nil, fmt.Errorf("清理 VPN 状态目录失败: %w", err)
			}
			stateCleared = true
		}
	}

	vt.ResetProfile(id)
	if mgr.IsRunning() && rec.Enabled {
		_ = a.reloadIfRunning(context.Background())
	}

	return map[string]any{
		"reset":        true,
		"stateCleared": stateCleared,
		"id":           id,
		"runtime":      vt.Get(id),
	}, nil
}

func (a *App) handlePreviewVPNYAML(payloadJSON string) (model.VPNYAMLPreview, error) {
	var wrapper struct {
		Input         *model.VPNProfileInput `json:"input"`
		RevealSecrets bool                   `json:"revealSecrets"`
	}
	if err := decodePayload(payloadJSON, &wrapper); err != nil {
		return model.VPNYAMLPreview{}, err
	}

	var input model.VPNProfileInput
	if wrapper.Input != nil {
		input = *wrapper.Input
	} else {
		if err := decodePayload(payloadJSON, &input); err != nil {
			return model.VPNYAMLPreview{}, err
		}
	}

	a.mu.RLock()
	vs := a.vpnStore
	vv := a.vpnVault
	a.mu.RUnlock()

	rec := input.ToRecord()
	var existingSecrets vpn.VPNSecretBundle
	if id := strings.TrimSpace(rec.ID); id != "" {
		if vv != nil {
			existingSecrets, _ = vv.Get(id)
		}
		if vs != nil && rec.CachedPush == nil {
			if existingRec, ok := vs.Get(id); ok && existingRec.Protocol == model.NormalizeVPNProtocol(rec.Protocol) {
				rec.CachedPush = existingRec.CachedPush
			}
		}
	}
	mergedSecrets := vpn.MergeSecrets(existingSecrets, input.Secrets)
	preview := vpn.RenderYAMLPreview(rec, mergedSecrets, wrapper.RevealSecrets)

	if vs != nil {
		draft := rec
		if strings.TrimSpace(draft.ID) == "" {
			draft.ID = "__preview_draft__"
		}
		if err := vpn.NormalizeProfileRecord(&draft); err == nil {
			existing := vs.List()
			sim := make([]model.VPNProfileRecord, 0, len(existing)+1)
			replaced := false
			for _, p := range existing {
				if p.ID == draft.ID {
					sim = append(sim, draft)
					replaced = true
				} else {
					sim = append(sim, p)
				}
			}
			if !replaced {
				sim = append(sim, draft)
			}
			if cMap := vpn.DetectRoutingConflicts(sim); len(cMap[draft.ID]) > 0 {
				preview.Conflicts = cMap[draft.ID]
			}
		}
	}
	return preview, nil
}

func (a *App) handleImportVPNWireGuard(payloadJSON string) (model.VPNImportResult, error) {
	var req struct {
		Content  string `json:"content"`
		FileName string `json:"fileName"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.VPNImportResult{}, err
	}
	return vpn.ImportWireGuardConf(req.Content, req.FileName)
}

func (a *App) handleImportVPNOpenVPN(payloadJSON string) (model.VPNImportResult, error) {
	var req struct {
		Content  string `json:"content"`
		FileName string `json:"fileName"`
		FilePath string `json:"filePath"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.VPNImportResult{}, err
	}
	pathHint := strings.TrimSpace(req.FilePath)
	if pathHint == "" {
		pathHint = strings.TrimSpace(req.FileName)
	}
	return vpn.ImportOpenVPNConf(req.Content, pathHint)
}

func (a *App) handleImportVPNYAML(payloadJSON string) (model.VPNImportResult, error) {
	var req struct {
		Content string `json:"content"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.VPNImportResult{}, err
	}
	return vpn.ImportMihomoYAML(req.Content)
}

func (a *App) handleSyncVPNPushedRoutes(payloadJSON string) (model.SyncVPNPushedRoutesResult, error) {
	var req struct {
		ID string `json:"id"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.SyncVPNPushedRoutesResult{}, err
	}
	id := strings.TrimSpace(req.ID)
	if id == "" {
		return model.SyncVPNPushedRoutesResult{}, errors.New("VPN 配置 ID 不能为空")
	}

	a.mu.RLock()
	vs := a.vpnStore
	vv := a.vpnVault
	vt := a.vpnTracker
	mgr := a.manager
	fetcher := a.ovpnPushFetcher
	a.mu.RUnlock()

	rec, ok := vs.Get(id)
	if !ok {
		return model.SyncVPNPushedRoutesResult{}, fmt.Errorf("未找到 ID 为 %q 的 VPN 配置", id)
	}
	if rec.Protocol != model.VPNProtocolOpenVPN {
		return model.SyncVPNPushedRoutesResult{}, errors.New("仅 OpenVPN 协议支持拉取服务端推送路由")
	}

	secrets, _ := vv.Get(id)
	var dialFn func(ctx context.Context, network, addr string) (net.Conn, error)
	if dp := strings.TrimSpace(rec.Routing.DialerProxy); dp != "" && !strings.EqualFold(dp, "DIRECT") {
		if mgr != nil && mgr.IsRunning() {
			proxy, found := mgr.GetRuntimeProxy(dp)
			if !found {
				return model.SyncVPNPushedRoutesResult{}, fmt.Errorf("前置拨号代理 %q 未在当前运行配置中找到", dp)
			}
			dialFn = proxydialer.New(proxy, true).DialContext
		}
	}

	if fetcher == nil {
		fetcher = vpn.FetchOpenVPNPush
	}
	pushed, err := fetcher(context.Background(), rec, secrets, dialFn)
	if err != nil {
		return model.SyncVPNPushedRoutesResult{}, err
	}
	pushed = vpn.NormalizePushedState(pushed)
	if pushed.UpdatedAt == "" {
		pushed.UpdatedAt = time.Now().Format(time.RFC3339)
	}

	routingChanged := vpn.PushedRoutingDiffers(
		rec.CachedPush,
		pushed,
		vpn.EffectiveAcceptPushedRoutes(rec),
		vpn.EffectiveAcceptPushedDNS(rec),
	)
	changed, updatedRec, err := vs.UpdateCachedPush(id, pushed)
	if err != nil {
		return model.SyncVPNPushedRoutesResult{}, err
	}

	if vt != nil {
		vt.RecordOpenVPNPush(id, pushed)
	}

	reloaded := false
	reloadWarn := ""
	if routingChanged && updatedRec.Enabled && mgr != nil && mgr.IsRunning() {
		reloadWarn = a.reloadIfRunning(context.Background())
		if reloadWarn == "" {
			reloaded = true
		}
	}

	msg := formatSyncPushedMessage(pushed, updatedRec, changed, reloaded, reloadWarn, mgr != nil && mgr.IsRunning())
	detail := model.VPNProfileDetail{
		Profile:    updatedRec,
		SecretMask: vv.HasSecretFlags(id),
		Runtime:    vt.Get(id),
	}
	return model.SyncVPNPushedRoutesResult{
		ProfileID: id,
		Pushed:    pushed,
		Changed:   changed,
		Reloaded:  reloaded,
		Detail:    detail,
		Message:   msg,
	}, nil
}

func formatSyncPushedMessage(
	pushed model.VPNPushedState,
	rec model.VPNProfileRecord,
	changed bool,
	reloaded bool,
	reloadWarn string,
	coreRunning bool,
) string {
	routeN := len(pushed.Routes)
	dnsN := len(pushed.DNS)
	if routeN == 0 && dnsN == 0 {
		if pushed.RedirectGateway {
			return "握手成功，服务端推送了全局网关重定向（无独立子网路由）；如需全部流量走此隧道请手动切换为「全局接管」"
		}
		if len(pushed.AssignedIPs) > 0 {
			return fmt.Sprintf("握手成功（分配 IP %s），服务端未推送额外子网路由或 DNS", pushed.AssignedIPs[0])
		}
		return "握手成功，服务端未推送额外子网路由或 DNS"
	}

	var summary string
	switch {
	case routeN > 0 && dnsN > 0:
		summary = fmt.Sprintf("已捕获服务端推送 %d 条路由与 %d 个 DNS", routeN, dnsN)
	case routeN > 0:
		summary = fmt.Sprintf("已捕获服务端推送 %d 条路由", routeN)
	default:
		summary = fmt.Sprintf("已捕获服务端推送 %d 个 DNS", dnsN)
	}

	if reloadWarn != "" {
		return summary + "，但" + reloadWarn
	}
	if reloaded {
		return summary + "，并已重载生效"
	}
	if !vpn.EffectiveAcceptPushedRoutes(rec) && !vpn.EffectiveAcceptPushedDNS(rec) {
		return summary + "（自动生效已关闭，可手动转为静态路由）"
	}
	if !changed {
		return summary + "（与缓存一致，无需重载）"
	}
	if !rec.Enabled || !coreRunning {
		return summary + "，已缓存等待启动生效"
	}
	return summary
}

func (a *App) handlePromoteVPNPushedRoutes(payloadJSON string) (model.PromoteVPNPushedRoutesResult, error) {
	var req struct {
		ID         string `json:"id"`
		IncludeDNS *bool  `json:"includeDns"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.PromoteVPNPushedRoutesResult{}, err
	}
	id := strings.TrimSpace(req.ID)
	if id == "" {
		return model.PromoteVPNPushedRoutesResult{}, errors.New("VPN 配置 ID 不能为空")
	}
	includeDNS := req.IncludeDNS == nil || *req.IncludeDNS

	a.mu.RLock()
	vs := a.vpnStore
	vv := a.vpnVault
	vt := a.vpnTracker
	mgr := a.manager
	a.mu.RUnlock()

	rec, ok := vs.Get(id)
	if !ok {
		return model.PromoteVPNPushedRoutesResult{}, fmt.Errorf("未找到 ID 为 %q 的 VPN 配置", id)
	}

	var srcPush model.VPNPushedState
	if rec.CachedPush != nil {
		srcPush = vpn.NormalizePushedState(*rec.CachedPush)
	} else if vt != nil {
		rt := vt.Get(id)
		srcPush = vpn.NormalizePushedState(model.VPNPushedState{
			AssignedIPs:     rt.AssignedIPs,
			Routes:          rt.PushedRoutes,
			DNS:             rt.PushedDNS,
			RedirectGateway: rt.PushedRedirectGateway,
		})
	}

	if len(srcPush.Routes) == 0 && (!includeDNS || len(srcPush.DNS) == 0) {
		return model.PromoteVPNPushedRoutesResult{}, errors.New("当前没有可固化的服务端推送路由或 DNS，请先连接隧道或点击拉取推送路由")
	}

	if err := vpn.NormalizeProfileRecord(&rec); err != nil {
		return model.PromoteVPNPushedRoutesResult{}, err
	}

	existingCIDRs := make(map[string]struct{}, len(rec.Routing.StaticRoutes))
	for _, sr := range rec.Routing.StaticRoutes {
		existingCIDRs[sr.CIDR] = struct{}{}
	}
	routeNote := "来自服务端推送"
	if rec.Protocol == model.VPNProtocolZeroTier {
		routeNote = "来自 ZeroTier 托管路由"
	}
	addedRoutes := 0
	for _, cidr := range srcPush.Routes {
		if _, exists := existingCIDRs[cidr]; exists {
			continue
		}
		existingCIDRs[cidr] = struct{}{}
		rec.Routing.StaticRoutes = append(rec.Routing.StaticRoutes, model.VPNStaticRoute{
			CIDR:    cidr,
			Action:  model.VPNRouteActionVPN,
			Enabled: true,
			Note:    routeNote,
		})
		addedRoutes++
	}

	addedDNS := 0
	if includeDNS && len(srcPush.DNS) > 0 {
		existingDNS := make(map[string]struct{}, len(rec.Routing.IntranetDNS))
		for _, d := range rec.Routing.IntranetDNS {
			existingDNS[strings.TrimSpace(d)] = struct{}{}
		}
		for _, d := range srcPush.DNS {
			d = strings.TrimSpace(d)
			if d == "" {
				continue
			}
			if _, exists := existingDNS[d]; exists {
				continue
			}
			existingDNS[d] = struct{}{}
			rec.Routing.IntranetDNS = append(rec.Routing.IntranetDNS, d)
			addedDNS++
		}
	}

	saved := rec
	if addedRoutes > 0 || addedDNS > 0 {
		var err error
		saved, err = vs.Upsert(rec)
		if err != nil {
			return model.PromoteVPNPushedRoutesResult{}, err
		}
		if vt != nil {
			vt.SyncProfiles(vs.List(), mgr.VPNRuntimeNames(), mgr.IsRunning())
		}
		_ = a.reloadIfRunning(context.Background())
	}

	var msg string
	switch {
	case addedRoutes == 0 && addedDNS == 0:
		msg = "所有服务端推送路由与 DNS 均已存在于静态配置中，无需重复添加"
	case addedRoutes > 0 && addedDNS > 0:
		msg = fmt.Sprintf("已固化 %d 条静态路由与 %d 个内网 DNS", addedRoutes, addedDNS)
	case addedRoutes > 0:
		msg = fmt.Sprintf("已固化 %d 条静态路由", addedRoutes)
	default:
		msg = fmt.Sprintf("已固化 %d 个内网 DNS", addedDNS)
	}

	detail := model.VPNProfileDetail{
		Profile:    saved,
		SecretMask: vv.HasSecretFlags(id),
		Runtime:    vt.Get(id),
	}
	return model.PromoteVPNPushedRoutesResult{
		ProfileID:   id,
		AddedRoutes: addedRoutes,
		AddedDNS:    addedDNS,
		Detail:      detail,
		Message:     msg,
	}, nil
}

func (a *App) handlePassiveOpenVPNPush(profileID string, push model.VPNPushedState) {
	a.mu.RLock()
	vs := a.vpnStore
	mgr := a.manager
	a.mu.RUnlock()
	if vs == nil {
		return
	}

	prev, ok := vs.Get(profileID)
	if !ok || prev.Protocol != model.VPNProtocolOpenVPN {
		return
	}

	// Compare only effective routes/DNS (ignoring dynamic assignedIps and redirectGateway)
	// so ephemeral IP rotation or redirect-gateway hints never trigger a reload loop.
	routingChanged := vpn.PushedRoutingDiffers(
		prev.CachedPush,
		push,
		vpn.EffectiveAcceptPushedRoutes(prev),
		vpn.EffectiveAcceptPushedDNS(prev),
	)
	if _, _, err := vs.UpdateCachedPush(profileID, push); err != nil {
		return
	}
	if !routingChanged || !prev.Enabled {
		return
	}
	if mgr == nil || !mgr.IsRunning() {
		return
	}
	a.scheduleDebouncedPushReload()
}

func (a *App) scheduleDebouncedPushReload() {
	a.pushReloadMu.Lock()
	defer a.pushReloadMu.Unlock()
	delay := a.pushReloadDelay
	if delay <= 0 {
		delay = 600 * time.Millisecond
	}
	if a.pushReloadTimer != nil {
		a.pushReloadTimer.Stop()
	}
	a.pushReloadTimer = time.AfterFunc(delay, func() {
		a.mu.RLock()
		mgr := a.manager
		a.mu.RUnlock()
		if mgr == nil || !mgr.IsRunning() {
			return
		}
		_ = a.reloadIfRunning(context.Background())
	})
}

func (a *App) cancelDebouncedPushReload() {
	a.pushReloadMu.Lock()
	if a.pushReloadTimer != nil {
		a.pushReloadTimer.Stop()
		a.pushReloadTimer = nil
	}
	a.pushReloadMu.Unlock()
}

func buildVPNSummary(rec model.VPNProfileRecord, vv *vpn.SecretVault, vt *vpn.StatusTracker, conflicts []string) model.VPNProfileSummary {
	var mask model.VPNSecretMask
	if vv != nil {
		mask = vv.HasSecretFlags(rec.ID)
	}
	runtimeInfo := model.VPNRuntimeInfo{State: model.VPNStateIdle}
	if !rec.Enabled {
		runtimeInfo.State = model.VPNStateDisabled
	}
	if vt != nil {
		runtimeInfo = vt.Get(rec.ID)
	}
	bundle := vpn.BuildRoutingRulesAndDNS(rec, rec.Name)
	return model.VPNProfileSummary{
		ID:               rec.ID,
		Name:             rec.Name,
		Protocol:         rec.Protocol,
		Enabled:          rec.Enabled,
		Note:             rec.Note,
		SortOrder:        rec.SortOrder,
		EndpointSummary:  vpn.EndpointSummary(rec),
		Routing:          rec.Routing,
		Probe:            rec.Probe,
		CachedPush:       rec.CachedPush,
		RoutingConflicts: conflicts,
		RuleCount:        len(bundle.Rules),
		SecretMask:       mask,
		Runtime:          runtimeInfo,
		HasStateDir:      vpn.HasStateDir(rec.Protocol),
		CreatedAt:        rec.CreatedAt,
		UpdatedAt:        rec.UpdatedAt,
	}
}

// --- RPC Handlers: Config, Diagnostics, GeoIP ---

func (a *App) handleGetConfig() (model.MobileConfig, error) {
	a.mu.RLock()
	st := a.store
	a.mu.RUnlock()
	return st.GetConfig(), nil
}

func (a *App) handleSaveConfig(payloadJSON string) (model.MobileConfig, error) {
	a.mu.RLock()
	st := a.store
	mgr := a.manager
	a.mu.RUnlock()

	prev := st.GetConfig()
	next := model.CloneMobileConfig(prev)
	if err := decodePayload(payloadJSON, &next); err != nil {
		return model.MobileConfig{}, err
	}

	saved, err := st.SaveConfig(next)
	if err != nil {
		return model.MobileConfig{}, err
	}
	mgr.ApplyConfig(saved)

	if mgr.IsRunning() {
		needsReload := prev.MixedPort != saved.MixedPort ||
			prev.AllowLan != saved.AllowLan ||
			prev.BypassLan != saved.BypassLan ||
			prev.IPv6 != saved.IPv6 ||
			prev.GroupStrategy != saved.GroupStrategy ||
			prev.GroupTemplateSourceID != saved.GroupTemplateSourceID
		if needsReload {
			if _, reloadErr := a.ReloadCore(context.Background(), 0); reloadErr != nil {
				return saved, reloadErr
			}
		} else if prev.Mode != saved.Mode {
			if _, modeErr := mgr.SetMode(saved.Mode); modeErr != nil {
				return saved, modeErr
			}
		}
	}

	return saved, nil
}

func (a *App) handleResetRealSpeeds(payloadJSON string) (map[string]any, error) {
	var req struct {
		NodeID string `json:"nodeId"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return nil, err
	}

	a.mu.RLock()
	st := a.store
	mgr := a.manager
	a.mu.RUnlock()

	if err := st.ResetRealSpeeds(req.NodeID); err != nil {
		return nil, err
	}
	if strings.TrimSpace(req.NodeID) == "" {
		mgr.ResetRealSpeedState()
	}
	return map[string]any{"cleared": true, "nodeId": strings.TrimSpace(req.NodeID)}, nil
}

func (a *App) handleGetConnections() (model.ProxyConnectionsSnapshot, error) {
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	return mgr.GetConnections(), nil
}

func (a *App) handleCloseConnection(payloadJSON string) (map[string]any, error) {
	var req struct {
		ID string `json:"id"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return nil, err
	}
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	closed := mgr.CloseConnection(req.ID)
	return map[string]any{"closed": closed, "id": strings.TrimSpace(req.ID)}, nil
}

func (a *App) handleCloseAllConnections() (map[string]any, error) {
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	count := mgr.CloseAllConnections()
	return map[string]any{"closedCount": count}, nil
}

func (a *App) handleGetLogs(payloadJSON string) ([]model.ProxyLogEntry, error) {
	var req struct {
		Limit int `json:"limit"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return nil, err
	}
	limit := req.Limit
	if limit <= 0 {
		limit = 200
	}
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	entries := mgr.GetRecentLogs(limit)
	if entries == nil {
		entries = []model.ProxyLogEntry{}
	}
	return entries, nil
}

func (a *App) handleClearLogs() (map[string]any, error) {
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	mgr.ClearLogs()
	return map[string]any{"cleared": true}, nil
}

func (a *App) handleGetGeoStatus() (model.GeoDBStatus, error) {
	a.mu.RLock()
	geo := a.geo
	a.mu.RUnlock()
	return geo.Status(), nil
}

func (a *App) handleUpdateGeoDB() (model.GeoDBStatus, error) {
	a.mu.RLock()
	geo := a.geo
	a.mu.RUnlock()

	status, err := geo.UpdateFromMirrors(context.Background())
	if err != nil {
		return status, err
	}
	_ = a.reloadIfRunning(context.Background())
	return status, nil
}

func (a *App) handleImportGeoDB(payloadJSON string) (model.GeoDBStatus, error) {
	var req struct {
		FilePath string `json:"filePath"`
	}
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.GeoDBStatus{}, err
	}
	a.mu.RLock()
	geo := a.geo
	a.mu.RUnlock()

	status, err := geo.ImportFile(req.FilePath)
	if err != nil {
		return status, err
	}
	_ = a.reloadIfRunning(context.Background())
	return status, nil
}

// --- RPC Handlers: Exit Risk, Unlock & Site Routing Diagnostics ---

func (a *App) handleDiagListTargets() ([]model.DiagnosticsTargetOption, error) {
	a.mu.RLock()
	diag := a.diag
	a.mu.RUnlock()
	if diag == nil {
		return []model.DiagnosticsTargetOption{}, nil
	}
	return diag.ListTargets(), nil
}

func (a *App) handleDiagCheckExitRisk(payloadJSON string) (model.ExitRiskReport, error) {
	var req model.DiagnosticsRequest
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.ExitRiskReport{}, err
	}
	a.mu.RLock()
	diag := a.diag
	a.mu.RUnlock()
	if diag == nil {
		return model.ExitRiskReport{}, errors.New("诊断引擎尚未初始化")
	}
	rep := diag.RunExitRisk(context.Background(), req, func(ev model.DiagnosticsProgressEvent) {
		a.Emit(EventDiagnosticsProgress, ev)
	})
	return rep, nil
}

func (a *App) handleDiagCheckStreaming(payloadJSON string) (model.StreamingReport, error) {
	var req model.DiagnosticsRequest
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.StreamingReport{}, err
	}
	a.mu.RLock()
	diag := a.diag
	a.mu.RUnlock()
	if diag == nil {
		return model.StreamingReport{}, errors.New("诊断引擎尚未初始化")
	}
	rep := diag.RunStreaming(context.Background(), req, func(ev model.DiagnosticsProgressEvent) {
		a.Emit(EventDiagnosticsProgress, ev)
	})
	return rep, nil
}

func (a *App) handleDiagCheckSites(payloadJSON string) (model.SiteConnectivityReport, error) {
	var req model.DiagnosticsRequest
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.SiteConnectivityReport{}, err
	}
	a.mu.RLock()
	diag := a.diag
	a.mu.RUnlock()
	if diag == nil {
		return model.SiteConnectivityReport{}, errors.New("诊断引擎尚未初始化")
	}
	rep := diag.RunSiteMatrix(context.Background(), req, func(ev model.DiagnosticsProgressEvent) {
		a.Emit(EventDiagnosticsProgress, ev)
	})
	return rep, nil
}

func (a *App) handleDiagCheckCustomSite(payloadJSON string) (model.SiteRouteItem, error) {
	var req model.CustomSiteTestRequest
	if err := decodePayload(payloadJSON, &req); err != nil {
		return model.SiteRouteItem{}, err
	}
	a.mu.RLock()
	diag := a.diag
	a.mu.RUnlock()
	if diag == nil {
		return model.SiteRouteItem{}, errors.New("诊断引擎尚未初始化")
	}
	return diag.RunCustomSite(context.Background(), req), nil
}

// diagInspectorAdapter bridges bridge.App subsystems into diagnostics.RuntimeInspector.
type diagInspectorAdapter struct {
	app *App
}

var _ diagnostics.RuntimeInspector = (*diagInspectorAdapter)(nil)

func (d *diagInspectorAdapter) RuntimeStatus() model.ProxyRuntimeStatus {
	d.app.mu.RLock()
	mgr := d.app.manager
	d.app.mu.RUnlock()
	if mgr == nil {
		return model.ProxyRuntimeStatus{}
	}
	return mgr.Status()
}

func (d *diagInspectorAdapter) MobileConfig() model.MobileConfig {
	d.app.mu.RLock()
	st := d.app.store
	d.app.mu.RUnlock()
	if st == nil {
		return model.DefaultMobileConfig()
	}
	return st.GetConfig()
}

func (d *diagInspectorAdapter) PrimaryGroupName() string {
	d.app.mu.RLock()
	mgr := d.app.manager
	d.app.mu.RUnlock()
	if mgr == nil {
		return proxycore.GroupNameMain
	}
	return mgr.PrimaryGroupName()
}

func (d *diagInspectorAdapter) EffectiveGroupChain(groupName string) (string, []string, bool) {
	d.app.mu.RLock()
	mgr := d.app.manager
	d.app.mu.RUnlock()
	if mgr == nil {
		return "", nil, false
	}
	return mgr.EffectiveGroupChain(groupName)
}

func (d *diagInspectorAdapter) HasAutoSwitchGroups() bool {
	d.app.mu.RLock()
	mgr := d.app.manager
	d.app.mu.RUnlock()
	if mgr == nil {
		return false
	}
	return mgr.HasAutoSwitchGroups()
}

func (d *diagInspectorAdapter) LookupRuntimeProxy(name string, nodeID string) (constant.Proxy, string, bool) {
	d.app.mu.RLock()
	mgr := d.app.manager
	d.app.mu.RUnlock()
	if mgr == nil {
		return nil, "", false
	}
	return mgr.LookupRuntimeProxy(name, nodeID)
}

func (d *diagInspectorAdapter) MatchRoute(ctx context.Context, host string, port uint16) model.RouteMatchInfo {
	d.app.mu.RLock()
	mgr := d.app.manager
	d.app.mu.RUnlock()
	if mgr == nil {
		return model.RouteMatchInfo{
			Mode:        "rule",
			RuleType:    "STOPPED",
			RuleDisplay: "内核未运行",
			TargetGroup: "DIRECT",
			Outbound:    "DIRECT",
			Chains:      []string{"DIRECT"},
			Action:      "direct",
		}
	}
	return mgr.MatchRoute(ctx, host, port)
}

func (d *diagInspectorAdapter) LookupCountryCodeOffline(ipStr string) string {
	d.app.mu.RLock()
	mgr := d.app.manager
	d.app.mu.RUnlock()
	if mgr == nil {
		return ""
	}
	return mgr.LookupCountryCodeOffline(ipStr)
}

func (d *diagInspectorAdapter) FindNodeTarget(id, name string) (diagnostics.NodeCandidate, bool) {
	d.app.mu.RLock()
	st := d.app.store
	d.app.mu.RUnlock()
	if st == nil {
		return diagnostics.NodeCandidate{}, false
	}

	nodes := st.ListNodes()
	trimID := strings.TrimSpace(id)
	trimName := strings.TrimSpace(name)
	cleanTarget := subscription.CleanNodeDisplayName(trimName)

	var matched *model.ProxyNode
	if trimID != "" {
		for i := range nodes {
			if nodes[i].ID == trimID {
				matched = &nodes[i]
				break
			}
		}
	}
	if matched == nil && trimName != "" {
		for i := range nodes {
			n := &nodes[i]
			if strings.EqualFold(strings.TrimSpace(n.Name), trimName) ||
				strings.EqualFold(strings.TrimSpace(n.OriginalName), trimName) ||
				(cleanTarget != "" && strings.EqualFold(subscription.CleanNodeDisplayName(n.Name), cleanTarget)) {
				matched = n
				break
			}
		}
	}
	if matched == nil {
		return diagnostics.NodeCandidate{}, false
	}

	rawCfg := make(map[string]any, len(matched.RawConfig)+6)
	for k, v := range matched.RawConfig {
		rawCfg[k] = v
	}
	rawCfg["name"] = matched.Name
	if _, ok := rawCfg["type"]; !ok && matched.Type != "" {
		rawCfg["type"] = matched.Type
	}
	if _, ok := rawCfg["server"]; !ok && matched.Server != "" {
		rawCfg["server"] = matched.Server
	}
	if _, ok := rawCfg["port"]; !ok && matched.Port > 0 {
		rawCfg["port"] = matched.Port
	}
	if _, ok := rawCfg["udp"]; !ok && matched.SupportUDP {
		rawCfg["udp"] = true
	}

	cc := model.NormalizeCountryCode(matched.NameCountry)
	return diagnostics.NodeCandidate{
		ID:          matched.ID,
		Name:        matched.Name,
		DisplayName: subscription.CleanNodeDisplayName(matched.Name),
		Protocol:    model.ShortProtocolTag(matched.Type),
		CountryCode: cc,
		CountryName: subscription.ResolveCountryLabelZh(cc, matched.CountryName),
		RawConfig:   rawCfg,
	}, true
}

func (d *diagInspectorAdapter) FindVPNTarget(id, name string) (diagnostics.VPNCandidate, bool) {
	d.app.mu.RLock()
	vs := d.app.vpnStore
	vv := d.app.vpnVault
	d.app.mu.RUnlock()
	if vs == nil {
		return diagnostics.VPNCandidate{}, false
	}

	profiles := vs.List()
	trimID := strings.TrimSpace(id)
	trimName := strings.TrimSpace(name)

	var matched *model.VPNProfileRecord
	if trimID != "" {
		for i := range profiles {
			if profiles[i].ID == trimID {
				matched = &profiles[i]
				break
			}
		}
	}
	if matched == nil && trimName != "" {
		for i := range profiles {
			p := &profiles[i]
			sanitized := vpn.SanitizeRuntimeProxyName(p.Protocol, p.Name, p.ID)
			if strings.EqualFold(strings.TrimSpace(p.Name), trimName) || strings.EqualFold(sanitized, trimName) {
				matched = p
				if p.Enabled {
					break
				}
			}
		}
	}
	if matched == nil {
		return diagnostics.VPNCandidate{}, false
	}

	var secrets vpn.VPNSecretBundle
	if vv != nil {
		secrets, _ = vv.Get(matched.ID)
	}
	outMap, buildErr := vpn.BuildOutboundMap(*matched, secrets, matched.Name, "")
	return diagnostics.VPNCandidate{
		ID:          matched.ID,
		Name:        matched.Name,
		DisplayName: subscription.CleanNodeDisplayName(matched.Name),
		Protocol:    model.VPNProtocolDisplayName(matched.Protocol),
		Enabled:     matched.Enabled,
		OutboundMap: outMap,
		BuildErr:    buildErr,
	}, true
}

func (d *diagInspectorAdapter) ListTargets() []model.DiagnosticsTargetOption {
	d.app.mu.RLock()
	st := d.app.store
	vs := d.app.vpnStore
	mgr := d.app.manager
	d.app.mu.RUnlock()

	running := mgr != nil && mgr.IsRunning()
	var vpnRuntimeNames map[string]string
	if running {
		vpnRuntimeNames = mgr.VPNRuntimeNames()
	}

	out := make([]model.DiagnosticsTargetOption, 0)

	if st != nil {
		for _, n := range st.ListNodes() {
			if n.Disabled {
				continue
			}
			active := false
			name := n.Name
			if running {
				if _, rtName, ok := mgr.LookupRuntimeProxy(n.Name, n.ID); ok {
					active = true
					if rtName != "" {
						name = rtName
					}
				}
			}
			cc := model.NormalizeCountryCode(n.NameCountry)
			out = append(out, model.DiagnosticsTargetOption{
				ID:              n.ID,
				Name:            name,
				DisplayName:     subscription.CleanNodeDisplayName(name),
				Kind:            "node",
				Protocol:        model.ShortProtocolTag(n.Type),
				CountryCode:     cc,
				CountryName:     subscription.ResolveCountryLabelZh(cc, n.CountryName),
				ActiveInRuntime: active,
			})
		}
	}

	if vs != nil {
		for _, rec := range vs.ListEnabled() {
			rtName := ""
			if vpnRuntimeNames != nil {
				rtName = strings.TrimSpace(vpnRuntimeNames[rec.ID])
			}
			active := rtName != ""
			name := rec.Name
			if active {
				name = rtName
			}
			out = append(out, model.DiagnosticsTargetOption{
				ID:              rec.ID,
				Name:            name,
				DisplayName:     subscription.CleanNodeDisplayName(rec.Name),
				Kind:            "vpn",
				Protocol:        model.VPNProtocolDisplayName(rec.Protocol),
				CountryCode:     "",
				CountryName:     "",
				ActiveInRuntime: active,
			})
		}
	}

	return out
}

// --- Internal Helpers ---

func (a *App) hasRunnableOutbounds() bool {
	a.mu.RLock()
	st := a.store
	vs := a.vpnStore
	a.mu.RUnlock()

	if st != nil {
		for _, n := range st.ListNodes() {
			if !n.Disabled {
				return true
			}
		}
	}
	if vs != nil && len(vs.ListEnabled()) > 0 {
		return true
	}
	return false
}

func (a *App) reloadIfRunning(ctx context.Context) string {
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	if mgr == nil || !mgr.IsRunning() {
		return ""
	}
	if !a.hasRunnableOutbounds() {
		return ""
	}
	if _, err := a.ReloadCore(ctx, 0); err != nil {
		return fmt.Sprintf("热重载内核失败: %v", err)
	}
	return ""
}

func (a *App) reloadOrStopIfEmpty(ctx context.Context) string {
	a.mu.RLock()
	mgr := a.manager
	a.mu.RUnlock()
	if mgr == nil || !mgr.IsRunning() {
		return ""
	}
	if !a.hasRunnableOutbounds() {
		_, _ = mgr.Stop()
		return "已无可用代理节点或 VPN 隧道，代理内核已自动停止"
	}
	if _, err := a.ReloadCore(ctx, 0); err != nil {
		return fmt.Sprintf("热重载内核失败: %v", err)
	}
	return ""
}

func generateSubID() string {
	b := make([]byte, 6)
	if _, err := rand.Read(b); err != nil {
		return fmt.Sprintf("sub-%d", time.Now().UnixNano())
	}
	return "sub-" + hex.EncodeToString(b)
}
