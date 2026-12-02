package proxycore

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/base64"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
	"unicode"

	"github.com/metacubex/mihomo/hub/executor"
	"gopkg.in/yaml.v3"

	"mihomoturbo-phone/core/model"
	"mihomoturbo-phone/core/vpn"
)

type roundTripFunc func(*http.Request) (*http.Response, error)

func (f roundTripFunc) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func sampleNodes() []model.ProxyNode {
	return []model.ProxyNode{
		{
			ID:           "node-hk-1",
			Name:         "香港 IPLC 01",
			OriginalName: "🇭🇰 香港 IPLC 01",
			Type:         "ss",
			Server:       "hk1.example.com",
			Port:         443,
			SourceID:     "sub-1",
			NameCountry:  "HK",
			CountryName:  "香港",
			RawConfig: map[string]any{
				"name":     "香港 IPLC 01",
				"type":     "ss",
				"server":   "hk1.example.com",
				"port":     443,
				"cipher":   "aes-256-gcm",
				"password": "test-password-hk",
				"udp":      true,
			},
		},
		{
			ID:           "node-us-1",
			Name:         "美国 BGP 01",
			OriginalName: "🇺🇸 美国 BGP 01",
			Type:         "trojan",
			Server:       "us1.example.com",
			Port:         443,
			SourceID:     "sub-1",
			NameCountry:  "US",
			CountryName:  "美国",
			RawConfig: map[string]any{
				"name":     "美国 BGP 01",
				"type":     "trojan",
				"server":   "us1.example.com",
				"port":     443,
				"password": "test-password-us",
				"sni":      "us1.example.com",
				"udp":      true,
			},
		},
	}
}

func sampleVPNItem(t *testing.T) VPNRuntimeItem {
	t.Helper()
	priv := make([]byte, 32)
	pub := make([]byte, 32)
	_, _ = rand.Read(priv)
	_, _ = rand.Read(pub)
	return VPNRuntimeItem{
		Profile: model.VPNProfileRecord{
			ID:       "vpn-wg-test",
			Name:     "公司内网WG",
			Protocol: model.VPNProtocolWireGuard,
			Enabled:  true,
			Routing: model.VPNRoutingConfig{
				IntranetCIDRs:     []string{"10.10.0.0/16"},
				IntranetDomains:   []string{"corp.internal"},
				IntranetDNS:       []string{"10.10.0.53"},
				IncludeInVPNGroup: true,
			},
			WireGuard: &model.WireGuardVPNConfig{
				Server:    "wg.corp.example.com",
				Port:      51820,
				IP:        "10.10.0.2/32",
				PublicKey: base64.StdEncoding.EncodeToString(pub),
				UDP:       true,
			},
		},
		Secrets: vpn.VPNSecretBundle{
			WireGuardPrivateKey: base64.StdEncoding.EncodeToString(priv),
		},
	}
}

type mockTemplateLookup map[string]model.SubscriptionTemplate

func (m mockTemplateLookup) GetTemplate(sourceID string) (model.SubscriptionTemplate, bool) {
	tpl, ok := m[sourceID]
	return tpl, ok
}

