package bridge

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"io"
	"math/big"
	"net"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/metacubex/mihomo/constant"

	"mihomoturbo-phone/core/diagnostics"
	"mihomoturbo-phone/core/model"
	"mihomoturbo-phone/core/proxycore"
	"mihomoturbo-phone/core/vpn"
)

type roundTripFunc func(*http.Request) (*http.Response, error)

func (f roundTripFunc) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

type rpcResp struct {
	OK    bool            `json:"ok"`
	Data  json.RawMessage `json:"data"`
	Error string          `json:"error"`
}

func mustDispatch(t *testing.T, app *App, method string, payload any) json.RawMessage {
	t.Helper()
	var payloadJSON string
	if payload != nil {
		b, err := json.Marshal(payload)
		if err != nil {
			t.Fatalf("marshal payload for %s: %v", method, err)
		}
		payloadJSON = string(b)
	}
	raw := app.Dispatch(method, payloadJSON)
	var env rpcResp
	if err := json.Unmarshal([]byte(raw), &env); err != nil {
		t.Fatalf("unmarshal response for %s (%s): %v", method, raw, err)
	}
	if !env.OK {
		t.Fatalf("RPC %s failed: %s", method, env.Error)
	}
	return env.Data
}

func freeLocalPort(t *testing.T) int {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("freeLocalPort: %v", err)
	}
	p := ln.Addr().(*net.TCPAddr).Port
	_ = ln.Close()
	return p
}

