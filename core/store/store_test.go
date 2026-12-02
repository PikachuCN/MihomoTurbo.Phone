package store

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"

	"mihomoturbo-phone/core/model"
)

func TestStorePersistenceAcrossReload(t *testing.T) {
	dir := t.TempDir()
	st, err := New(dir)
	if err != nil {
		t.Fatalf("New store failed: %v", err)
	}

	// Config persistence
	cfg := st.GetConfig()
	cfg.Mode = "global"
	cfg.MixedPort = 17890
	cfg.PerAppMode = "disallow"
	cfg.PerAppPackages = []string{"com.tencent.mm", "com.eg.android.AlipayGphone"}
	cfg.GroupStrategy = "subscription"
	cfg.GroupTemplateSourceID = "sub-1"
	cfg.ThemeMode = "dark"
	if _, err := st.SaveConfig(cfg); err != nil {
		t.Fatalf("SaveConfig failed: %v", err)
	}
	if _, err := st.SetSelectedNode("节点选择", "香港 01"); err != nil {
		t.Fatalf("SetSelectedNode failed: %v", err)
	}

	// Subscriptions, nodes, and templates
	sub := model.SubscriptionSource{
		ID:          "sub-1",
		Name:        "机场 A",
		Type:        "url",
		URL:         "https://example.com/sub.yaml",
		Enabled:     true,
		NodeCount:   2,
		HasTemplate: true,
	}
	nodes := []model.ProxyNode{
		{ID: "node-a", Name: "香港 01", OriginalName: "香港 01", Type: "ss", Server: "1.1.1.1", Port: 443, SourceID: "sub-1"},
		{ID: "node-b", Name: "日本 01", OriginalName: "日本 01", Type: "vmess", Server: "2.2.2.2", Port: 443, SourceID: "sub-1"},
	}
	if err := st.SaveSubscriptionsAndNodes([]model.SubscriptionSource{sub}, nodes, 3, 1); err != nil {
		t.Fatalf("SaveSubscriptionsAndNodes failed: %v", err)
	}

	tpl := model.SubscriptionTemplate{
		SourceID:   "sub-1",
		SourceName: "机场 A",
		ProxyGroups: []model.SubscriptionProxyGroup{
			{Name: "主选择", Type: "select", Proxies: []string{"香港 01", "日本 01"}},
		},
		Rules: []string{"DOMAIN-SUFFIX,google.com,主选择", "MATCH,主选择"},
	}
	if err := st.UpsertTemplate(tpl); err != nil {
		t.Fatalf("UpsertTemplate failed: %v", err)
	}

	// Real speeds
	rec, improved, err := st.ApplyRealSpeed("node-a", "香港 01", 215.5, 48.2, "2026-12-02T10:00:00Z")
	if err != nil || !improved || rec.DownloadMbps != 215.5 {
		t.Fatalf("ApplyRealSpeed failed: rec=%+v improved=%v err=%v", rec, improved, err)
	}

	// Re-open Store from same directory and verify every persisted artifact
	reopened, err := New(dir)
	if err != nil {
		t.Fatalf("reopen store failed: %v", err)
	}

	loadedCfg := reopened.GetConfig()
	if loadedCfg.Mode != "global" || loadedCfg.MixedPort != 17890 || loadedCfg.PerAppMode != "disallow" {
		t.Fatalf("reloaded config mismatch: %+v", loadedCfg)
	}
	if loadedCfg.SelectedNodes["节点选择"] != "香港 01" {
		t.Fatalf("reloaded SelectedNodes mismatch: %+v", loadedCfg.SelectedNodes)
	}
	if len(loadedCfg.PerAppPackages) != 2 {
		t.Fatalf("reloaded PerAppPackages mismatch: %+v", loadedCfg.PerAppPackages)
	}

	loadedSubs := reopened.ListSubscriptions()
	if len(loadedSubs) != 1 || !loadedSubs[0].HasTemplate {
		t.Fatalf("reloaded subscriptions mismatch: %+v", loadedSubs)
	}
	loadedNodes := reopened.ListNodes()
	if len(loadedNodes) != 2 {
		t.Fatalf("expected 2 reloaded nodes, got %d", len(loadedNodes))
	}
	rawCnt, dedupCnt := reopened.SubscriptionCounts()
	if rawCnt != 3 || dedupCnt != 1 {
		t.Fatalf("expected counts 3/1, got %d/%d", rawCnt, dedupCnt)
	}

	loadedTpl, ok := reopened.GetTemplate("sub-1")
	if !ok || len(loadedTpl.ProxyGroups) != 1 || len(loadedTpl.Rules) != 2 {
		t.Fatalf("reloaded template mismatch: ok=%v tpl=%+v", ok, loadedTpl)
	}
	if len(reopened.TemplateSummaries()) != 1 {
		t.Fatalf("expected 1 template summary")
	}

	speedRec, ok := reopened.GetRealSpeed("node-a")
	if !ok || speedRec.DownloadMbps != 215.5 {
		t.Fatalf("reloaded real speed mismatch: ok=%v rec=%+v", ok, speedRec)
	}

	// Reset single node then all
	if err := reopened.ResetRealSpeeds("node-a"); err != nil {
		t.Fatalf("ResetRealSpeeds failed: %v", err)
	}
	if _, exists := reopened.GetRealSpeed("node-a"); exists {
		t.Fatalf("expected node-a real speed cleared")
	}

	if err := reopened.DeleteTemplate("sub-1"); err != nil {
		t.Fatalf("DeleteTemplate failed: %v", err)
	}
	if _, exists := reopened.GetTemplate("sub-1"); exists {
		t.Fatalf("expected template deleted")
	}
	if deleted, err := reopened.DeleteSubscription("sub-1"); err != nil || !deleted {
		t.Fatalf("DeleteSubscription failed: deleted=%v err=%v", deleted, err)
	}
}