func TestBuildRuntimeConfigSmartTunAndLowMemory(t *testing.T) {
	if err := InitHomeDir(t.TempDir()); err != nil {
		t.Fatalf("InitHomeDir failed: %v", err)
	}
	cfg := model.DefaultMobileConfig()
	cfg.GroupStrategy = "smart"
	cfg.BypassLan = true
	cfg.LowMemoryMode = true

	built, err := BuildRuntimeConfig(BuildInput{
		Nodes:            sampleNodes(),
		Config:           cfg,
		VPNItems:         []VPNRuntimeItem{sampleVPNItem(t)},
		HasVerifiedGeoIP: false,
		TunFD:            42,
	})
	if err != nil {
		t.Fatalf("BuildRuntimeConfig failed: %v", err)
	}

	if built.GroupStrategyActive != "smart" || built.ConfigSourceActive != "all_nodes" {
		t.Fatalf("unexpected strategy/source: %s / %s", built.GroupStrategyActive, built.ConfigSourceActive)
	}
	if !built.TunEnabled || built.TunFD != 42 {
		t.Fatalf("expected TunEnabled=true TunFD=42, got %v/%d", built.TunEnabled, built.TunFD)
	}
	if built.VPNCount != 1 || built.VPNRuleCount < 2 {
		t.Fatalf("expected VPNCount=1 VPNRuleCount>=2, got %d/%d", built.VPNCount, built.VPNRuleCount)
	}

	// Strictly pure manual select & zero emojis across all smart groups
	for gName, gType := range built.GroupTypes {
		if gType != "select" {
			t.Fatalf("smart mode group %q has forbidden non-select type %q", gName, gType)
		}
		for _, r := range gName {
			if r >= 0x1F000 || unicode.Is(unicode.So, r) {
				t.Fatalf("smart group name %q contains forbidden emoji/symbol", gName)
			}
		}
	}

	// Parse rendered YAML structure and verify Android TUN + low-memory keys
	var doc map[string]any
	if err := yaml.Unmarshal([]byte(built.YAML), &doc); err != nil {
		t.Fatalf("unmarshal built YAML failed: %v", err)
	}
	tunMap, ok := doc["tun"].(map[string]any)
	if !ok {
		t.Fatalf("missing tun block in YAML")
	}
	if tunMap["enable"] != true || tunMap["file-descriptor"] != 42 || tunMap["stack"] != "gvisor" {
		t.Fatalf("unexpected tun config: %#v", tunMap)
	}
	if tunMap["auto-route"] != false || tunMap["auto-detect-interface"] != false || tunMap["strict-route"] != false {
		t.Fatalf("Android TUN must disable auto-route/auto-detect-interface/strict-route: %#v", tunMap)
	}
	if doc["geodata-loader"] != "memconservative" || doc["geodata-mode"] != false {
		t.Fatalf("expected low-memory geodata flags")
	}
	profileMap, _ := doc["profile"].(map[string]any)
	if profileMap["store-selected"] != false || profileMap["store-fake-ip"] != false {
		t.Fatalf("expected profile store-selected=false and store-fake-ip=false")
	}

	// Verify Mihomo itself can parse the generated YAML (with TUN disabled for parser check on Windows)
	pureProxyBuilt, err := BuildRuntimeConfig(BuildInput{
		Nodes:    sampleNodes(),
		Config:   cfg,
		VPNItems: []VPNRuntimeItem{sampleVPNItem(t)},
		TunFD:    0,
	})
	if err != nil {
		t.Fatalf("BuildRuntimeConfig pure proxy failed: %v", err)
	}
	if pureProxyBuilt.TunEnabled {
		t.Fatalf("expected TunEnabled=false when TunFD=0")
	}
	if _, err := executor.ParseWithBytes([]byte(pureProxyBuilt.YAML)); err != nil {
		t.Fatalf("Mihomo executor.ParseWithBytes failed on smart+VPN YAML: %v", err)
	}
}

func TestBuildRuntimeConfigSubscriptionStrategyAndVPNOnly(t *testing.T) {
	if err := InitHomeDir(t.TempDir()); err != nil {
		t.Fatalf("InitHomeDir failed: %v", err)
	}

	// 1. Subscription template strategy (verifies unsafe RULE-SET/GEOSITE stripped, VPN rules prepended)
	cfg := model.DefaultMobileConfig()
	cfg.GroupStrategy = "subscription"
	cfg.GroupTemplateSourceID = "sub-1"

	tplLookup := mockTemplateLookup{
		"sub-1": {
			SourceID:   "sub-1",
			SourceName: "原分组机场",
			ProxyGroups: []model.SubscriptionProxyGroup{
				{Name: "主通道", Type: "select", Proxies: []string{"香港 IPLC 01", "美国 BGP 01"}},
			},
			Rules: []string{
				"RULE-SET,remote-list,主通道",
				"GEOSITE,cn,DIRECT",
				"DOMAIN-SUFFIX,openai.com,主通道",
				"MATCH,主通道",
			},
		},
	}

	subBuilt, err := BuildRuntimeConfig(BuildInput{
		Subscriptions: []model.SubscriptionSource{{ID: "sub-1", Name: "原分组机场", Enabled: true}},
		Nodes:         sampleNodes(),
		Config:        cfg,
		Templates:     tplLookup,
		VPNItems:      []VPNRuntimeItem{sampleVPNItem(t)},
		TunFD:         0,
	})
	if err != nil {
		t.Fatalf("subscription BuildRuntimeConfig failed: %v", err)
	}
	if subBuilt.GroupStrategyActive != "subscription" {
		t.Fatalf("expected strategy=subscription, got %q", subBuilt.GroupStrategyActive)
	}
	if strings.Contains(subBuilt.YAML, "RULE-SET,") || strings.Contains(subBuilt.YAML, "GEOSITE,") {
		t.Fatalf("unsafe online RULE-SET/GEOSITE leaked into offline-safe YAML")
	}
	if !strings.Contains(subBuilt.YAML, "IP-CIDR,10.10.0.0/16,") {
		t.Fatalf("expected VPN intranet rule prepended in subscription strategy")
	}
	if _, err := executor.ParseWithBytes([]byte(subBuilt.YAML)); err != nil {
		t.Fatalf("Mihomo executor.ParseWithBytes failed on subscription YAML: %v", err)
	}

	// 2. VPN-only standalone mode (0 subscription nodes + 1 VPN)
	vpnOnlyBuilt, err := BuildRuntimeConfig(BuildInput{
		Nodes:    nil,
		Config:   model.DefaultMobileConfig(),
		VPNItems: []VPNRuntimeItem{sampleVPNItem(t)},
		TunFD:    0,
	})
	if err != nil {
		t.Fatalf("vpn-only BuildRuntimeConfig failed: %v", err)
	}
	if vpnOnlyBuilt.ConfigSourceActive != "vpn_only" || vpnOnlyBuilt.VPNCount != 1 {
		t.Fatalf("expected vpn_only mode with 1 VPN, got %+v", vpnOnlyBuilt)
	}
	if _, err := executor.ParseWithBytes([]byte(vpnOnlyBuilt.YAML)); err != nil {
		t.Fatalf("Mihomo executor.ParseWithBytes failed on vpn_only YAML: %v", err)
	}
}

