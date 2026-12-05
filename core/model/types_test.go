package model

import (
	"encoding/json"
	"strings"
	"testing"
	"unicode"
)

func TestMobileConfigDefaultsAndNormalization(t *testing.T) {
	cfg := DefaultMobileConfig()
	if !cfg.TunEnabled {
		t.Fatalf("expected TunEnabled=true by default")
	}
	if cfg.PerAppMode != "all" {
		t.Fatalf("expected PerAppMode=all, got %q", cfg.PerAppMode)
	}
	if cfg.MixedPort != 7890 {
		t.Fatalf("expected MixedPort=7890, got %d", cfg.MixedPort)
	}
	if cfg.GroupStrategy != "smart" {
		t.Fatalf("expected GroupStrategy=smart, got %q", cfg.GroupStrategy)
	}
	if cfg.ThemeMode != "system" {
		t.Fatalf("expected ThemeMode=system, got %q", cfg.ThemeMode)
	}
	if !cfg.LowMemoryMode || cfg.MemoryLimitMB != 64 {
		t.Fatalf("expected LowMemoryMode=true MemoryLimitMB=64, got %v/%d", cfg.LowMemoryMode, cfg.MemoryLimitMB)
	}
	if cfg.Appearance != DefaultMobileAppearance() {
		t.Fatalf("expected default appearance %+v, got %+v", DefaultMobileAppearance(), cfg.Appearance)
	}
	if cfg.UpdateServerURL != "" {
		t.Fatalf("expected empty UpdateServerURL by default, got %q", cfg.UpdateServerURL)
	}

	dirty := MobileConfig{
		Mode:            "GLOBAL",
		PerAppMode:      "invalid",
		PerAppPackages:  []string{" com.example.a ", "", "com.example.a", "com.example.b"},
		MixedPort:       99999,
		GroupStrategy:   "unknown",
		MemoryLimitMB:   10,
		ThemeMode:       "neon",
		LogLevel:        "VERBOSE",
		UpdateServerURL: "  https://updates.example.com/mihomoturbo  ",
		SelectedNodes:   map[string]string{" 节点选择 ": " HK-01 ", "": "ignored"},
	}
	NormalizeMobileConfig(&dirty)
	if dirty.Mode != "global" {
		t.Fatalf("expected mode=global, got %q", dirty.Mode)
	}
	if dirty.PerAppMode != "all" {
		t.Fatalf("expected fallback perAppMode=all, got %q", dirty.PerAppMode)
	}
	if len(dirty.PerAppPackages) != 2 || dirty.PerAppPackages[0] != "com.example.a" || dirty.PerAppPackages[1] != "com.example.b" {
		t.Fatalf("unexpected normalized packages: %#v", dirty.PerAppPackages)
	}
	if dirty.MixedPort != 7890 {
		t.Fatalf("expected invalid MixedPort fallback to 7890, got %d", dirty.MixedPort)
	}
	if dirty.GroupStrategy != "smart" {
		t.Fatalf("expected fallback GroupStrategy=smart, got %q", dirty.GroupStrategy)
	}
	if dirty.MemoryLimitMB != 32 {
		t.Fatalf("expected MemoryLimitMB clamped to 32, got %d", dirty.MemoryLimitMB)
	}
	if dirty.ThemeMode != "system" {
		t.Fatalf("expected ThemeMode fallback to system, got %q", dirty.ThemeMode)
	}
	if dirty.LogLevel != "info" {
		t.Fatalf("expected LogLevel fallback to info, got %q", dirty.LogLevel)
	}
	if dirty.SelectedNodes["节点选择"] != "HK-01" || len(dirty.SelectedNodes) != 1 {
		t.Fatalf("unexpected SelectedNodes: %#v", dirty.SelectedNodes)
	}
	if dirty.UpdateServerURL != "https://updates.example.com/mihomoturbo" {
		t.Fatalf("expected trimmed UpdateServerURL, got %q", dirty.UpdateServerURL)
	}

	dirty.MemoryLimitMB = 2048
	NormalizeMobileConfig(&dirty)
	if dirty.MemoryLimitMB != 512 {
		t.Fatalf("expected MemoryLimitMB clamped to 512, got %d", dirty.MemoryLimitMB)
	}
	if dirty.Appearance != DefaultMobileAppearance() {
		t.Fatalf("expected zero appearance migrated to defaults %+v, got %+v", DefaultMobileAppearance(), dirty.Appearance)
	}
}