func TestBridgeEndToEndJSONRPCRouter(t *testing.T) {
	app := NewApp()
	t.Cleanup(func() {
		_, _ = app.StopCore()
	})

	// Before init, business calls must fail cleanly
	uninitRaw := app.Dispatch("get_status", "{}")
	var uninitEnv rpcResp
	_ = json.Unmarshal([]byte(uninitRaw), &uninitEnv)
	if uninitEnv.OK {
		t.Fatalf("expected get_status before init to fail")
	}

	// Track emitted async events
	var evMu sync.Mutex
	emitted := map[string]int{}
	app.SetEventEmitter(func(eventType, payloadJSON string) {
		evMu.Lock()
		emitted[eventType]++
		evMu.Unlock()
	})
	app.SetSocketProtector(func(fd int) bool { return true })

	// 1. init with 32-byte Keystore key and bundled Country.mmdb
	masterKey := make([]byte, 32)
	_, _ = rand.Read(masterKey)
	bundledGeo := filepath.Join("..", "..", "android", "app", "src", "main", "assets", "geo", "Country.mmdb")
	dataDir := t.TempDir()

	initData := mustDispatch(t, app, "init", map[string]any{
		"dataDir":              dataDir,
		"bundledGeoPath":       bundledGeo,
		"vaultMasterKeyBase64": base64.StdEncoding.EncodeToString(masterKey),
	})
	var initRes InitResult
	if err := json.Unmarshal(initData, &initRes); err != nil {
		t.Fatalf("decode InitResult: %v", err)
	}
	if !initRes.UsingKeystoreVault || !initRes.GeoStatus.Ready {
		t.Fatalf("unexpected InitResult: %+v", initRes)
	}

	// 2. get_config & save_config (use ephemeral local port)
	cfgData := mustDispatch(t, app, "get_config", nil)
	var cfg model.MobileConfig
	_ = json.Unmarshal(cfgData, &cfg)
	cfg.MixedPort = freeLocalPort(t)
	cfg.TunEnabled = false
	cfg.PerAppMode = "disallow"
	cfg.PerAppPackages = []string{"com.android.settings"}
	savedCfgData := mustDispatch(t, app, "save_config", cfg)
	var savedCfg model.MobileConfig
	_ = json.Unmarshal(savedCfgData, &savedCfg)
	if savedCfg.MixedPort != cfg.MixedPort || savedCfg.PerAppMode != "disallow" {
		t.Fatalf("save_config mismatch: %+v", savedCfg)
	}

	// 3. Subscriptions: import_sub_text (YAML with template) & import_sub_url (httptest)
	yamlSub := `
proxies:
  - name: "🇭🇰 香港测试 01"
    type: ss
    server: hk.test.example.com
    port: 443
    cipher: aes-256-gcm
    password: pass-hk-1
    udp: true
  - name: "🇺🇸 美国测试 01"
    type: trojan
    server: us.test.example.com
    port: 443
    password: pass-us-1
    sni: us.test.example.com
proxy-groups:
  - name: "默认选择"
    type: select
    proxies:
      - "🇭🇰 香港测试 01"
      - "🇺🇸 美国测试 01"
rules:
  - DOMAIN-SUFFIX,example.org,默认选择
  - MATCH,默认选择
`
	textSubData := mustDispatch(t, app, "import_sub_text", map[string]any{
		"name":    "测试 YAML 订阅",
		"content": yamlSub,
	})
	var textSubRes SubscriptionMutationResult
	_ = json.Unmarshal(textSubData, &textSubRes)
	if textSubRes.NodeCount != 2 || len(textSubRes.Templates) != 1 || textSubRes.Subscription == nil {
		t.Fatalf("import_sub_text mismatch: %+v", textSubRes)
	}
	sub1ID := textSubRes.Subscription.ID

	app.SetHTTPClient(&http.Client{
		Transport: roundTripFunc(func(r *http.Request) (*http.Response, error) {
			return &http.Response{
				StatusCode: http.StatusOK,
				Body:       io.NopCloser(strings.NewReader("trojan://pass-jp-1@jp.test.example.com:443?sni=jp.test.example.com#日本测试01\n")),
				Header:     make(http.Header),
			}, nil
		}),
	})

	urlSubData := mustDispatch(t, app, "import_sub_url", map[string]any{
		"name": "测试 URL 订阅",
		"url":  "https://mock.sub.local/trojan",
	})
	var urlSubRes SubscriptionMutationResult
	_ = json.Unmarshal(urlSubData, &urlSubRes)
	if urlSubRes.NodeCount != 3 || urlSubRes.Subscription == nil {
		t.Fatalf("import_sub_url expected 3 total nodes, got %+v", urlSubRes)
	}
	sub2ID := urlSubRes.Subscription.ID

	listSubsData := mustDispatch(t, app, "list_subscriptions", nil)
	var listSubs SubscriptionListResult
	_ = json.Unmarshal(listSubsData, &listSubs)
	if len(listSubs.Subscriptions) != 2 || listSubs.NodeCount != 3 {
		t.Fatalf("list_subscriptions mismatch: %+v", listSubs)
	}

	mustDispatch(t, app, "refresh_sub", map[string]any{"id": sub2ID})
	mustDispatch(t, app, "refresh_all_subs", nil)
	mustDispatch(t, app, "set_group_strategy", map[string]any{
		"strategy":         "subscription",
		"templateSourceId": sub1ID,
	})
	for _, builtinStrat := range []string{
		model.GroupStrategyFineGrained,
		model.GroupStrategyOverseasOnly,
		model.GroupStrategyMinimal,
		model.GroupStrategySmart,
	} {
		stratRaw := mustDispatch(t, app, "set_group_strategy", map[string]any{"strategy": builtinStrat})
		var stratResp struct {
			Config model.MobileConfig `json:"config"`
		}
		if err := json.Unmarshal(stratRaw, &stratResp); err != nil {
			t.Fatalf("unmarshal set_group_strategy(%s): %v", builtinStrat, err)
		}
		if stratResp.Config.GroupStrategy != builtinStrat {
			t.Fatalf("set_group_strategy(%s) persisted %q", builtinStrat, stratResp.Config.GroupStrategy)
		}
		groupsRaw := mustDispatch(t, app, "list_groups", nil)
		var groups []model.ProxyGroupView
		if err := json.Unmarshal(groupsRaw, &groups); err != nil {
			t.Fatalf("unmarshal list_groups(%s): %v", builtinStrat, err)
		}
		if len(groups) == 0 || groups[0].Name != proxycore.GroupNameMain {
			t.Fatalf("list_groups(%s) missing primary group: %+v", builtinStrat, groups)
		}
	}

	// 4. VPN Center RPCs
	wgPrivBytes := make([]byte, 32)
	wgPubBytes := make([]byte, 32)
	_, _ = rand.Read(wgPrivBytes)
	_, _ = rand.Read(wgPubBytes)
	wgConf := "[Interface]\nPrivateKey = " + base64.StdEncoding.EncodeToString(wgPrivBytes) +
		"\nAddress = 10.66.0.2/32\n[Peer]\nPublicKey = " + base64.StdEncoding.EncodeToString(wgPubBytes) +
		"\nEndpoint = wg.test.example.com:51820\nAllowedIPs = 10.66.0.0/24\n"

	impWGData := mustDispatch(t, app, "import_vpn_wireguard", map[string]any{
		"content":  wgConf,
		"fileName": "office.conf",
	})
	var impWG model.VPNImportResult
	_ = json.Unmarshal(impWGData, &impWG)
	if impWG.Input.Protocol != model.VPNProtocolWireGuard {
		t.Fatalf("import_vpn_wireguard failed: %+v", impWG)
	}

	// Preview YAML before saving
	prevData := mustDispatch(t, app, "preview_vpn_yaml", map[string]any{
		"input":         impWG.Input,
		"revealSecrets": false,
	})
	var preview model.VPNYAMLPreview
	_ = json.Unmarshal(prevData, &preview)
	if !preview.Valid {
		t.Fatalf("preview_vpn_yaml invalid: %s", preview.ValidationError)
	}

	// Save VPN -> list -> detail -> toggle -> reset_vpn_state
	savedVPNData := mustDispatch(t, app, "save_vpn", impWG.Input)
	var savedVPN model.VPNProfileDetail
	_ = json.Unmarshal(savedVPNData, &savedVPN)
	if savedVPN.Profile.ID == "" || !savedVPN.SecretMask.HasWireGuardPrivateKey {
		t.Fatalf("save_vpn mismatch: %+v", savedVPN)
	}
	vpnID := savedVPN.Profile.ID

	vpnsData := mustDispatch(t, app, "list_vpns", nil)
	var vpnList []model.VPNProfileSummary
	_ = json.Unmarshal(vpnsData, &vpnList)
	if len(vpnList) != 1 {
		t.Fatalf("expected 1 VPN in list_vpns, got %d", len(vpnList))
	}

	mustDispatch(t, app, "get_vpn_detail", map[string]any{"id": vpnID})
	mustDispatch(t, app, "import_vpn_yaml", map[string]any{
		"content": "name: ZT\ntype: zerotier\nnetwork: 8056c2e21c000001\n",
	})

	// 5. Live proxy start -> list_groups -> set_mode -> select_proxy -> reload -> diagnostics -> stop
	startData := mustDispatch(t, app, "start_proxy", map[string]any{"tunFd": 0})
	var startStatus model.ProxyRuntimeStatus
	_ = json.Unmarshal(startData, &startStatus)
	if !startStatus.Running || startStatus.VPNCount != 1 {
		t.Fatalf("start_proxy status mismatch: %+v", startStatus)
	}

	groupsData := mustDispatch(t, app, "list_groups", nil)
	var groups []model.ProxyGroupView
	_ = json.Unmarshal(groupsData, &groups)
	if len(groups) == 0 {
		t.Fatalf("expected non-empty proxy groups")
	}

	mustDispatch(t, app, "get_status", nil)
	mustDispatch(t, app, "set_mode", map[string]any{"mode": "global"})
	mustDispatch(t, app, "select_proxy", map[string]any{"group": "节点选择", "proxy": "美国测试 01"})
	mustDispatch(t, app, "reload_proxy", map[string]any{"tunFd": 0})
	mustDispatch(t, app, "reset_network", nil)
	mustDispatch(t, app, "get_connections", nil)
	mustDispatch(t, app, "close_connection", map[string]any{"id": "non-existent"})
	mustDispatch(t, app, "close_all_connections", nil)
	mustDispatch(t, app, "get_logs", map[string]any{"limit": 50})
	mustDispatch(t, app, "clear_logs", nil)
	mustDispatch(t, app, "get_traffic_history", nil)
	mustDispatch(t, app, "optimize_memory", map[string]any{"reason": "rpc_test"})
	mustDispatch(t, app, "reset_real_speeds", map[string]any{})
	mustDispatch(t, app, "get_geo_status", nil)

	mustDispatch(t, app, "toggle_vpn", map[string]any{"id": vpnID, "enabled": false})
	mustDispatch(t, app, "reset_vpn_state", map[string]any{"id": vpnID})
	mustDispatch(t, app, "delete_vpn", map[string]any{"id": vpnID})

	stopData := mustDispatch(t, app, "stop_proxy", nil)
	var stopStatus model.ProxyRuntimeStatus
	_ = json.Unmarshal(stopData, &stopStatus)
	if stopStatus.Running {
		t.Fatalf("expected Running=false after stop_proxy")
	}

	// Delete subscription
	delSubData := mustDispatch(t, app, "delete_sub", map[string]any{"id": sub2ID})
	var delSubRes SubscriptionMutationResult
	_ = json.Unmarshal(delSubData, &delSubRes)
	if delSubRes.NodeCount != 2 {
		t.Fatalf("expected 2 remaining nodes after delete_sub, got %d", delSubRes.NodeCount)
	}

	// Unknown RPC method returns ok=false
	unknownRaw := app.Dispatch("does_not_exist", "{}")
	var unknownEnv rpcResp
	_ = json.Unmarshal([]byte(unknownRaw), &unknownEnv)
	if unknownEnv.OK {
		t.Fatalf("expected ok=false for unknown RPC method")
	}

	evMu.Lock()
	proxyEvents := emitted[EventProxyStatus]
	vpnEvents := emitted[EventVPNStatus]
	evMu.Unlock()
	if proxyEvents == 0 || vpnEvents == 0 {
		t.Fatalf("expected emitted events proxy:status=%d vpn:status=%d", proxyEvents, vpnEvents)
	}
}

