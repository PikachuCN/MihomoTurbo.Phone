package model

import (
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

	dirty := MobileConfig{
		Mode:            "GLOBAL",
		PerAppMode:      "invalid",
		PerAppPackages:  []string{" com.example.a ", "", "com.example.a", "com.example.b"},
		MixedPort:       99999,
		GroupStrategy:   "unknown",
		MemoryLimitMB:   10,
		ThemeMode:       "neon",
		LogLevel:        "VERBOSE",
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

	dirty.MemoryLimitMB = 2048
	NormalizeMobileConfig(&dirty)
	if dirty.MemoryLimitMB != 512 {
		t.Fatalf("expected MemoryLimitMB clamped to 512, got %d", dirty.MemoryLimitMB)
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