func TestMobileAppearanceNormalizationAndCloning(t *testing.T) {
	// Default values match constants
	def := DefaultMobileAppearance()
	if def.ActiveSkinID != DefaultSkinID ||
		def.SurfaceMaterial != DefaultSurfaceMaterial ||
		def.GlassPreset != DefaultGlassPreset ||
		def.ScrimOpacity != DefaultScrimOpacity ||
		def.GlassTransparency != DefaultGlassTransparency ||
		def.CardRadiusDp != DefaultCardRadiusDp {
		t.Fatalf("unexpected DefaultMobileAppearance: %+v", def)
	}

	// Nil safety
	NormalizeMobileAppearance(nil)

	// All-zero struct (legacy config migration) populates defaults
	var zero MobileAppearanceConfig
	NormalizeMobileAppearance(&zero)
	if zero != def {
		t.Fatalf("expected all-zero appearance migrated to %+v, got %+v", def, zero)
	}

	// Whitespace-only enums with zero ints also migrate to defaults
	wsZero := MobileAppearanceConfig{
		ActiveSkinID:    "   ",
		SurfaceMaterial: "\t",
		GlassPreset:     " ",
	}
	NormalizeMobileAppearance(&wsZero)
	if wsZero != def {
		t.Fatalf("expected whitespace-zero appearance migrated to %+v, got %+v", def, wsZero)
	}

	// Legacy JSON without appearance unmarshaled into zero MobileConfig migrates on normalize
	var legacyCfg MobileConfig
	if err := json.Unmarshal([]byte(`{"mode":"rule","themeMode":"dark"}`), &legacyCfg); err != nil {
		t.Fatalf("unmarshal legacy config: %v", err)
	}
	NormalizeMobileConfig(&legacyCfg)
	if legacyCfg.Appearance != def {
		t.Fatalf("expected legacy config appearance migrated to %+v, got %+v", def, legacyCfg.Appearance)
	}

	// Explicit 0 slider values must be preserved (never overwritten with defaults)
	zeroSliders := MobileAppearanceConfig{
		ActiveSkinID:      "aurora-glass",
		SurfaceMaterial:   "glass",
		GlassPreset:       "custom",
		ScrimOpacity:      0,
		GlassTransparency: 0,
		CardRadiusDp:      12,
	}
	NormalizeMobileAppearance(&zeroSliders)
	if zeroSliders.ScrimOpacity != 0 || zeroSliders.GlassTransparency != 0 || zeroSliders.CardRadiusDp != 12 {
		t.Fatalf("expected explicit 0 slider values preserved, got %+v", zeroSliders)
	}

	// JSON serialization must include explicit 0 fields (no omitempty)
	rawJSON, err := json.Marshal(zeroSliders)
	if err != nil {
		t.Fatalf("marshal zeroSliders: %v", err)
	}
	jsonStr := string(rawJSON)
	for _, wantKey := range []string{`"scrimOpacity":0`, `"glassTransparency":0`, `"cardRadiusDp":12`} {
		if !strings.Contains(jsonStr, wantKey) {
			t.Fatalf("expected %s in marshaled appearance JSON: %s", wantKey, jsonStr)
		}
	}

	// Valid enums (case-insensitive & trimmed)
	validSkins := []string{"default", "aurora-glass", "amber-mist", "emerald-depth"}
	validMaterials := []string{"glass", "mica", "solid"}
	validPresets := []string{"clear", "balanced", "frosted", "custom"}
	for _, sk := range validSkins {
		for _, mat := range validMaterials {
			for _, pr := range validPresets {
				a := MobileAppearanceConfig{
					ActiveSkinID:      " " + strings.ToUpper(sk) + " ",
					SurfaceMaterial:   " " + strings.ToUpper(mat) + " ",
					GlassPreset:       " " + strings.ToUpper(pr) + " ",
					ScrimOpacity:      25,
					GlassTransparency: 60,
					CardRadiusDp:      14,
				}
				NormalizeMobileAppearance(&a)
				if a.ActiveSkinID != sk || a.SurfaceMaterial != mat || a.GlassPreset != pr {
					t.Fatalf("valid enum normalization failed for (%s,%s,%s): got %+v", sk, mat, pr, a)
				}
			}
		}
	}

	// Invalid enums fall back to defaults, negative/low numbers clamp to lower bounds
	low := MobileAppearanceConfig{
		ActiveSkinID:      "neon-cyber",
		SurfaceMaterial:   "acrylic",
		GlassPreset:       "ultra",
		ScrimOpacity:      -15,
		GlassTransparency: -1,
		CardRadiusDp:      2,
	}
	NormalizeMobileAppearance(&low)
	if low.ActiveSkinID != DefaultSkinID ||
		low.SurfaceMaterial != DefaultSurfaceMaterial ||
		low.GlassPreset != DefaultGlassPreset ||
		low.ScrimOpacity != 0 ||
		low.GlassTransparency != 0 ||
		low.CardRadiusDp != MinCardRadiusDp {
		t.Fatalf("unexpected low-bound / invalid-enum normalization: %+v", low)
	}

	// Upper bounds clamp strictly to 85 / 100 / 20
	high := MobileAppearanceConfig{
		ActiveSkinID:      "emerald-depth",
		SurfaceMaterial:   "mica",
		GlassPreset:       "frosted",
		ScrimOpacity:      120,
		GlassTransparency: 250,
		CardRadiusDp:      48,
	}
	NormalizeMobileAppearance(&high)
	if high.ScrimOpacity != MaxScrimOpacity ||
		high.GlassTransparency != MaxGlassTransparency ||
		high.CardRadiusDp != MaxCardRadiusDp {
		t.Fatalf("unexpected high-bound clamping: %+v", high)
	}

	// CardRadiusDp=0 on non-zero config clamps strictly to MinCardRadiusDp (8)
	zeroRadius := MobileAppearanceConfig{
		ActiveSkinID:      "amber-mist",
		SurfaceMaterial:   "solid",
		GlassPreset:       "balanced",
		ScrimOpacity:      34,
		GlassTransparency: 52,
		CardRadiusDp:      0,
	}
	NormalizeMobileAppearance(&zeroRadius)
	if zeroRadius.CardRadiusDp != MinCardRadiusDp {
		t.Fatalf("expected CardRadiusDp=0 clamped to %d, got %d", MinCardRadiusDp, zeroRadius.CardRadiusDp)
	}

	// CloneMobileConfig copies Appearance completely and independently
	orig := DefaultMobileConfig()
	orig.Appearance = MobileAppearanceConfig{
		ActiveSkinID:      "amber-mist",
		SurfaceMaterial:   "mica",
		GlassPreset:       "custom",
		ScrimOpacity:      18,
		GlassTransparency: 77,
		CardRadiusDp:      16,
	}
	cloned := CloneMobileConfig(orig)
	if cloned.Appearance != orig.Appearance {
		t.Fatalf("CloneMobileConfig did not copy Appearance: orig=%+v cloned=%+v", orig.Appearance, cloned.Appearance)
	}
	cloned.Appearance.ActiveSkinID = "emerald-depth"
	cloned.Appearance.CardRadiusDp = 20
	if orig.Appearance.ActiveSkinID != "amber-mist" || orig.Appearance.CardRadiusDp != 16 {
		t.Fatalf("mutating cloned Appearance affected original: %+v", orig.Appearance)
	}
}

