package bridge

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"path/filepath"
	"strings"
	"sync"
	"testing"

	"mihomoturbo-phone/core/model"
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
	mustDispatch(t, app, "set_group_strategy", map[string]any{"strategy": "smart"})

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