func TestRealSpeedTrackerSustainedWindowAndAntiSpike(t *testing.T) {
	tr := newRealSpeedTracker()
	t0 := time.Date(2026, 12, 2, 12, 0, 0, 0, time.UTC)

	metaMap := map[string]ProxyRuntimeMeta{
		"香港 IPLC 01": {Name: "香港 IPLC 01", Kind: "direct", NodeID: "node-hk-1"},
	}
	metaLookup := func(name string) (ProxyRuntimeMeta, bool) {
		m, ok := metaMap[name]
		return m, ok
	}

	// Feed steady 10 MiB/s (80 Mbps) over 4 buckets = 2.0 seconds (10 sub-ticks of 250ms, 2.5 MiB per sub-tick)
	const bytesPerTick = int64(2_500_000) // 10,000,000 bytes/sec = 80 Mbps
	var cumDL int64
	var peaks []RealSpeedSample
	for i := 0; i < 11; i++ {
		now := t0.Add(time.Duration(i) * 250 * time.Millisecond)
		cumDL += bytesPerTick
		out, _ := tr.ObserveSubTickDetailed(now, []connTrafficRecord{
			{
				ID:            "conn-1",
				LeafProxy:     "香港 IPLC 01",
				DownloadTotal: cumDL,
				UploadTotal:   0,
				Start:         t0.Add(-5 * time.Second),
			},
			{
				// DIRECT traffic must be ignored
				ID:            "conn-direct",
				LeafProxy:     "DIRECT",
				DownloadTotal: cumDL * 10,
				Start:         t0.Add(-5 * time.Second),
			},
		}, metaLookup)
		peaks = append(peaks, out...)
	}

	if len(peaks) == 0 {
		t.Fatalf("expected at least one sustained real speed peak sample")
	}
	last := peaks[len(peaks)-1]
	if last.NodeID != "node-hk-1" {
		t.Fatalf("unexpected NodeID: %q", last.NodeID)
	}
	if last.DownloadMbps < 70 || last.DownloadMbps > 90 {
		t.Fatalf("expected ~80 Mbps sustained download speed, got %.2f Mbps", last.DownloadMbps)
	}
	for _, p := range peaks {
		if p.ProxyName == "DIRECT" {
			t.Fatalf("DIRECT must never emit real speed peaks")
		}
	}
}