func TestMobileConfigUpdateServerURLPersistenceAndLegacyCompat(t *testing.T) {
	// Default config must never embed a built-in update server URL and omits empty field in JSON
	def := DefaultMobileConfig()
	if def.UpdateServerURL != "" {
		t.Fatalf("expected DefaultMobileConfig().UpdateServerURL to be empty, got %q", def.UpdateServerURL)
	}
	defJSON, err := json.Marshal(def)
	if err != nil {
		t.Fatalf("marshal default config: %v", err)
	}
	if strings.Contains(string(defJSON), `"updateServerUrl"`) {
		t.Fatalf("expected empty updateServerUrl omitted from JSON, got: %s", string(defJSON))
	}

	// Whitespace-only URL normalizes cleanly to empty string
	wsCfg := DefaultMobileConfig()
	wsCfg.UpdateServerURL = " \t\r\n "
	NormalizeMobileConfig(&wsCfg)
	if wsCfg.UpdateServerURL != "" {
		t.Fatalf("expected whitespace-only UpdateServerURL normalized to empty, got %q", wsCfg.UpdateServerURL)
	}

	// Configured URL trims whitespace, survives JSON round-trip and CloneMobileConfig
	cfg := DefaultMobileConfig()
	cfg.UpdateServerURL = "  https://dl.example.com/mihomoturbo/latest.json \n"
	NormalizeMobileConfig(&cfg)
	if cfg.UpdateServerURL != "https://dl.example.com/mihomoturbo/latest.json" {
		t.Fatalf("unexpected normalized UpdateServerURL: %q", cfg.UpdateServerURL)
	}

	cloned := CloneMobileConfig(cfg)
	if cloned.UpdateServerURL != cfg.UpdateServerURL {
		t.Fatalf("expected CloneMobileConfig to preserve UpdateServerURL, got %q", cloned.UpdateServerURL)
	}

	raw, err := json.Marshal(cfg)
	if err != nil {
		t.Fatalf("marshal configured MobileConfig: %v", err)
	}
	if !strings.Contains(string(raw), `"updateServerUrl":"https://dl.example.com/mihomoturbo/latest.json"`) {
		t.Fatalf("expected updateServerUrl in JSON payload: %s", string(raw))
	}

	var decoded MobileConfig
	if err := json.Unmarshal(raw, &decoded); err != nil {
		t.Fatalf("unmarshal configured MobileConfig: %v", err)
	}
	NormalizeMobileConfig(&decoded)
	if decoded.UpdateServerURL != "https://dl.example.com/mihomoturbo/latest.json" {
		t.Fatalf("round-trip mismatch for UpdateServerURL: got %q", decoded.UpdateServerURL)
	}

	// Explicitly clearing via empty JSON string overrides a previously set URL
	if err := json.Unmarshal([]byte(`{"updateServerUrl":""}`), &decoded); err != nil {
		t.Fatalf("unmarshal cleared updateServerUrl: %v", err)
	}
	NormalizeMobileConfig(&decoded)
	if decoded.UpdateServerURL != "" {
		t.Fatalf("expected explicit empty updateServerUrl to clear value, got %q", decoded.UpdateServerURL)
	}

	// Legacy config.json without updateServerUrl unmarshals cleanly with empty default
	legacy := DefaultMobileConfig()
	if err := json.Unmarshal([]byte(`{"mode":"rule","mixedPort":7890,"themeMode":"dark"}`), &legacy); err != nil {
		t.Fatalf("unmarshal legacy config: %v", err)
	}
	NormalizeMobileConfig(&legacy)
	if legacy.UpdateServerURL != "" {
		t.Fatalf("expected legacy config without updateServerUrl to stay empty, got %q", legacy.UpdateServerURL)
	}
}