func genTestSelfSignedPEM(t *testing.T) (string, string) {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatalf("ecdsa.GenerateKey: %v", err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: "bridge-ovpn.local"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature | x509.KeyUsageCertSign,
		IsCA:         true,
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatalf("CreateCertificate: %v", err)
	}
	keyDER, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		t.Fatalf("MarshalECPrivateKey: %v", err)
	}
	return string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})),
		string(pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: keyDER}))
}

func TestBridgeVPNStaticRoutesPushSyncPromoteConflictsAndDebounce(t *testing.T) {
	app := NewApp()
	app.pushReloadDelay = 60 * time.Millisecond
	t.Cleanup(func() {
		_, _ = app.StopCore()
	})

	masterKey := make([]byte, 32)
	_, _ = rand.Read(masterKey)
	dataDir := t.TempDir()
	mustDispatch(t, app, "init", map[string]any{
		"dataDir":              dataDir,
		"vaultMasterKeyBase64": base64.StdEncoding.EncodeToString(masterKey),
	})

	// Configure ephemeral mixed port so start_proxy works without port collisions.
	cfgRaw := mustDispatch(t, app, "get_config", nil)
	var cfg model.MobileConfig
	_ = json.Unmarshal(cfgRaw, &cfg)
	cfg.MixedPort = freeLocalPort(t)
	cfg.TunEnabled = false
	mustDispatch(t, app, "save_config", cfg)

	caPEM, keyPEM := genTestSelfSignedPEM(t)
	ovpnInput := model.VPNProfileInput{
		Name:     "CorpOVPN",
		Protocol: model.VPNProtocolOpenVPN,
		Enabled:  true,
		Routing: model.VPNRoutingConfig{
			RouteMode: model.VPNRouteModeSplit,
			StaticRoutes: []model.VPNStaticRoute{
				{CIDR: "10.20.0.0/16", Action: "vpn", Enabled: true, Note: "研发网"},
				{CIDR: "10.20.1.0/24", Action: "direct", Enabled: true, Note: "本地排除"},
			},
			IntranetDomains:   []string{"corp.internal"},
			IncludeInVPNGroup: true,
			IPVersion:         "ipv4-prefer",
		},
		Probe: model.DefaultVPNProbeConfig(),
		OpenVPN: &model.OpenVPNConfig{
			Server:   "ovpn.corp.example.com",
			Port:     1194,
			Proto:    "udp",
			Dev:      "tun",
			Username: "alice",
			CA:       caPEM,
			Cert:     caPEM,
			UDP:      true,
		},
		Secrets: model.VPNSecretsInput{
			OpenVPNKey:      keyPEM,
			OpenVPNPassword: "secret",
		},
	}

	savedOVPNRaw := mustDispatch(t, app, "save_vpn", ovpnInput)
	var savedOVPN model.VPNProfileDetail
	_ = json.Unmarshal(savedOVPNRaw, &savedOVPN)
	ovpnID := savedOVPN.Profile.ID
	if ovpnID == "" {
		t.Fatalf("expected non-empty ovpnID")
	}

	// Add second WireGuard VPN overlapping 10.20.0.0/16 and shadowed by 10.20.1.0/24 direct exclude.
	wgPriv := make([]byte, 32)
	wgPub := make([]byte, 32)
	_, _ = rand.Read(wgPriv)
	_, _ = rand.Read(wgPub)
	wgInput := model.VPNProfileInput{
		Name:     "BackupWG",
		Protocol: model.VPNProtocolWireGuard,
		Enabled:  true,
		Routing: model.VPNRoutingConfig{
			RouteMode: model.VPNRouteModeSplit,
			StaticRoutes: []model.VPNStaticRoute{
				{CIDR: "10.20.0.0/16", Action: "vpn", Enabled: true},
				{CIDR: "10.20.1.50/32", Action: "vpn", Enabled: true},
			},
			IncludeInVPNGroup: true,
		},
		Probe: model.DefaultVPNProbeConfig(),
		WireGuard: &model.WireGuardVPNConfig{
			Server:    "wg.backup.example.com",
			Port:      51820,
			IP:        "10.77.0.2/32",
			PublicKey: base64.StdEncoding.EncodeToString(wgPub),
			UDP:       true,
		},
		Secrets: model.VPNSecretsInput{
			WireGuardPrivateKey: base64.StdEncoding.EncodeToString(wgPriv),
		},
	}

	// preview_vpn_yaml must surface fakeIpFilter and cross-tunnel conflicts.
	prevRaw := mustDispatch(t, app, "preview_vpn_yaml", map[string]any{
		"input":         wgInput,
		"revealSecrets": false,
	})
	var preview model.VPNYAMLPreview
	_ = json.Unmarshal(prevRaw, &preview)
	if !preview.Valid || len(preview.Conflicts) < 2 {
		t.Fatalf("expected valid preview with >=2 routing conflicts, got: valid=%v conflicts=%v err=%s", preview.Valid, preview.Conflicts, preview.ValidationError)
	}

	mustDispatch(t, app, "save_vpn", wgInput)
	listRaw := mustDispatch(t, app, "list_vpns", nil)
	var summaries []model.VPNProfileSummary
	_ = json.Unmarshal(listRaw, &summaries)
	if len(summaries) != 2 || len(summaries[1].RoutingConflicts) < 2 {
		t.Fatalf("expected routingConflicts in list_vpns, got: %+v", summaries)
	}

	// Preview existing OpenVPN shows fakeIpFilter.
	ovpnPrevRaw := mustDispatch(t, app, "preview_vpn_yaml", map[string]any{
		"input":         ovpnInput,
		"revealSecrets": false,
	})
	var ovpnPrev model.VPNYAMLPreview
	_ = json.Unmarshal(ovpnPrevRaw, &ovpnPrev)
	if !slices.Contains(ovpnPrev.FakeIPFilter, "+.corp.internal") {
		t.Fatalf("expected +.corp.internal in preview fakeIpFilter, got: %v", ovpnPrev.FakeIPFilter)
	}

	// Start proxy core in VPN-only standalone mode.
	mustDispatch(t, app, "start_proxy", map[string]any{"tunFd": 0})

	// 1. Test sync_vpn_pushed_routes RPC via mocked OpenVPN handshake fetcher.
	app.mu.Lock()
	app.ovpnPushFetcher = func(ctx context.Context, profile model.VPNProfileRecord, secrets vpn.VPNSecretBundle, dialFn func(context.Context, string, string) (net.Conn, error)) (model.VPNPushedState, error) {
		return model.VPNPushedState{
			AssignedIPs:     []string{"10.8.0.6/24"},
			Routes:          []string{"172.20.0.0/16", "192.168.88.0/24"},
			DNS:             []string{"10.8.0.1"},
			RedirectGateway: true,
		}, nil
	}
	app.mu.Unlock()

	syncRaw := mustDispatch(t, app, "sync_vpn_pushed_routes", map[string]any{"id": ovpnID})
	var syncMap map[string]any
	_ = json.Unmarshal(syncRaw, &syncMap)
	for _, key := range []string{"profileId", "pushed", "changed", "reloaded", "detail", "message"} {
		if _, ok := syncMap[key]; !ok {
			t.Fatalf("sync_vpn_pushed_routes missing JSON key %q: %s", key, string(syncRaw))
		}
	}
	var syncRes model.SyncVPNPushedRoutesResult
	_ = json.Unmarshal(syncRaw, &syncRes)
	if !syncRes.Changed || !syncRes.Reloaded || !syncRes.Pushed.RedirectGateway {
		t.Fatalf("expected changed=true reloaded=true redirectGateway=true, got: %+v", syncRes)
	}
	if syncRes.Detail.Profile.Routing.EffectiveRouteMode() != model.VPNRouteModeSplit {
		t.Fatalf("redirect-gateway must NEVER auto-change routeMode away from split; got %q", syncRes.Detail.Profile.Routing.RouteMode)
	}

	// Second identical sync must be idempotent (changed=false, reloaded=false).
	syncRaw2 := mustDispatch(t, app, "sync_vpn_pushed_routes", map[string]any{"id": ovpnID})
	var syncRes2 model.SyncVPNPushedRoutesResult
	_ = json.Unmarshal(syncRaw2, &syncRes2)
	if syncRes2.Changed || syncRes2.Reloaded {
		t.Fatalf("expected second identical sync changed=false reloaded=false, got: %+v", syncRes2)
	}

	// 2. Test promote_vpn_pushed_routes RPC (exact JSON contract + idempotency).
	promRaw := mustDispatch(t, app, "promote_vpn_pushed_routes", map[string]any{"id": ovpnID, "includeDns": true})
	var promMap map[string]any
	_ = json.Unmarshal(promRaw, &promMap)
	for _, key := range []string{"profileId", "addedRoutes", "addedDns", "detail", "message"} {
		if _, ok := promMap[key]; !ok {
			t.Fatalf("promote_vpn_pushed_routes missing JSON key %q: %s", key, string(promRaw))
		}
	}
	var promRes model.PromoteVPNPushedRoutesResult
	_ = json.Unmarshal(promRaw, &promRes)
	if promRes.AddedRoutes != 2 || promRes.AddedDNS != 1 {
		t.Fatalf("expected addedRoutes=2 addedDns=1, got: %+v", promRes)
	}
	foundPromotedNote := false
	for _, r := range promRes.Detail.Profile.Routing.StaticRoutes {
		if r.CIDR == "172.20.0.0/16" && r.Note == "来自服务端推送" && r.Action == "vpn" && r.Enabled {
			foundPromotedNote = true
		}
	}
	if !foundPromotedNote {
		t.Fatalf("expected promoted route with note 来自服务端推送: %+v", promRes.Detail.Profile.Routing.StaticRoutes)
	}

	// Second promote must be idempotent.
	promRaw2 := mustDispatch(t, app, "promote_vpn_pushed_routes", map[string]any{"id": ovpnID, "includeDns": true})
	var promRes2 model.PromoteVPNPushedRoutesResult
	_ = json.Unmarshal(promRaw2, &promRes2)
	if promRes2.AddedRoutes != 0 || promRes2.AddedDNS != 0 {
		t.Fatalf("expected idempotent second promote (0, 0), got: %+v", promRes2)
	}

	// 3. Test passive OpenVPN handshake log capture + debounced single reload + no loop on IP-only change.
	var statusMu sync.Mutex
	proxyStatusCount := 0
	app.SetEventEmitter(func(eventType, payloadJSON string) {
		if eventType == EventProxyStatus {
			statusMu.Lock()
			proxyStatusCount++
			statusMu.Unlock()
		}
	})

	// Deliver new pushed route via passive Debug log twice within debounce window -> should coalesce into 1 reload.
	app.StatusTracker().ConsumeLog("debug", "[OpenVPN](CorpOVPN) handshake complete: prefixes=[10.8.0.11/24] routes=[172.20.0.0/16 172.25.0.0/16] peer-id=1 dns=[10.8.0.1] redirect=false block-ipv6=false")
	app.StatusTracker().ConsumeLog("debug", "[OpenVPN](CorpOVPN) handshake complete: prefixes=[10.8.0.12/24] routes=[172.20.0.0/16 172.25.0.0/16 172.26.0.0/16] peer-id=2 dns=[10.8.0.1] redirect=false block-ipv6=false")

	time.Sleep(200 * time.Millisecond)

	detailRaw := mustDispatch(t, app, "get_vpn_detail", map[string]any{"id": ovpnID})
	var detail model.VPNProfileDetail
	_ = json.Unmarshal(detailRaw, &detail)
	if detail.Profile.CachedPush == nil || !slices.Contains(detail.Profile.CachedPush.Routes, "172.26.0.0/16") {
		t.Fatalf("expected passive push persisted into CachedPush: %+v", detail.Profile.CachedPush)
	}

	statusMu.Lock()
	reloadsAfterRouteChange := proxyStatusCount
	proxyStatusCount = 0
	statusMu.Unlock()
	if reloadsAfterRouteChange == 0 {
		t.Fatalf("expected debounced core reload after new passive pushed routes")
	}

	// Deliver another handshake where ONLY AssignedIPs changed (same routes & DNS) -> must NOT trigger reload!
	app.StatusTracker().ConsumeLog("debug", "[OpenVPN](CorpOVPN) handshake complete: prefixes=[10.8.0.99/24] routes=[172.20.0.0/16 172.25.0.0/16 172.26.0.0/16] peer-id=3 dns=[10.8.0.1] redirect=true block-ipv6=false")
	time.Sleep(150 * time.Millisecond)

	statusMu.Lock()
	reloadsAfterIPOnlyChange := proxyStatusCount
	statusMu.Unlock()
	if reloadsAfterIPOnlyChange != 0 {
		t.Fatalf("ephemeral AssignedIPs/redirect change must NOT trigger reload loop; saw %d status events", reloadsAfterIPOnlyChange)
	}
}

