package proxycore

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"slices"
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

func TestParseProcSmapsRollupPSS(t *testing.T) {
	realSample := `558c0c200000-7ffd6f220000 ---p 00000000 00:00 0                          [rollup]
Rss:               65432 kB
Pss_Dirty:         18432 kB
Pss_Anon:          18000 kB
Pss:               24576 kB
Pss_File:           6576 kB
Pss_Shmem:             0 kB
Shared_Clean:      40000 kB
Private_Dirty:     18000 kB
`
	cases := []struct {
		name string
		raw  string
		want uint64
	}{
		{name: "real_smaps_rollup", raw: realSample, want: 24576 * 1024},
		{name: "tab_and_crlf", raw: "Rss:\t1000 kB\r\nPss:\t  4096 KB\r\n", want: 4096 * 1024},
		{name: "no_space_after_colon", raw: "Pss:1234 kB\n", want: 1234 * 1024},
		{name: "unit_omitted", raw: "Pss: 512\n", want: 512 * 1024},
		{name: "zero_value", raw: "Pss: 0 kB\n", want: 0},
		{name: "empty_input", raw: "", want: 0},
		{name: "missing_pss", raw: "Rss: 65432 kB\nPss_Dirty: 18432 kB\n", want: 0},
		{name: "malformed_non_numeric", raw: "Pss: abc kB\n", want: 0},
		{name: "malformed_negative", raw: "Pss: -10 kB\n", want: 0},
		{name: "malformed_empty_value", raw: "Pss:    \n", want: 0},
		{name: "unexpected_unit", raw: "Pss: 1024 MB\n", want: 0},
		{name: "uint64_overflow", raw: "Pss: 18446744073709551615 kB\n", want: 0},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if got := parseProcSmapsRollupPSS(tc.raw); got != tc.want {
				t.Fatalf("parseProcSmapsRollupPSS(%s) = %d, want %d", tc.name, got, tc.want)
			}
		})
	}
}

func TestParseProcStatusRssAnon(t *testing.T) {
	realSample := "Name:\tmihomoturbo\n" +
		"VmPeak:\t 1234567 kB\n" +
		"VmSize:\t 1234567 kB\n" +
		"VmRSS:\t  297000 kB\n" +
		"RssAnon:\t   38400 kB\n" +
		"RssFile:\t  258600 kB\n" +
		"RssShmem:\t       0 kB\n"

	cases := []struct {
		name string
		raw  string
		want uint64
	}{
		{name: "real_proc_status", raw: realSample, want: 38400 * 1024},
		{name: "crlf_spaces", raw: "VmRSS: 200000 kB\r\nRssAnon: 20480 kb\r\n", want: 20480 * 1024},
		{name: "zero_value", raw: "RssAnon:\t0 kB\n", want: 0},
		{name: "empty_input", raw: "", want: 0},
		{name: "missing_field", raw: "VmRSS:\t297000 kB\nRssFile:\t258600 kB\n", want: 0},
		{name: "malformed_value", raw: "RssAnon:\tinvalid kB\n", want: 0},
		{name: "unexpected_unit", raw: "RssAnon:\t1024 bytes\n", want: 0},
		{name: "uint64_overflow", raw: "RssAnon:\t18446744073709551615 kB\n", want: 0},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if got := parseProcStatusRssAnon(tc.raw); got != tc.want {
				t.Fatalf("parseProcStatusRssAnon(%s) = %d, want %d", tc.name, got, tc.want)
			}
		})
	}
}