func TestApplyRealSpeedPeakUpwardOnly(t *testing.T) {
	rec := RealSpeedRecord{NodeID: "node-1", ProxyName: "香港 01"}
	next, improved := ApplyRealSpeedPeak(rec, 0.1, 0.1, "2026-12-02T00:00:00Z")
	if improved {
		t.Fatalf("expected below-threshold sample not to improve peak")
	}

	next, improved = ApplyRealSpeedPeak(next, 128.45, 24.3, "2026-12-02T00:01:00Z")
	if !improved || next.DownloadMbps != 128.45 || next.UploadMbps != 24.3 {
		t.Fatalf("expected first peak update, got improved=%v rec=%+v", improved, next)
	}

	// Lower sample must NOT overwrite high-water mark
	afterLower, improved2 := ApplyRealSpeedPeak(next, 80.0, 10.0, "2026-12-02T00:02:00Z")
	if improved2 || afterLower.DownloadMbps != 128.45 || afterLower.UploadMbps != 24.3 {
		t.Fatalf("expected high-water mark preserved, got improved=%v rec=%+v", improved2, afterLower)
	}

	// Higher upload alone should update upload peak while keeping download peak
	afterUp, improved3 := ApplyRealSpeedPeak(afterLower, 50.0, 40.5, "2026-12-02T00:03:00Z")
	if !improved3 || afterUp.DownloadMbps != 128.45 || afterUp.UploadMbps != 40.5 {
		t.Fatalf("expected upload peak updated, got improved=%v rec=%+v", improved3, afterUp)
	}
}