func TestBridgeSaveConfigAppearancePersistsWithoutCoreRestart(t *testing.T) {
	app := NewApp()
	t.Cleanup(func() {
		_, _ = app.StopCore()
	})

	masterKey := make([]byte, 32)
	_, _ = rand.Read(masterKey)
	dataDir := t.TempDir()
	initRaw := mustDispatch(t, app, "init", map[string]any{
		"dataDir":              dataDir,
		"vaultMasterKeyBase64": base64.StdEncoding.EncodeToString(masterKey),
	})
	var initRes InitResult
	if err := json.Unmarshal(initRaw, &initRes); err != nil {
		t.Fatalf("decode InitResult: %v", err)
	}
	if initRes.Config.Appearance != model.DefaultMobileAppearance() {
		t.Fatalf("expected default appearance on init, got %+v", initRes.Config.Appearance)
	}

	cfgRaw := mustDispatch(t, app, "get_config", nil)
	var cfg model.MobileConfig
	_ = json.Unmarshal(cfgRaw, &cfg)
	cfg.MixedPort = freeLocalPort(t)
	cfg.TunEnabled = false
	mustDispatch(t, app, "save_config", cfg)

	yamlSub := `
proxies:
  - name: "香港外观测试 01"
    type: ss
    server: hk.appearance.example.com
    port: 443
    cipher: aes-256-gcm
    password: pass-appearance-1
    udp: true
`
	mustDispatch(t, app, "import_sub_text", map[string]any{
		"name":    "外观测试订阅",
		"content": yamlSub,
	})

	startRaw := mustDispatch(t, app, "start_proxy", map[string]any{"tunFd": 0})
	var startStatus model.ProxyRuntimeStatus
	_ = json.Unmarshal(startRaw, &startStatus)
	if !startStatus.Running || startStatus.LastError != "" {
		t.Fatalf("start_proxy failed: %+v", startStatus)
	}

	// Track proxy:status events after startup; appearance-only saves must NOT trigger core reload/restart
	var evMu sync.Mutex
	proxyStatusEvents := 0
	app.SetEventEmitter(func(eventType, payloadJSON string) {
		if eventType == EventProxyStatus {
			evMu.Lock()
			proxyStatusEvents++
			evMu.Unlock()
		}
	})

	// First appearance update via save_config
	firstAppearance := model.MobileAppearanceConfig{
		ActiveSkinID:      "emerald-depth",
		SurfaceMaterial:   "glass",
		GlassPreset:       "frosted",
		ScrimOpacity:      50,
		GlassTransparency: 32,
		CardRadiusDp:      16,
	}
	cfg.Appearance = firstAppearance
	savedRaw1 := mustDispatch(t, app, "save_config", cfg)
	var saved1 model.MobileConfig
	_ = json.Unmarshal(savedRaw1, &saved1)
	if saved1.Appearance != firstAppearance {
		t.Fatalf("first save_config appearance mismatch: want %+v, got %+v", firstAppearance, saved1.Appearance)
	}

	// Second appearance update with explicit 0 sliders and upper-bound radius
	secondAppearance := model.MobileAppearanceConfig{
		ActiveSkinID:      "amber-mist",
		SurfaceMaterial:   "mica",
		GlassPreset:       "custom",
		ScrimOpacity:      0,
		GlassTransparency: 0,
		CardRadiusDp:      20,
	}
	cfg.Appearance = secondAppearance
	savedRaw2 := mustDispatch(t, app, "save_config", cfg)
	var saved2 model.MobileConfig
	_ = json.Unmarshal(savedRaw2, &saved2)
	if saved2.Appearance != secondAppearance {
		t.Fatalf("second save_config appearance mismatch: want %+v, got %+v", secondAppearance, saved2.Appearance)
	}

	statusRaw := mustDispatch(t, app, "get_status", nil)
	var statusAfter model.ProxyRuntimeStatus
	_ = json.Unmarshal(statusRaw, &statusAfter)
	if !statusAfter.Running || statusAfter.LastError != "" {
		t.Fatalf("proxy core status unhealthy after appearance save: %+v", statusAfter)
	}
	if statusAfter.StartedAt != startStatus.StartedAt {
		t.Fatalf("expected no core restart on appearance save: before=%q after=%q", startStatus.StartedAt, statusAfter.StartedAt)
	}

	evMu.Lock()
	emittedStatus := proxyStatusEvents
	evMu.Unlock()
	if emittedStatus != 0 {
		t.Fatalf("appearance-only save_config must not reload proxy core; got %d proxy:status events", emittedStatus)
	}

	mustDispatch(t, app, "stop_proxy", nil)

	// Re-initialize a fresh App against the same dataDir to verify full persistence on disk
	app2 := NewApp()
	t.Cleanup(func() {
		_, _ = app2.StopCore()
	})
	initRaw2 := mustDispatch(t, app2, "init", map[string]any{
		"dataDir":              dataDir,
		"vaultMasterKeyBase64": base64.StdEncoding.EncodeToString(masterKey),
	})
	var initRes2 InitResult
	if err := json.Unmarshal(initRaw2, &initRes2); err != nil {
		t.Fatalf("decode second InitResult: %v", err)
	}
	if initRes2.Config.Appearance != secondAppearance {
		t.Fatalf("reopened InitResult appearance mismatch: want %+v, got %+v", secondAppearance, initRes2.Config.Appearance)
	}

	cfgRaw2 := mustDispatch(t, app2, "get_config", nil)
	var cfg2 model.MobileConfig
	_ = json.Unmarshal(cfgRaw2, &cfg2)
	if cfg2.Appearance != secondAppearance {
		t.Fatalf("reopened get_config appearance mismatch: want %+v, got %+v", secondAppearance, cfg2.Appearance)
	}
}