func TestMemoryStatsGoRuntimeAndPSS(t *testing.T) {
	goMem := GetGoRuntimeMemoryBytes()
	if goMem == 0 {
		t.Fatalf("expected GetGoRuntimeMemoryBytes() > 0")
	}
	pss := GetProcessPSSBytes()
	if pss == 0 {
		t.Fatalf("expected GetProcessPSSBytes() > 0")
	}

	mc := NewMemoryController(true, 64)
	st := mc.Stats()
	if st.GoRuntimeBytes == 0 {
		t.Fatalf("expected MemoryController.Stats().GoRuntimeBytes > 0, got %+v", st)
	}
	if st.ProcessPSSBytes == 0 {
		t.Fatalf("expected MemoryController.Stats().ProcessPSSBytes > 0, got %+v", st)
	}
	if st.ProcessRSSBytes == 0 {
		t.Fatalf("expected MemoryController.Stats().ProcessRSSBytes > 0, got %+v", st)
	}

	// Verify freed bytes estimation precedence: max(goFreed, pssFreed), fallback to rssFreed.
	if got := computeFreedBytesEstimate(40<<20, 25<<20, 50<<20, 40<<20, 200<<20, 195<<20); got != 15<<20 {
		t.Fatalf("expected goFreed (15 MiB), got %d", got)
	}
	if got := computeFreedBytesEstimate(40<<20, 38<<20, 50<<20, 35<<20, 200<<20, 200<<20); got != 15<<20 {
		t.Fatalf("expected pssFreed (15 MiB), got %d", got)
	}
	if got := computeFreedBytesEstimate(40<<20, 41<<20, 50<<20, 50<<20, 200<<20, 190<<20); got != 10<<20 {
		t.Fatalf("expected fallback rssFreed (10 MiB), got %d", got)
	}
	if got := computeFreedBytesEstimate(40<<20, 45<<20, 50<<20, 55<<20, 200<<20, 205<<20); got != 0 {
		t.Fatalf("expected 0 when no metric dropped, got %d", got)
	}

	opt := mc.OptimizeNow("memory_metrics_test")
	if opt.GoRuntimeBytes == 0 || opt.ProcessPSSBytes == 0 || opt.ProcessRSSBytes == 0 {
		t.Fatalf("expected non-zero memory fields after OptimizeNow, got %+v", opt)
	}
	if opt.LastTrimReason != "memory_metrics_test" || opt.LastTrimmedAt == "" {
		t.Fatalf("expected trim metadata populated after OptimizeNow, got %+v", opt)
	}

	// Verify exact JSON field names expected by Android CoreModels.kt.
	rawStats, err := json.Marshal(opt)
	if err != nil {
		t.Fatalf("marshal MemoryStats failed: %v", err)
	}
	var statsMap map[string]any
	if err := json.Unmarshal(rawStats, &statsMap); err != nil {
		t.Fatalf("unmarshal MemoryStats map failed: %v", err)
	}
	for _, key := range []string{"processRssBytes", "processPssBytes", "goRuntimeBytes"} {
		if _, ok := statsMap[key]; !ok {
			t.Fatalf("missing expected MemoryStats JSON key %q in %s", key, string(rawStats))
		}
	}

	sample := model.ProxyTrafficSample{
		Timestamp:      "2026-12-02T12:00:00Z",
		MemoryRSSBytes: 200 << 20,
		MemoryGoBytes:  28 << 20,
		MemoryPSSBytes: 42 << 20,
	}
	rawSample, err := json.Marshal(sample)
	if err != nil {
		t.Fatalf("marshal ProxyTrafficSample failed: %v", err)
	}
	var sampleMap map[string]any
	if err := json.Unmarshal(rawSample, &sampleMap); err != nil {
		t.Fatalf("unmarshal ProxyTrafficSample map failed: %v", err)
	}
	for _, key := range []string{"memoryRssBytes", "memoryGoBytes", "memoryPssBytes"} {
		if _, ok := sampleMap[key]; !ok {
			t.Fatalf("missing expected ProxyTrafficSample JSON key %q in %s", key, string(rawSample))
		}
	}
}

func TestManagerTrafficSampleMemoryMetrics(t *testing.T) {
	homeDir := t.TempDir()
	cfg := model.DefaultMobileConfig()
	cfg.MixedPort = allocateFreePort(t)
	cfg.TunEnabled = false

	mgr := NewManager(homeDir, cfg)
	t.Cleanup(func() {
		_, _ = mgr.Stop()
	})

	sampleCh := make(chan model.ProxyTrafficSample, 4)
	mgr.SetOnTrafficSample(func(s model.ProxyTrafficSample) {
		select {
		case sampleCh <- s:
		default:
		}
	})

	input := BuildInput{
		Nodes:  sampleNodes(),
		Config: cfg,
		TunFD:  0,
	}
	if _, err := mgr.Start(context.Background(), 0, input); err != nil {
		t.Fatalf("Manager.Start failed: %v", err)
	}

	select {
	case s := <-sampleCh:
		if s.MemoryGoBytes == 0 {
			t.Fatalf("expected traffic sample MemoryGoBytes > 0, got %+v", s)
		}
		if s.MemoryPSSBytes == 0 {
			t.Fatalf("expected traffic sample MemoryPSSBytes > 0, got %+v", s)
		}
		if s.MemoryRSSBytes == 0 {
			t.Fatalf("expected traffic sample MemoryRSSBytes > 0, got %+v", s)
		}
	case <-time.After(3 * time.Second):
		t.Fatalf("timed out waiting for first 1-second traffic sample")
	}
}