func TestStoreConcurrentAccess(t *testing.T) {
	st, err := New(filepath.Join(t.TempDir(), "data"))
	if err != nil {
		t.Fatalf("New store failed: %v", err)
	}

	var wg sync.WaitGroup
	for i := 0; i < 8; i++ {
		wg.Add(1)
		go func(idx int) {
			defer wg.Done()
			for j := 0; j < 10; j++ {
				_, _ = st.SetSelectedNode("节点选择", fmt.Sprintf("HK-%d-%d", idx, j))
				_, _, _ = st.ApplyRealSpeed(fmt.Sprintf("node-%d", idx), "HK", float64(10+j*5), 5.0, "2026-12-02T10:00:00Z")
				_ = st.GetConfig()
				_ = st.AllRealSpeeds()
			}
		}(i)
	}
	wg.Wait()

	if len(st.AllRealSpeeds()) != 8 {
		t.Fatalf("expected 8 real speed records, got %d", len(st.AllRealSpeeds()))
	}
}

func TestStoreLegacyConfigAppearanceMigrationAndSave(t *testing.T) {
	dir := t.TempDir()
	legacyJSON := `{
  "mode": "rule",
  "tunEnabled": true,
  "perAppMode": "all",
  "perAppPackages": [],
  "allowLan": false,
  "bypassLan": true,
  "mixedPort": 7890,
  "ipv6": false,
  "logLevel": "info",
  "groupStrategy": "smart",
  "recordRealSpeedPeak": true,
  "lowMemoryMode": true,
  "memoryLimitMb": 64,
  "themeMode": "dark",
  "selectedNodes": {
    "节点选择": "香港 01"
  }
}
`
	cfgPath := filepath.Join(dir, "config.json")
	if err := os.WriteFile(cfgPath, []byte(legacyJSON), 0o644); err != nil {
		t.Fatalf("write legacy config.json: %v", err)
	}

	st, err := New(dir)
	if err != nil {
		t.Fatalf("New store from legacy config failed: %v", err)
	}
	loaded := st.GetConfig()
	if loaded.ThemeMode != "dark" || loaded.SelectedNodes["节点选择"] != "香港 01" {
		t.Fatalf("legacy fields lost after load: %+v", loaded)
	}
	if loaded.Appearance != model.DefaultMobileAppearance() {
		t.Fatalf("expected legacy config migrated to default appearance %+v, got %+v", model.DefaultMobileAppearance(), loaded.Appearance)
	}

	// Update appearance including explicit 0 slider values and save
	want := model.MobileAppearanceConfig{
		ActiveSkinID:      "aurora-glass",
		SurfaceMaterial:   "mica",
		GlassPreset:       "custom",
		ScrimOpacity:      0,
		GlassTransparency: 0,
		CardRadiusDp:      16,
	}
	loaded.Appearance = want
	saved, err := st.SaveConfig(loaded)
	if err != nil {
		t.Fatalf("SaveConfig with appearance failed: %v", err)
	}
	if saved.Appearance != want {
		t.Fatalf("saved appearance mismatch: want %+v, got %+v", want, saved.Appearance)
	}

	rawOnDisk, err := os.ReadFile(cfgPath)
	if err != nil {
		t.Fatalf("read persisted config.json: %v", err)
	}
	diskStr := string(rawOnDisk)
	for _, token := range []string{
		`"appearance"`,
		`"activeSkinId": "aurora-glass"`,
		`"surfaceMaterial": "mica"`,
		`"glassPreset": "custom"`,
		`"scrimOpacity": 0`,
		`"glassTransparency": 0`,
		`"cardRadiusDp": 16`,
	} {
		if !strings.Contains(diskStr, token) {
			t.Fatalf("expected %s in config.json, got:\n%s", token, diskStr)
		}
	}

	// Re-open store and confirm persisted appearance (with explicit 0 values) reloads intact
	reopened, err := New(dir)
	if err != nil {
		t.Fatalf("reopen store failed: %v", err)
	}
	reloaded := reopened.GetConfig()
	if reloaded.Appearance != want {
		t.Fatalf("reloaded appearance mismatch: want %+v, got %+v", want, reloaded.Appearance)
	}
}