func TestCountryLabelsZeroEmojiAndVPNProtocols(t *testing.T) {
	codes := []string{"HK", "TW", "SG", "JP", "US", "KR", "GB", "DE", "NL", "FR", "CA", "AU", "CN"}
	for _, cc := range codes {
		zh := CountryNameZh(cc)
		if zh == "" {
			t.Fatalf("empty CountryNameZh for %s", cc)
		}
		for _, r := range zh {
			if r >= 0x1F000 || unicode.Is(unicode.So, r) {
				t.Fatalf("CountryNameZh(%s) = %q contains forbidden symbol/emoji", cc, zh)
			}
		}
	}
	if CountryPriority("HK") >= CountryPriority("US") {
		t.Fatalf("expected HK higher priority than US")
	}

	all := AllVPNProtocols()
	if len(all) != 8 {
		t.Fatalf("expected 8 VPN protocols, got %d", len(all))
	}
	for _, p := range all {
		if !IsValidVPNProtocol(p) {
			t.Fatalf("protocol %q should be valid", p)
		}
		if VPNProtocolDisplayName(p) == "" {
			t.Fatalf("empty display name for protocol %q", p)
		}
		r := DefaultVPNRoutingConfig(p)
		if !r.IncludeInVPNGroup {
			t.Fatalf("expected IncludeInVPNGroup=true by default for %q", p)
		}
	}
	if NormalizeVPNProtocol("wg") != VPNProtocolWireGuard {
		t.Fatalf("expected wg alias -> wireguard")
	}
	if NormalizeVPNProtocol("ovpn") != VPNProtocolOpenVPN {
		t.Fatalf("expected ovpn alias -> openvpn")
	}
	if NormalizeVPNProtocol("ts") != VPNProtocolTailscale {
		t.Fatalf("expected ts alias -> tailscale")
	}
}

func TestGroupStrategyValidationAndNormalization(t *testing.T) {
	valid := []string{
		GroupStrategySmart,
		GroupStrategyFineGrained,
		GroupStrategyOverseasOnly,
		GroupStrategyMinimal,
		GroupStrategySubscription,
	}
	for _, s := range valid {
		if !IsValidGroupStrategy(s) {
			t.Fatalf("expected strategy %q to be valid", s)
		}
		if got := NormalizeGroupStrategy(" " + strings.ToUpper(s) + " "); got != s {
			t.Fatalf("NormalizeGroupStrategy(%q) = %q, want %q", s, got, s)
		}
		cfg := DefaultMobileConfig()
		cfg.GroupStrategy = strings.ToUpper(s)
		NormalizeMobileConfig(&cfg)
		if cfg.GroupStrategy != s {
			t.Fatalf("NormalizeMobileConfig kept %q, want %q", cfg.GroupStrategy, s)
		}
	}

	for _, bad := range []string{"", "unknown", "url-test", "global"} {
		if IsValidGroupStrategy(bad) {
			t.Fatalf("expected strategy %q to be invalid", bad)
		}
		if got := NormalizeGroupStrategy(bad); got != GroupStrategySmart {
			t.Fatalf("NormalizeGroupStrategy(%q) = %q, want fallback %q", bad, got, GroupStrategySmart)
		}
	}
}