func TestBuildRuntimeConfigMultiTunnelTiersExcludeFakeIPAndGlobal(t *testing.T) {
	if err := InitHomeDir(t.TempDir()); err != nil {
		t.Fatalf("InitHomeDir failed: %v", err)
	}

	makeWG := func(id, name string, routing model.VPNRoutingConfig) VPNRuntimeItem {
		priv := make([]byte, 32)
		pub := make([]byte, 32)
		_, _ = rand.Read(priv)
		_, _ = rand.Read(pub)
		return VPNRuntimeItem{
			Profile: model.VPNProfileRecord{
				ID:       id,
				Name:     name,
				Protocol: model.VPNProtocolWireGuard,
				Enabled:  true,
				Routing:  routing,
				WireGuard: &model.WireGuardVPNConfig{
					Server:    id + ".example.com",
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

	t1 := makeWG("vpn-split", "分流隧道", model.VPNRoutingConfig{
		RouteMode: model.VPNRouteModeSplit,
		StaticRoutes: []model.VPNStaticRoute{
			{CIDR: "10.20.0.0/16", Action: "vpn", Enabled: true},
			{CIDR: "10.20.1.0/24", Action: "direct", Enabled: true},
		},
		IntranetDomains:   []string{"corp.internal"},
		BypassFakeIP:      model.BoolPtr(true),
		IncludeInVPNGroup: true,
		IPVersion:         "ipv4-prefer",
	})
	t2 := makeWG("vpn-private", "私网隧道", model.VPNRoutingConfig{
		RouteMode: model.VPNRouteModePrivate,
		StaticRoutes: []model.VPNStaticRoute{
			{CIDR: "192.168.1.0/24", Action: "direct", Enabled: true},
		},
		IntranetDomains:   []string{"lab.local"},
		BypassFakeIP:      model.BoolPtr(false),
		IncludeInVPNGroup: true,
	})
	t3 := makeWG("vpn-global", "全局隧道", model.VPNRoutingConfig{
		RouteMode: model.VPNRouteModeGlobal,
		StaticRoutes: []model.VPNStaticRoute{
			{CIDR: "192.168.50.0/24", Action: "direct", Enabled: true},
		},
		ResolveRoutes:     true,
		IncludeInVPNGroup: true,
	})

	cfg := model.DefaultMobileConfig()
	cfg.GroupStrategy = "smart"
	cfg.BypassLan = true

	built, err := BuildRuntimeConfig(BuildInput{
		Nodes:    sampleNodes(),
		Config:   cfg,
		VPNItems: []VPNRuntimeItem{t1, t2, t3},
		TunFD:    0,
	})
	if err != nil {
		t.Fatalf("BuildRuntimeConfig failed: %v", err)
	}

	// Real embedded Mihomo parser must accept the entire compiled YAML including NETWORK,TCP/UDP, DIRECT excludes, FakeIPFilter, and ip-version.
	if _, err := executor.ParseWithBytes([]byte(built.YAML)); err != nil {
		t.Fatalf("Mihomo executor.ParseWithBytes failed: %v\nYAML:\n%s", err, built.YAML)
	}

	var doc struct {
		DNS struct {
			FakeIPFilter []string `yaml:"fake-ip-filter"`
		} `yaml:"dns"`
		Proxies []map[string]any `yaml:"proxies"`
		Rules   []string         `yaml:"rules"`
	}
	if err := yaml.Unmarshal([]byte(built.YAML), &doc); err != nil {
		t.Fatalf("unmarshal YAML failed: %v", err)
	}

	// Verify FakeIPFilter injected corp.internal but excluded lab.local (bypassFakeIp=false).
	if !slices.Contains(doc.DNS.FakeIPFilter, "+.corp.internal") {
		t.Fatalf("expected +.corp.internal in dns.fake-ip-filter: %v", doc.DNS.FakeIPFilter)
	}
	if slices.Contains(doc.DNS.FakeIPFilter, "+.lab.local") {
		t.Fatalf("expected +.lab.local NOT in dns.fake-ip-filter when bypassFakeIp=false: %v", doc.DNS.FakeIPFilter)
	}

	// Verify ip-version on Tunnel 1 proxy.
	foundIPVer := false
	for _, p := range doc.Proxies {
		if p["name"] == "分流隧道" && p["ip-version"] == "ipv4-prefer" {
			foundIPVer = true
			break
		}
	}
	if !foundIPVer {
		t.Fatalf("expected ip-version=ipv4-prefer on 分流隧道 proxy")
	}

	// Verify strict Tier 1 -> Tier 2 -> Tier 3 ordering:
	idxT1Exclude := slices.Index(doc.Rules, "IP-CIDR,10.20.1.0/24,DIRECT,no-resolve")
	idxT1Split := slices.Index(doc.Rules, "IP-CIDR,10.20.0.0/16,分流隧道,no-resolve")
	idxT3Exclude := slices.Index(doc.Rules, "IP-CIDR,192.168.50.0/24,DIRECT") // ResolveRoutes=true => no ",no-resolve"
	idxT2Private := slices.Index(doc.Rules, "IP-CIDR,10.0.0.0/8,私网隧道,no-resolve")
	idxSafety := slices.Index(doc.Rules, "IP-CIDR,127.0.0.0/8,DIRECT,no-resolve")
	idxT3NetTCP := slices.Index(doc.Rules, "NETWORK,TCP,全局隧道")
	idxT3NetUDP := slices.Index(doc.Rules, "NETWORK,UDP,全局隧道")
	idxBypassLan := slices.Index(doc.Rules, "GEOIP,LAN,DIRECT,no-resolve")

	for name, idx := range map[string]int{
		"T1Exclude": idxT1Exclude,
		"T1Split":   idxT1Split,
		"T3Exclude": idxT3Exclude,
		"T2Private": idxT2Private,
		"Safety":    idxSafety,
		"T3NetTCP":  idxT3NetTCP,
		"T3NetUDP":  idxT3NetUDP,
		"BypassLan": idxBypassLan,
	} {
		if idx < 0 {
			t.Fatalf("missing expected rule %s in compiled rules:\n%s", name, strings.Join(doc.Rules, "\n"))
		}
	}

	if !(idxT1Exclude < idxT1Split && idxT1Split < idxT3Exclude && idxT3Exclude < idxT2Private && idxT2Private < idxSafety && idxSafety < idxT3NetTCP && idxT3NetTCP < idxT3NetUDP && idxT3NetUDP < idxBypassLan) {
		t.Fatalf("tier rule ordering violated: T1Exclude=%d T1Split=%d T3Exclude=%d T2Private=%d Safety=%d T3NetTCP=%d T3NetUDP=%d BypassLan=%d\nrules:\n%s",
			idxT1Exclude, idxT1Split, idxT3Exclude, idxT2Private, idxSafety, idxT3NetTCP, idxT3NetUDP, idxBypassLan, strings.Join(doc.Rules, "\n"))
	}
}

func TestSessionTrafficTotalsAndRingClear(t *testing.T) {
	mgr := NewManager(t.TempDir(), model.DefaultMobileConfig())

	// Stopped manager always reports zero session totals.
	if up, down := mgr.sessionTrafficTotals(5000, 9000); up != 0 || down != 0 {
		t.Fatalf("expected zero totals when stopped, got up=%d down=%d", up, down)
	}

	mgr.stateMu.Lock()
	mgr.sessionBaseUpTotal = 1000
	mgr.sessionBaseDownTotal = 2500
	mgr.running.Store(true)
	mgr.stateMu.Unlock()

	up, down := mgr.sessionTrafficTotals(1600, 7500)
	if up != 600 || down != 5000 {
		t.Fatalf("expected delta up=600 down=5000, got up=%d down=%d", up, down)
	}

	// Negative deltas clamp to zero.
	up2, down2 := mgr.sessionTrafficTotals(200, 100)
	if up2 != 0 || down2 != 0 {
		t.Fatalf("expected clamped zero totals, got up=%d down=%d", up2, down2)
	}

	ring := newTrafficRing(4)
	ring.Push(model.ProxyTrafficSample{UpTotal: 100, DownTotal: 200})
	ring.Push(model.ProxyTrafficSample{UpTotal: 300, DownTotal: 400})
	if len(ring.Snapshot()) != 2 {
		t.Fatalf("expected 2 samples before clear")
	}
	ring.Clear()
	if len(ring.Snapshot()) != 0 {
		t.Fatalf("expected empty ring after clear, got %d", len(ring.Snapshot()))
	}
}

func TestBuildRuntimeConfigAllBuiltinStrategies(t *testing.T) {
	if err := InitHomeDir(t.TempDir()); err != nil {
		t.Fatalf("InitHomeDir failed: %v", err)
	}

	strategies := []struct {
		id              string
		wantGroups      []string
		forbidGroups    []string
		wantGeoIPRule   string // expected GEOIP,CN rule when HasVerifiedGeoIP=true (empty means forbidden)
		wantMatchRule   string
		wantDefaults    map[string]string
		wantProfilePart string
	}{
		{
			id:              model.GroupStrategySmart,
			wantGroups:      []string{GroupNameMain, GroupNameAI, GroupNameStreaming, GroupNameFallback, "香港节点", "美国节点"},
			forbidGroups:    []string{GroupNameDevGoogle, GroupNameSocial, GroupNameAppleMicrosoft, GroupNameDomestic},
			wantGeoIPRule:   "GEOIP,CN,DIRECT",
			wantMatchRule:   "MATCH," + GroupNameFallback,
			wantProfilePart: "智能分流",
			wantDefaults: map[string]string{
				GroupNameAI:        "美国 BGP 01",
				GroupNameStreaming: GroupNameMain,
				GroupNameFallback:  GroupNameMain,
			},
		},
		{
			id: model.GroupStrategyFineGrained,
			wantGroups: []string{
				GroupNameMain,
				GroupNameAI,
				GroupNameStreaming,
				GroupNameDevGoogle,
				GroupNameSocial,
				GroupNameAppleMicrosoft,
				GroupNameDomestic,
				GroupNameFallback,
				"香港节点",
				"美国节点",
			},
			wantGeoIPRule:   "GEOIP,CN," + GroupNameDomestic,
			wantMatchRule:   "MATCH," + GroupNameFallback,
			wantProfilePart: "精细场景",
			wantDefaults: map[string]string{
				GroupNameAI:             "美国 BGP 01",
				GroupNameStreaming:      GroupNameMain,
				GroupNameDevGoogle:      GroupNameMain,
				GroupNameSocial:         GroupNameMain,
				GroupNameAppleMicrosoft: "DIRECT",
				GroupNameDomestic:       "DIRECT",
				GroupNameFallback:       GroupNameMain,
			},
		},
		{
			id:              model.GroupStrategyOverseasOnly,
			wantGroups:      []string{GroupNameMain, GroupNameAI, GroupNameStreaming, "香港节点", "美国节点"},
			forbidGroups:    []string{GroupNameDevGoogle, GroupNameSocial, GroupNameAppleMicrosoft, GroupNameDomestic, GroupNameFallback},
			wantGeoIPRule:   "",
			wantMatchRule:   "MATCH,DIRECT",
			wantProfilePart: "仅代理海外",
			wantDefaults: map[string]string{
				GroupNameAI:        "美国 BGP 01",
				GroupNameStreaming: GroupNameMain,
			},
		},
		{
			id:              model.GroupStrategyMinimal,
			wantGroups:      []string{GroupNameMain, "香港节点", "美国节点"},
			forbidGroups:    []string{GroupNameAI, GroupNameStreaming, GroupNameDevGoogle, GroupNameSocial, GroupNameAppleMicrosoft, GroupNameDomestic, GroupNameFallback},
			wantGeoIPRule:   "GEOIP,CN,DIRECT",
			wantMatchRule:   "MATCH," + GroupNameMain,
			wantProfilePart: "精简分流",
			wantDefaults:    map[string]string{},
		},
	}

	for _, tc := range strategies {
		t.Run(tc.id, func(t *testing.T) {
			cfg := model.DefaultMobileConfig()
			cfg.GroupStrategy = tc.id
			cfg.BypassLan = true

			builtWithGeo, err := BuildRuntimeConfig(BuildInput{
				Nodes:            sampleNodes(),
				Config:           cfg,
				HasVerifiedGeoIP: true,
				TunFD:            0,
			})
			if err != nil {
				t.Fatalf("BuildRuntimeConfig(%s, geo=true) failed: %v", tc.id, err)
			}
			if builtWithGeo.GroupStrategyActive != tc.id {
				t.Fatalf("GroupStrategyActive = %q, want %q", builtWithGeo.GroupStrategyActive, tc.id)
			}
			if !strings.Contains(builtWithGeo.ActiveProfileLabel, tc.wantProfilePart) {
				t.Fatalf("ActiveProfileLabel %q missing %q", builtWithGeo.ActiveProfileLabel, tc.wantProfilePart)
			}

			// Every built-in group must strictly be pure manual select & zero emoji.
			for gName, gType := range builtWithGeo.GroupTypes {
				if gType != "select" {
					t.Fatalf("strategy %s generated forbidden non-select group %q (%q)", tc.id, gName, gType)
				}
				for _, r := range gName {
					if r >= 0x1F000 || unicode.Is(unicode.So, r) {
						t.Fatalf("strategy %s group name %q contains forbidden emoji/symbol", tc.id, gName)
					}
				}
			}

			for _, wg := range tc.wantGroups {
				if !slices.Contains(builtWithGeo.GroupOrder, wg) {
					t.Fatalf("strategy %s missing group %q in order %v", tc.id, wg, builtWithGeo.GroupOrder)
				}
			}
			for _, fg := range tc.forbidGroups {
				if slices.Contains(builtWithGeo.GroupOrder, fg) {
					t.Fatalf("strategy %s should not contain group %q in order %v", tc.id, fg, builtWithGeo.GroupOrder)
				}
			}

			// Primary group must not reference scenario groups (clean 3-layer acyclic DAG).
			for _, forbiddenRef := range []string{GroupNameAI, GroupNameStreaming, GroupNameDevGoogle, GroupNameSocial, GroupNameAppleMicrosoft, GroupNameDomestic, GroupNameFallback} {
				if slices.Contains(builtWithGeo.GroupMembers[GroupNameMain], forbiddenRef) {
					t.Fatalf("strategy %s primary group must not reference %q: %v", tc.id, forbiddenRef, builtWithGeo.GroupMembers[GroupNameMain])
				}
			}

			for gName, wantFirst := range tc.wantDefaults {
				members := builtWithGeo.GroupMembers[gName]
				if len(members) == 0 || members[0] != wantFirst {
					t.Fatalf("strategy %s group %q default = %v, want first=%q", tc.id, gName, members, wantFirst)
				}
			}

			var doc struct {
				Rules []string `yaml:"rules"`
			}
			if err := yaml.Unmarshal([]byte(builtWithGeo.YAML), &doc); err != nil {
				t.Fatalf("unmarshal YAML failed: %v", err)
			}
			if len(doc.Rules) == 0 {
				t.Fatalf("strategy %s compiled empty rules", tc.id)
			}
			if last := doc.Rules[len(doc.Rules)-1]; last != tc.wantMatchRule {
				t.Fatalf("strategy %s last rule = %q, want %q", tc.id, last, tc.wantMatchRule)
			}

			// Verify every non-GEOIP / non-MATCH offline rule parses cleanly in Mihomo and has zero duplicates.
			seenRules := make(map[string]struct{}, len(doc.Rules))
			for _, line := range doc.Rules {
				if _, dup := seenRules[line]; dup {
					t.Fatalf("strategy %s emitted duplicate rule %q", tc.id, line)
				}
				seenRules[line] = struct{}{}
				parts := splitTopLevelCSV(line)
				if len(parts) < 2 {
					t.Fatalf("malformed rule %q", line)
				}
				rType := strings.ToUpper(parts[0])
				if rType == "MATCH" || rType == "GEOIP" {
					continue
				}
				if !validateMihomoOfflineRule(rType, parts[1], parts[2], parts[3:]) {
					t.Fatalf("strategy %s emitted invalid Mihomo offline rule %q", tc.id, line)
				}
			}

			// Verify specificity & ordering invariants.
			if tc.wantGeoIPRule != "" {
				if !slices.Contains(doc.Rules, tc.wantGeoIPRule) {
					t.Fatalf("strategy %s missing expected %q rule (must omit no-resolve)", tc.id, tc.wantGeoIPRule)
				}
				if slices.Contains(doc.Rules, tc.wantGeoIPRule+",no-resolve") {
					t.Fatalf("strategy %s must NOT add no-resolve to %q", tc.id, tc.wantGeoIPRule)
				}
				idxGemini := indexRulePrefix(doc.Rules, "DOMAIN-SUFFIX,gemini.google.com,")
				idxYoutube := indexRulePrefix(doc.Rules, "DOMAIN-SUFFIX,youtube.com,")
				idxGoogle := indexRulePrefix(doc.Rules, "DOMAIN-SUFFIX,google.com,")
				idxBaidu := indexRulePrefix(doc.Rules, "DOMAIN-SUFFIX,baidu.com,")
				idxGeoCN := slices.Index(doc.Rules, tc.wantGeoIPRule)
				if !(idxGemini >= 0 && idxYoutube > idxGemini && idxGoogle > idxYoutube && idxBaidu > idxGoogle && idxGeoCN > idxBaidu) {
					t.Fatalf("strategy %s rule precedence broken: gemini=%d youtube=%d google=%d baidu=%d geoCN=%d",
						tc.id, idxGemini, idxYoutube, idxGoogle, idxBaidu, idxGeoCN)
				}
			} else {
				for _, r := range doc.Rules {
					if strings.HasPrefix(r, "GEOIP,CN,") {
						t.Fatalf("strategy %s should not emit GEOIP,CN rule, got %q", tc.id, r)
					}
				}
			}

			// Verify offline-safe parsing when HasVerifiedGeoIP=false (no Country.mmdb present).
			builtNoGeo, err := BuildRuntimeConfig(BuildInput{
				Nodes:            sampleNodes(),
				Config:           cfg,
				HasVerifiedGeoIP: false,
				TunFD:            0,
			})
			if err != nil {
				t.Fatalf("BuildRuntimeConfig(%s, geo=false) failed: %v", tc.id, err)
			}
			if strings.Contains(builtNoGeo.YAML, "GEOIP,CN,") {
				t.Fatalf("strategy %s emitted GEOIP,CN when HasVerifiedGeoIP=false", tc.id)
			}
			if _, err := executor.ParseWithBytes([]byte(builtNoGeo.YAML)); err != nil {
				t.Fatalf("Mihomo executor.ParseWithBytes failed for strategy %s: %v", tc.id, err)
			}
		})
	}
}

func indexRulePrefix(rules []string, prefix string) int {
	for i, r := range rules {
		if strings.HasPrefix(r, prefix) {
			return i
		}
	}
	return -1
}

func TestListProxyGroupsOfflineInvalidSelectionFallback(t *testing.T) {
	home := t.TempDir()
	cfg := model.DefaultMobileConfig()
	cfg.GroupStrategy = model.GroupStrategySmart
	cfg.SelectedNodes = map[string]string{
		GroupNameStreaming: "已删除的旧节点",
		GroupNameFallback:  "不存在的策略组",
	}
	mgr := NewManager(home, cfg)

	groups := mgr.ListProxyGroups(BuildInput{
		Nodes:  sampleNodes(),
		Config: cfg,
	})
	byName := make(map[string]model.ProxyGroupView, len(groups))
	for _, g := range groups {
		byName[g.Name] = g
	}

	for _, gName := range []string{GroupNameStreaming, GroupNameFallback} {
		g, ok := byName[gName]
		if !ok {
			t.Fatalf("expected group %q in offline ListProxyGroups", gName)
		}
		if g.Now != GroupNameMain {
			t.Fatalf("expected stale selection in %q to fall back to %q, got %q", gName, GroupNameMain, g.Now)
		}
		selectedCount := 0
		for _, item := range g.Items {
			if item.Selected {
				selectedCount++
			}
		}
		if selectedCount != 1 {
			t.Fatalf("expected exactly 1 selected item in %q after fallback, got %d", gName, selectedCount)
		}
	}
}

func TestMatchRouteAcrossBuiltinStrategies(t *testing.T) {
	home := t.TempDir()
	baseCfg := model.DefaultMobileConfig()
	baseCfg.MixedPort = allocateFreePort(t)
	baseCfg.Mode = "rule"
	baseCfg.BypassLan = true
	mgr := NewManager(home, baseCfg)
	defer func() { _, _ = mgr.Stop() }()

	type routeExpect struct {
		host       string
		wantGroup  string
		wantAction string
	}

	cases := []struct {
		strategy string
		checks   []routeExpect
	}{
		{
			strategy: model.GroupStrategySmart,
			checks: []routeExpect{
				{host: "chatgpt.com", wantGroup: GroupNameAI, wantAction: "proxy"},
				{host: "www.netflix.com", wantGroup: GroupNameStreaming, wantAction: "proxy"},
				{host: "github.com", wantGroup: GroupNameMain, wantAction: "proxy"},
				{host: "x.com", wantGroup: GroupNameMain, wantAction: "proxy"},
				{host: "www.baidu.com", wantGroup: "DIRECT", wantAction: "direct"},
				{host: "www.xiaohongshu.com", wantGroup: "DIRECT", wantAction: "direct"},
				{host: "unknown-overseas.example", wantGroup: GroupNameFallback, wantAction: "proxy"},
			},
		},
		{
			strategy: model.GroupStrategyFineGrained,
			checks: []routeExpect{
				{host: "gemini.google.com", wantGroup: GroupNameAI, wantAction: "proxy"},
				{host: "www.youtube.com", wantGroup: GroupNameStreaming, wantAction: "proxy"},
				{host: "github.com", wantGroup: GroupNameDevGoogle, wantAction: "proxy"},
				{host: "x.com", wantGroup: GroupNameSocial, wantAction: "proxy"},
				{host: "captive.apple.com", wantGroup: GroupNameAppleMicrosoft, wantAction: "direct"},
				{host: "www.baidu.com", wantGroup: GroupNameDomestic, wantAction: "direct"},
				{host: "unknown-overseas.example", wantGroup: GroupNameFallback, wantAction: "proxy"},
			},
		},
		{
			strategy: model.GroupStrategyOverseasOnly,
			checks: []routeExpect{
				{host: "claude.ai", wantGroup: GroupNameAI, wantAction: "proxy"},
				{host: "www.spotify.com", wantGroup: GroupNameStreaming, wantAction: "proxy"},
				{host: "github.com", wantGroup: GroupNameMain, wantAction: "proxy"},
				{host: "www.baidu.com", wantGroup: "DIRECT", wantAction: "direct"},
				{host: "unknown-domestic.example", wantGroup: "DIRECT", wantAction: "direct"},
			},
		},
		{
			strategy: model.GroupStrategyMinimal,
			checks: []routeExpect{
				{host: "chatgpt.com", wantGroup: GroupNameMain, wantAction: "proxy"},
				{host: "www.netflix.com", wantGroup: GroupNameMain, wantAction: "proxy"},
				{host: "www.xiaohongshu.com", wantGroup: "DIRECT", wantAction: "direct"},
				{host: "unknown-overseas.example", wantGroup: GroupNameMain, wantAction: "proxy"},
			},
		},
	}

	for _, tc := range cases {
		t.Run(tc.strategy, func(t *testing.T) {
			cfg := baseCfg
			cfg.GroupStrategy = tc.strategy
			_, err := mgr.Start(context.Background(), 0, BuildInput{
				Nodes:            sampleNodes(),
				Config:           cfg,
				HasVerifiedGeoIP: false,
			})
			if err != nil {
				t.Fatalf("mgr.Start(%s) failed: %v", tc.strategy, err)
			}
			for _, chk := range tc.checks {
				info := mgr.MatchRoute(context.Background(), chk.host, 443)
				if info.TargetGroup != chk.wantGroup || info.Action != chk.wantAction {
					t.Fatalf("strategy=%s host=%s got target=%q action=%q (rule=%s chains=%v), want target=%q action=%q",
						tc.strategy, chk.host, info.TargetGroup, info.Action, info.RuleDisplay, info.Chains, chk.wantGroup, chk.wantAction)
				}
			}
		})
	}
}