func TestMemoryControllerAndGeoUpdater(t *testing.T) {
	mc := NewMemoryController(true, 16) // clamped to 32 MiB
	stats := mc.OptimizeNow("unit_test")
	if stats.MemoryLimitMB != 32 || !stats.LowMemoryMode || stats.LastTrimReason != "unit_test" {
		t.Fatalf("unexpected memory stats: %+v", stats)
	}

	// Verify GeoUpdater with real bundled lightweight Country.mmdb from android assets
	bundledPath := filepath.Join("..", "..", "android", "app", "src", "main", "assets", "geo", "Country.mmdb")
	bundledBytes, err := os.ReadFile(bundledPath)
	if err != nil {
		t.Fatalf("expected bundled Country.mmdb at %s: %v", bundledPath, err)
	}

	homeDir := t.TempDir()
	gu := NewGeoUpdater(homeDir, bundledPath)
	st := gu.SyncBundled(bundledPath)
	if !st.Ready || st.IsFullDB || !gu.HasVerifiedGeoIP() {
		t.Fatalf("SyncBundled failed: %+v", st)
	}

	// ImportFile rejects invalid file
	badFile := filepath.Join(t.TempDir(), "bad.mmdb")
	_ = os.WriteFile(badFile, []byte("not a valid maxmind db"), 0o644)
	if _, err := gu.ImportFile(badFile); err == nil {
		t.Fatalf("expected ImportFile to reject invalid mmdb")
	}

	// UpdateFromMirrors falls back from failing mirror 1 to succeeding mirror 2
	gu.SetHTTPClient(&http.Client{
		Transport: roundTripFunc(func(r *http.Request) (*http.Response, error) {
			if strings.Contains(r.URL.Host, "fail.mirror") {
				return &http.Response{
					StatusCode: http.StatusInternalServerError,
					Body:       io.NopCloser(strings.NewReader("error")),
					Header:     make(http.Header),
				}, nil
			}
			return &http.Response{
				StatusCode: http.StatusOK,
				Body:       io.NopCloser(bytes.NewReader(bundledBytes)),
				Header:     make(http.Header),
			}, nil
		}),
	})
	gu.SetMirrors([]string{"https://fail.mirror.local/Country.mmdb", "https://ok.mirror.local/Country.mmdb"})
	updatedSt, err := gu.UpdateFromMirrors(context.Background())
	if err != nil || !updatedSt.Ready {
		t.Fatalf("UpdateFromMirrors fallback failed: err=%v status=%+v", err, updatedSt)
	}
}

func allocateFreePort(t *testing.T) int {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("allocate free port: %v", err)
	}
	port := ln.Addr().(*net.TCPAddr).Port
	_ = ln.Close()
	return port
}

func TestManagerLivePureProxyLifecycle(t *testing.T) {
	homeDir := t.TempDir()
	cfg := model.DefaultMobileConfig()
	cfg.MixedPort = allocateFreePort(t)
	cfg.TunEnabled = false

	mgr := NewManager(homeDir, cfg)
	t.Cleanup(func() {
		_, _ = mgr.Stop()
	})

	input := BuildInput{
		Nodes:  sampleNodes(),
		Config: cfg,
		TunFD:  0,
	}

	st, err := mgr.Start(context.Background(), 0, input)
	if err != nil {
		t.Fatalf("Manager.Start failed: %v", err)
	}
	if !st.Running || st.TunActive || st.MixedPort != cfg.MixedPort {
		t.Fatalf("unexpected running status: %+v", st)
	}

	// SetMode live
	st, err = mgr.SetMode("global")
	if err != nil || st.Mode != "global" {
		t.Fatalf("SetMode(global) failed: err=%v status=%+v", err, st)
	}

	// ListProxyGroups live
	groups := mgr.ListProxyGroups(input)
	if len(groups) == 0 || groups[0].Name != GroupNameMain {
		t.Fatalf("unexpected live proxy groups: %+v", groups)
	}

	// SelectProxy live
	st, err = mgr.SelectProxy(GroupNameMain, "美国 BGP 01")
	if err != nil || st.SelectedNode != "美国 BGP 01" {
		t.Fatalf("SelectProxy failed: err=%v status=%+v", err, st)
	}

	// ResetNetwork appends log and succeeds
	_ = mgr.ResetNetwork()
	logs := mgr.GetRecentLogs(50)
	foundResetLog := false
	for _, l := range logs {
		if strings.Contains(l.Payload, "[网络切换]") {
			foundResetLog = true
			break
		}
	}
	if !foundResetLog {
		t.Fatalf("expected [网络切换] log after ResetNetwork")
	}

	mgr.ClearLogs()
	if len(mgr.GetRecentLogs(10)) != 0 {
		t.Fatalf("expected empty logs after ClearLogs")
	}

	// Stop cleanly
	stopSt, err := mgr.Stop()
	if err != nil || stopSt.Running {
		t.Fatalf("Manager.Stop failed: err=%v status=%+v", err, stopSt)
	}
}