func TestReconcileWakeAuthProbeResult(t *testing.T) {
	timeoutWake := model.VPNProbeResult{
		ProfileID: "zt-1",
		OK:        false,
		Mode:      "wake",
		Error:     "ZeroTier 握手等待超时",
	}

	ztAuth := reconcileWakeAuthProbeResult(timeoutWake, model.VPNRuntimeInfo{
		State:          model.VPNStateAuthRequired,
		ZeroTierNodeID: "9c591578b9",
	})
	if !ztAuth.OK || ztAuth.Error != "" || !strings.Contains(ztAuth.Message, "9c591578b9") {
		t.Fatalf("expected friendly ZeroTier auth guidance, got: %+v", ztAuth)
	}

	tsAuth := reconcileWakeAuthProbeResult(timeoutWake, model.VPNRuntimeInfo{
		State:   model.VPNStateAuthRequired,
		AuthURL: "https://login.tailscale.com/a/abc123",
	})
	if !tsAuth.OK || tsAuth.Error != "" || !strings.Contains(tsAuth.Message, "授权链接") {
		t.Fatalf("expected friendly Tailscale auth guidance, got: %+v", tsAuth)
	}

	// Non-wake TCP probe failure during auth_required must stay as a real failure.
	tcpFail := model.VPNProbeResult{
		ProfileID: "zt-1",
		OK:        false,
		Mode:      "tcp",
		Target:    "10.147.20.1:22",
		Error:     "ZeroTier 网络拒绝访问",
	}
	kept := reconcileWakeAuthProbeResult(tcpFail, model.VPNRuntimeInfo{
		State:          model.VPNStateAuthRequired,
		ZeroTierNodeID: "9c591578b9",
	})
	if kept.OK || kept.Error != tcpFail.Error {
		t.Fatalf("expected explicit TCP failure to remain unchanged, got: %+v", kept)
	}
}

func TestBridgeDiagnosticsRPCsAndProgressEvents(t *testing.T) {
	app := NewApp()
	t.Cleanup(func() {
		_, _ = app.StopCore()
	})

	var evMu sync.Mutex
	var progressEvents []model.DiagnosticsProgressEvent
	app.SetEventEmitter(func(eventType, payloadJSON string) {
		if eventType == EventDiagnosticsProgress {
			var ev model.DiagnosticsProgressEvent
			if err := json.Unmarshal([]byte(payloadJSON), &ev); err == nil {
				evMu.Lock()
				progressEvents = append(progressEvents, ev)
				evMu.Unlock()
			}
		}
	})

	masterKey := make([]byte, 32)
	_, _ = rand.Read(masterKey)
	bundledGeo := filepath.Join("..", "..", "android", "app", "src", "main", "assets", "geo", "Country.mmdb")
	dataDir := t.TempDir()

	mustDispatch(t, app, "init", map[string]any{
		"dataDir":              dataDir,
		"bundledGeoPath":       bundledGeo,
		"vaultMasterKeyBase64": base64.StdEncoding.EncodeToString(masterKey),
	})

	// Ephemeral mixed port.
	cfgRaw := mustDispatch(t, app, "get_config", nil)
	var cfg model.MobileConfig
	_ = json.Unmarshal(cfgRaw, &cfg)
	cfg.MixedPort = freeLocalPort(t)
	cfg.TunEnabled = false
	cfg.Mode = "rule"
	mustDispatch(t, app, "save_config", cfg)

	// Import two nodes (HK + US) and one WireGuard VPN.
	yamlSub := `
proxies:
  - name: "香港诊断节点 01"
    type: ss
    server: hk.diag.example.com
    port: 443
    cipher: aes-256-gcm
    password: pass-hk-diag
    udp: true
  - name: "美国诊断节点 01"
    type: trojan
    server: us.diag.example.com
    port: 443
    password: pass-us-diag
    sni: us.diag.example.com
`
	mustDispatch(t, app, "import_sub_text", map[string]any{
		"name":    "诊断测试订阅",
		"content": yamlSub,
	})

	wgPriv := make([]byte, 32)
	wgPub := make([]byte, 32)
	_, _ = rand.Read(wgPriv)
	_, _ = rand.Read(wgPub)
	mustDispatch(t, app, "save_vpn", model.VPNProfileInput{
		Name:     "DiagWG",
		Protocol: model.VPNProtocolWireGuard,
		Enabled:  true,
		Routing: model.VPNRoutingConfig{
			RouteMode:         model.VPNRouteModeSplit,
			IncludeInVPNGroup: true,
		},
		Probe: model.DefaultVPNProbeConfig(),
		WireGuard: &model.WireGuardVPNConfig{
			Server:    "wg.diag.example.com",
			Port:      51820,
			IP:        "10.66.0.2/32",
			PublicKey: base64.StdEncoding.EncodeToString(wgPub),
			UDP:       true,
		},
		Secrets: model.VPNSecretsInput{
			WireGuardPrivateKey: base64.StdEncoding.EncodeToString(wgPriv),
		},
	})

	// Start proxy core and assign different nodes to 节点选择 vs AI 专用.
	mustDispatch(t, app, "start_proxy", map[string]any{"tunFd": 0})
	mustDispatch(t, app, "select_proxy", map[string]any{"group": "节点选择", "proxy": "香港诊断节点 01"})
	mustDispatch(t, app, "select_proxy", map[string]any{"group": "AI 专用", "proxy": "美国诊断节点 01"})
	mustDispatch(t, app, "select_proxy", map[string]any{"group": "流媒体解锁", "proxy": "香港诊断节点 01"})

	// 1. diag_list_targets
	targetsRaw := mustDispatch(t, app, "diag_list_targets", map[string]any{})
	var targets []model.DiagnosticsTargetOption
	if err := json.Unmarshal(targetsRaw, &targets); err != nil {
		t.Fatalf("decode diag_list_targets: %v", err)
	}
	if len(targets) != 3 {
		t.Fatalf("expected 3 targets (2 nodes + 1 VPN), got %d: %+v", len(targets), targets)
	}
	activeCount := 0
	hasVPN := false
	for _, opt := range targets {
		if opt.ActiveInRuntime {
			activeCount++
		}
		if opt.Kind == "vpn" && opt.Protocol == "WireGuard" {
			hasVPN = true
		}
	}
	if activeCount != 3 || !hasVPN {
		t.Fatalf("expected all 3 active in runtime including WireGuard VPN, got %+v", targets)
	}

	// Build pure in-memory HTTP handlers for offline diagnostics execution (zero TCP sockets).
	makeInMemTransport := func(h http.Handler) http.RoundTripper {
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

	trHK := makeInMemTransport(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == "/cf-trace":
			_, _ = w.Write([]byte("ip=43.249.1.10\nloc=HK\n"))
		case strings.HasPrefix(r.URL.Path, "/iprisk/"):
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ip":            "43.249.1.10",
				"is_datacenter": true,
				"countryCode":   "HK",
				"trust_score":   60,
			})
		default:
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"countryCode":"HK"}`))
		}
	}))

	trUS := makeInMemTransport(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == "/cf-trace":
			_, _ = w.Write([]byte("ip=73.88.12.34\nloc=US\n"))
		case strings.HasPrefix(r.URL.Path, "/iprisk/"):
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ip":            "73.88.12.34",
				"isResidential": true,
				"countryCode":   "US",
				"trust_score":   95,
				"rpki_status":   "valid",
			})
		case r.URL.Path == "/bili":
			_, _ = w.Write([]byte(`{"code":0,"message":"0"}`))
		default:
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"countryCode":"US"}`))
		}
	}))

	siteOverrides := make(map[string]string, 20)
	for _, s := range diagnostics.PresetSites() {
		siteOverrides[s.ID] = "http://mock.diag/site"
	}

	app.SetDiagnosticsEndpoints(diagnostics.ProbeEndpoints{
		ExitCFTraceURL:       "http://mock.diag/cf-trace",
		ExitIPRiskURL:        "http://mock.diag/iprisk/",
		ChatGPTTraceURL:      "http://mock.diag/cf-trace",
		ChatGPTURL:           "http://mock.diag/chatgpt",
		ClaudeTraceURL:       "http://mock.diag/cf-trace",
		ClaudeLoginURL:       "http://mock.diag/claude",
		GeminiURL:            "http://mock.diag/gemini",
		PerplexityTraceURL:   "http://mock.diag/cf-trace",
		PerplexityURL:        "http://mock.diag/pplx",
		CopilotURL:           "http://mock.diag/copilot",
		NetflixNonOrigURL:    "http://mock.diag/nf",
		NetflixOrigURL:       "http://mock.diag/nf-orig",
		DisneyURL:            "http://mock.diag/disney",
		YouTubeURL:           "http://mock.diag/yt",
		TikTokURL:            "http://mock.diag/tt",
		SpotifyURL:           "http://mock.diag/sp",
		BilibiliHKMOTWURL:    "http://mock.diag/bili",
		SiteURLOverrides:     siteOverrides,
		ActiveProxyTransport: trUS,
		DirectTransport:      trUS,
		ProxyClientFactory: func(proxyName string, _ constant.Proxy, _ time.Duration) (*http.Client, func()) {
			if strings.Contains(proxyName, "美国") {
				return &http.Client{Transport: trUS}, func() {}
			}
			return &http.Client{Transport: trHK}, func() {}
		},
	})

	// 2. diag_check_exit_risk (active mode -> 2 deduplicated slots: main/streaming=HK, ai=US)
	exitRaw := mustDispatch(t, app, "diag_check_exit_risk", map[string]any{
		"runId":      "bridge-exit-1",
		"targetKind": "active",
		"timeoutSec": 5,
	})
	var exitRep model.ExitRiskReport
	if err := json.Unmarshal(exitRaw, &exitRep); err != nil {
		t.Fatalf("decode ExitRiskReport: %v", err)
	}
	if exitRep.Error != "" || len(exitRep.ExitSlots) != 2 {
		t.Fatalf("expected 2 exit slots without error, got err=%q slots=%+v", exitRep.Error, exitRep.ExitSlots)
	}
	if exitRep.AISlotKey != "ai" || exitRep.ExitIP.IP != "73.88.12.34" || !exitRep.ManualSelectSafe {
		t.Fatalf("expected AI slot US IP 73.88.12.34 & ManualSelectSafe=true, got %+v", exitRep)
	}
	if exitRep.AI.ChatGPT.Outbound != "美国诊断节点 01" || !strings.Contains(exitRep.AI.ChatGPT.RouteRule, "chatgpt.com") {
		t.Fatalf("expected live Mihomo route match for ChatGPT, got %+v", exitRep.AI.ChatGPT)
	}

	// 3. diag_check_streaming (active mode -> live Mihomo route match for Netflix)
	streamRaw := mustDispatch(t, app, "diag_check_streaming", map[string]any{
		"runId":      "bridge-stream-1",
		"targetKind": "active",
		"timeoutSec": 5,
	})
	var streamRep model.StreamingReport
	if err := json.Unmarshal(streamRaw, &streamRep); err != nil {
		t.Fatalf("decode StreamingReport: %v", err)
	}
	if streamRep.UnlockedCount != 6 || streamRep.Streaming.Netflix.Outbound != "香港诊断节点 01" {
		t.Fatalf("unexpected StreamingReport: %+v", streamRep)
	}

	// 4. diag_check_sites (active mode -> 20 sites with live Mihomo rules + 20 progress events)
	sitesRaw := mustDispatch(t, app, "diag_check_sites", map[string]any{
		"runId":      "bridge-sites-1",
		"targetKind": "active",
		"timeoutSec": 5,
	})
	var sitesRep model.SiteConnectivityReport
	if err := json.Unmarshal(sitesRaw, &sitesRep); err != nil {
		t.Fatalf("decode SiteConnectivityReport: %v", err)
	}
	if sitesRep.TotalCount != 20 || sitesRep.ReachableCount != 20 || !sitesRep.ProxyRunning || sitesRep.ProxyMode != "rule" {
		t.Fatalf("unexpected SiteConnectivityReport summary: %+v", sitesRep)
	}
	for _, it := range sitesRep.Items {
		switch it.ID {
		case "baidu":
			if it.Route.Action != "direct" || it.RouteHealth != "normal" {
				t.Fatalf("expected baidu DIRECT normal, got %+v", it)
			}
		case "chatgpt":
			if it.Route.TargetGroup != "AI 专用" || it.Route.Outbound != "美国诊断节点 01" {
				t.Fatalf("expected chatgpt routed to AI 专用 -> 美国诊断节点 01, got %+v", it)
			}
		case "netflix":
			if it.Route.TargetGroup != "流媒体解锁" || it.Route.Outbound != "香港诊断节点 01" {
				t.Fatalf("expected netflix routed to 流媒体解锁 -> 香港诊断节点 01, got %+v", it)
			}
		}
	}

	// 5. diag_check_custom_site (direct mode)
	customRaw := mustDispatch(t, app, "diag_check_custom_site", map[string]any{
		"input":      "https://custom.example.org/custom-test",
		"targetKind": "direct",
		"timeoutSec": 5,
	})
	var customItem model.SiteRouteItem
	if err := json.Unmarshal(customRaw, &customItem); err != nil {
		t.Fatalf("decode SiteRouteItem: %v", err)
	}
	if !customItem.Reachable || customItem.StatusCode != 200 || customItem.Category != "custom" {
		t.Fatalf("unexpected custom site result: %+v", customItem)
	}

	// Verify diagnostics:progress events were emitted across stages including all 20 sites.
	evMu.Lock()
	siteEvCount := 0
	exitEvCount := 0
	aiEvCount := 0
	streamEvCount := 0
	for _, ev := range progressEvents {
		switch ev.Stage {
		case "site":
			siteEvCount++
		case "exit_ip":
			exitEvCount++
		case "ai":
			aiEvCount++
		case "streaming":
			streamEvCount++
		}
	}
	evMu.Unlock()
	if siteEvCount != 20 || exitEvCount != 2 || aiEvCount != 1 || streamEvCount != 1 {
		t.Fatalf("unexpected diagnostics:progress counts: site=%d exit_ip=%d ai=%d streaming=%d", siteEvCount, exitEvCount, aiEvCount, streamEvCount)
	}

	// Verify offline MMDB lookup safely returns "" when Country.mmdb is absent (never triggers log.Fatalln).
	emptyApp := NewApp()
	emptyDir := t.TempDir()
	mustDispatch(t, emptyApp, "init", map[string]any{
		"dataDir": emptyDir,
	})
	if cc := emptyApp.manager.LookupCountryCodeOffline("8.8.8.8"); cc != "" {
		t.Fatalf("expected empty country code when Country.mmdb absent, got %q", cc)
	}
}
