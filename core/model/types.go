package model

import (
	"math"
	"strings"
)

const (
	// DefaultMixedPort is the default local HTTP+SOCKS5 mixed inbound port.
	DefaultMixedPort = 7890
	// DefaultMemoryLimitMB is the default mobile Go soft memory limit in MiB.
	DefaultMemoryLimitMB = 64
	// MinMemoryLimitMB is the minimum configurable mobile soft memory limit in MiB.
	MinMemoryLimitMB = 32
	// MaxMemoryLimitMB is the maximum configurable mobile soft memory limit in MiB.
	MaxMemoryLimitMB = 512

	// RealSpeedMinValidMbps is the minimum sustained 2-second throughput (Mbps) required
	// before recording a passive real-usage peak speed on a proxy node.
	RealSpeedMinValidMbps = 2.0
	// RealSpeedMinAbsoluteGainMbps is the minimum absolute increase (Mbps) over the current
	// recorded speed before refreshing upward.
	RealSpeedMinAbsoluteGainMbps = 2.0
	// RealSpeedMinRelativeGainRatio is the minimum relative gain (5%) over the current
	// recorded speed before refreshing upward.
	RealSpeedMinRelativeGainRatio = 0.05

	// DefaultSkinID is the default built-in optical skin identifier.
	DefaultSkinID = "default"
	// DefaultSurfaceMaterial is the default surface material mode for optical skins.
	DefaultSurfaceMaterial = "glass"
	// DefaultGlassPreset is the default optical glass preset identifier.
	DefaultGlassPreset = "balanced"
	// DefaultScrimOpacity is the default eye-care scrim opacity percentage (0..85).
	DefaultScrimOpacity = 34
	// DefaultGlassTransparency is the default card glass transparency percentage (0..100).
	DefaultGlassTransparency = 52
	// DefaultCardRadiusDp is the default card corner radius in dp (8..20).
	DefaultCardRadiusDp = 12
	// MinCardRadiusDp is the minimum configurable card corner radius in dp.
	MinCardRadiusDp = 8
	// MaxCardRadiusDp is the maximum configurable card corner radius in dp.
	MaxCardRadiusDp = 20
	// MaxScrimOpacity is the maximum configurable eye-care scrim opacity percentage.
	MaxScrimOpacity = 85
	// MaxGlassTransparency is the maximum configurable card glass transparency percentage.
	MaxGlassTransparency = 100

	// GroupStrategySmart routes scenario & common overseas domains via proxy,
	// domestic domains and CN IPs direct, and falls back to manual proxy selection.
	GroupStrategySmart = "smart"
	// GroupStrategyFineGrained expands scenario groups (dev/google, social, apple/microsoft, domestic, fallback).
	GroupStrategyFineGrained = "fine_grained"
	// GroupStrategyOverseasOnly proxies AI, streaming, and curated overseas domains while defaulting everything else to DIRECT.
	GroupStrategyOverseasOnly = "overseas_only"
	// GroupStrategyMinimal exposes only primary + regional groups while still bypassing CN domains and CN IPs.
	GroupStrategyMinimal = "minimal"
	// GroupStrategySubscription preserves proxy-groups and offline-safe rules extracted from a YAML subscription template.
	GroupStrategySubscription = "subscription"
)

// IsValidGroupStrategy reports whether raw matches one of the 5 supported group strategy identifiers.
func IsValidGroupStrategy(raw string) bool {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case GroupStrategySmart,
		GroupStrategyFineGrained,
		GroupStrategyOverseasOnly,
		GroupStrategyMinimal,
		GroupStrategySubscription:
		return true
	default:
		return false
	}
}

// NormalizeGroupStrategy standardizes a group strategy identifier, falling back to GroupStrategySmart.
func NormalizeGroupStrategy(raw string) string {
	norm := strings.ToLower(strings.TrimSpace(raw))
	if IsValidGroupStrategy(norm) {
		return norm
	}
	return GroupStrategySmart
}

// MobileAppearanceConfig holds persistent optical skin, surface material, and radius settings.
type MobileAppearanceConfig struct {
	ActiveSkinID      string `json:"activeSkinId"`      // "default", "aurora-glass", "amber-mist", "emerald-depth"
	SurfaceMaterial   string `json:"surfaceMaterial"`   // "glass", "mica", "solid"
	GlassPreset       string `json:"glassPreset"`       // "clear", "balanced", "frosted", "custom"
	ScrimOpacity      int    `json:"scrimOpacity"`      // 0..85 (%)
	GlassTransparency int    `json:"glassTransparency"` // 0..100 (%)
	CardRadiusDp      int    `json:"cardRadiusDp"`      // 8..20 (dp), default 12
}

// DefaultMobileAppearance returns the default optical skin and material appearance settings.
func DefaultMobileAppearance() MobileAppearanceConfig {
	return MobileAppearanceConfig{
		ActiveSkinID:      DefaultSkinID,
		SurfaceMaterial:   DefaultSurfaceMaterial,
		GlassPreset:       DefaultGlassPreset,
		ScrimOpacity:      DefaultScrimOpacity,
		GlassTransparency: DefaultGlassTransparency,
		CardRadiusDp:      DefaultCardRadiusDp,
	}
}

// NormalizeMobileAppearance validates and clamps appearance fields in place.
// When all fields are zero (migrating from a legacy config.json without appearance),
// it populates defaults while preserving explicit 0 slider values on configured records.
func NormalizeMobileAppearance(a *MobileAppearanceConfig) {
	if a == nil {
		return
	}
	if strings.TrimSpace(a.ActiveSkinID) == "" &&
		strings.TrimSpace(a.SurfaceMaterial) == "" &&
		strings.TrimSpace(a.GlassPreset) == "" &&
		a.ScrimOpacity == 0 &&
		a.GlassTransparency == 0 &&
		a.CardRadiusDp == 0 {
		*a = DefaultMobileAppearance()
		return
	}

	switch strings.ToLower(strings.TrimSpace(a.ActiveSkinID)) {
	case "default", "aurora-glass", "amber-mist", "emerald-depth":
		a.ActiveSkinID = strings.ToLower(strings.TrimSpace(a.ActiveSkinID))
	default:
		a.ActiveSkinID = DefaultSkinID
	}

	switch strings.ToLower(strings.TrimSpace(a.SurfaceMaterial)) {
	case "glass", "mica", "solid":
		a.SurfaceMaterial = strings.ToLower(strings.TrimSpace(a.SurfaceMaterial))
	default:
		a.SurfaceMaterial = DefaultSurfaceMaterial
	}

	switch strings.ToLower(strings.TrimSpace(a.GlassPreset)) {
	case "clear", "balanced", "frosted", "custom":
		a.GlassPreset = strings.ToLower(strings.TrimSpace(a.GlassPreset))
	default:
		a.GlassPreset = DefaultGlassPreset
	}

	if a.ScrimOpacity < 0 {
		a.ScrimOpacity = 0
	} else if a.ScrimOpacity > MaxScrimOpacity {
		a.ScrimOpacity = MaxScrimOpacity
	}

	if a.GlassTransparency < 0 {
		a.GlassTransparency = 0
	} else if a.GlassTransparency > MaxGlassTransparency {
		a.GlassTransparency = MaxGlassTransparency
	}

	if a.CardRadiusDp < MinCardRadiusDp {
		a.CardRadiusDp = MinCardRadiusDp
	} else if a.CardRadiusDp > MaxCardRadiusDp {
		a.CardRadiusDp = MaxCardRadiusDp
	}
}

// MobileConfig holds persistent user configuration for MihomoTurbo Phone (Android).
type MobileConfig struct {
	Mode                  string                 `json:"mode"`                            // "rule", "global", "direct"
	TunEnabled            bool                   `json:"tunEnabled"`                      // default true on mobile (VpnService TUN)
	PerAppMode            string                 `json:"perAppMode"`                      // "all", "allow", "disallow"
	PerAppPackages        []string               `json:"perAppPackages"`                  // Android package names for allow/disallow
	AllowLan              bool                   `json:"allowLan"`                        // expose mixedPort to LAN / hotspot
	BypassLan             bool                   `json:"bypassLan"`                       // bypass private LAN CIDRs
	MixedPort             int                    `json:"mixedPort"`                       // default 7890
	IPv6                  bool                   `json:"ipv6"`                            // default false
	LogLevel              string                 `json:"logLevel"`                        // "silent", "error", "warning", "info", "debug"
	GroupStrategy         string                 `json:"groupStrategy"`                   // "smart" (default), "fine_grained", "overseas_only", "minimal", "subscription"
	GroupTemplateSourceID string                 `json:"groupTemplateSourceId,omitempty"` // optional preferred subscription template ID
	RecordRealSpeedPeak   bool                   `json:"recordRealSpeedPeak"`             // default true
	LowMemoryMode         bool                   `json:"lowMemoryMode"`                   // default true
	MemoryLimitMB         int                    `json:"memoryLimitMb"`                   // default 64 (mobile tuned 32..512)
	ThemeMode             string                 `json:"themeMode"`                       // "system", "light", "dark"
	Appearance            MobileAppearanceConfig `json:"appearance"`                      // built-in optical skin & material settings
	UpdateServerURL       string                 `json:"updateServerUrl,omitempty"`       // user-configured online update server URL (empty by default)
	SelectedNodes         map[string]string      `json:"selectedNodes"`                   // group name -> selected proxy name
}

// DefaultMobileConfig returns sensible mobile defaults for MihomoTurbo Phone.
func DefaultMobileConfig() MobileConfig {
	return MobileConfig{
		Mode:                "rule",
		TunEnabled:          true,
		PerAppMode:          "all",
		PerAppPackages:      []string{},
		AllowLan:            false,
		BypassLan:           true,
		MixedPort:           DefaultMixedPort,
		IPv6:                false,
		LogLevel:            "info",
		GroupStrategy:       GroupStrategySmart,
		RecordRealSpeedPeak: true,
		LowMemoryMode:       true,
		MemoryLimitMB:       DefaultMemoryLimitMB,
		ThemeMode:           "system",
		Appearance:          DefaultMobileAppearance(),
		UpdateServerURL:     "",
		SelectedNodes:       map[string]string{},
	}
}

// NormalizeMobileConfig validates and clamps fields of cfg in place.
func NormalizeMobileConfig(cfg *MobileConfig) {
	if cfg == nil {
		return
	}
	switch strings.ToLower(strings.TrimSpace(cfg.Mode)) {
	case "global":
		cfg.Mode = "global"
	case "direct":
		cfg.Mode = "direct"
	default:
		cfg.Mode = "rule"
	}

	switch strings.ToLower(strings.TrimSpace(cfg.PerAppMode)) {
	case "allow", "whitelist":
		cfg.PerAppMode = "allow"
	case "disallow", "blacklist":
		cfg.PerAppMode = "disallow"
	default:
		cfg.PerAppMode = "all"
	}

	if cfg.PerAppPackages == nil {
		cfg.PerAppPackages = []string{}
	} else {
		seen := make(map[string]struct{}, len(cfg.PerAppPackages))
		cleaned := make([]string, 0, len(cfg.PerAppPackages))
		for _, pkg := range cfg.PerAppPackages {
			pkg = strings.TrimSpace(pkg)
			if pkg == "" {
				continue
			}
			if _, dup := seen[pkg]; !dup {
				seen[pkg] = struct{}{}
				cleaned = append(cleaned, pkg)
			}
		}
		cfg.PerAppPackages = cleaned
	}

	if cfg.MixedPort <= 0 || cfg.MixedPort > 65535 {
		cfg.MixedPort = DefaultMixedPort
	}

	switch strings.ToLower(strings.TrimSpace(cfg.LogLevel)) {
	case "silent", "error", "warning", "info", "debug":
		cfg.LogLevel = strings.ToLower(strings.TrimSpace(cfg.LogLevel))
	case "warn":
		cfg.LogLevel = "warning"
	default:
		cfg.LogLevel = "info"
	}

	cfg.GroupStrategy = NormalizeGroupStrategy(cfg.GroupStrategy)
	cfg.GroupTemplateSourceID = strings.TrimSpace(cfg.GroupTemplateSourceID)

	if cfg.MemoryLimitMB <= 0 {
		cfg.MemoryLimitMB = DefaultMemoryLimitMB
	} else if cfg.MemoryLimitMB < MinMemoryLimitMB {
		cfg.MemoryLimitMB = MinMemoryLimitMB
	} else if cfg.MemoryLimitMB > MaxMemoryLimitMB {
		cfg.MemoryLimitMB = MaxMemoryLimitMB
	}

	switch strings.ToLower(strings.TrimSpace(cfg.ThemeMode)) {
	case "light":
		cfg.ThemeMode = "light"
	case "dark":
		cfg.ThemeMode = "dark"
	default:
		cfg.ThemeMode = "system"
	}

	NormalizeMobileAppearance(&cfg.Appearance)
	cfg.UpdateServerURL = strings.TrimSpace(cfg.UpdateServerURL)

	if cfg.SelectedNodes == nil {
		cfg.SelectedNodes = map[string]string{}
	} else {
		cleanSel := make(map[string]string, len(cfg.SelectedNodes))
		for k, v := range cfg.SelectedNodes {
			gk := strings.TrimSpace(k)
			pv := strings.TrimSpace(v)
			if gk != "" && pv != "" {
				cleanSel[gk] = pv
			}
		}
		cfg.SelectedNodes = cleanSel
	}
}

// CloneMobileConfig returns an independent deep copy of cfg.
func CloneMobileConfig(cfg MobileConfig) MobileConfig {
	cp := cfg
	if cfg.PerAppPackages != nil {
		cp.PerAppPackages = append([]string(nil), cfg.PerAppPackages...)
	} else {
		cp.PerAppPackages = []string{}
	}
	if cfg.SelectedNodes != nil {
		cp.SelectedNodes = make(map[string]string, len(cfg.SelectedNodes))
		for k, v := range cfg.SelectedNodes {
			cp.SelectedNodes[k] = v
		}
	} else {
		cp.SelectedNodes = map[string]string{}
	}
	return cp
}

// SubscriptionSource represents an imported proxy subscription (URL, text, or local file).
type SubscriptionSource struct {
	ID           string `json:"id"`
	Name         string `json:"name"`
	Type         string `json:"type"` // "url", "text", "file"
	URL          string `json:"url,omitempty"`
	FilePath     string `json:"filePath,omitempty"`
	RawContent   string `json:"rawContent,omitempty"`
	UserAgent    string `json:"userAgent,omitempty"`
	Enabled      bool   `json:"enabled"`
	RawNodeCount int    `json:"rawNodeCount"`
	NodeCount    int    `json:"nodeCount"`
	HasTemplate  bool   `json:"hasTemplate"`
	LastUpdated  string `json:"lastUpdated,omitempty"`
	LastError    string `json:"lastError,omitempty"`
}

// ProxyNode represents a single deduplicated proxy node ready for Mihomo compilation.
type ProxyNode struct {
	ID           string         `json:"id"`
	Fingerprint  string         `json:"fingerprint"`
	Name         string         `json:"name"`
	OriginalName string         `json:"originalName,omitempty"`
	SourceID     string         `json:"sourceId,omitempty"`
	SourceName   string         `json:"sourceName,omitempty"`
	Type         string         `json:"type"`
	Server       string         `json:"server"`
	Port         int            `json:"port"`
	SupportUDP   bool           `json:"supportUdp"`
	NameCountry  string         `json:"nameCountry,omitempty"`
	CountryName  string         `json:"countryName,omitempty"`
	DialerProxy  string         `json:"dialerProxy,omitempty"`
	Disabled     bool           `json:"disabled,omitempty"`
	RawConfig    map[string]any `json:"rawConfig,omitempty"`
}

// SubscriptionProxyGroup preserves one proxy-group definition extracted from a Clash/Mihomo YAML subscription.
type SubscriptionProxyGroup struct {
	Name                string   `json:"name" yaml:"name"`
	Type                string   `json:"type" yaml:"type"`
	Proxies             []string `json:"proxies,omitempty" yaml:"proxies,omitempty"`
	Use                 []string `json:"use,omitempty" yaml:"use,omitempty"`
	Filter              string   `json:"filter,omitempty" yaml:"filter,omitempty"`
	ExcludeFilter       string   `json:"excludeFilter,omitempty" yaml:"exclude-filter,omitempty"`
	IncludeAll          bool     `json:"includeAll,omitempty" yaml:"include-all,omitempty"`
	IncludeAllProxies   bool     `json:"includeAllProxies,omitempty" yaml:"include-all-proxies,omitempty"`
	IncludeAllProviders bool     `json:"includeAllProviders,omitempty" yaml:"include-all-providers,omitempty"`
	URL                 string   `json:"url,omitempty" yaml:"url,omitempty"`
	Interval            int      `json:"interval,omitempty" yaml:"interval,omitempty"`
	Tolerance           int      `json:"tolerance,omitempty" yaml:"tolerance,omitempty"`
	Strategy            string   `json:"strategy,omitempty" yaml:"strategy,omitempty"`
	Hidden              bool     `json:"hidden,omitempty" yaml:"hidden,omitempty"`
}

// SubscriptionTemplate stores cached proxy-groups and rules extracted from a single subscription source.
type SubscriptionTemplate struct {
	SourceID    string                   `json:"sourceId"`
	SourceName  string                   `json:"sourceName"`
	ProxyGroups []SubscriptionProxyGroup `json:"proxyGroups"`
	Rules       []string                 `json:"rules,omitempty"`
	UpdatedAt   string                   `json:"updatedAt,omitempty"`
}

// SubscriptionTemplateSummary summarizes cached proxy-groups and rules extracted from a YAML subscription.
type SubscriptionTemplateSummary struct {
	SourceID   string   `json:"sourceId"`
	SourceName string   `json:"sourceName"`
	GroupCount int      `json:"groupCount"`
	RuleCount  int      `json:"ruleCount"`
	GroupNames []string `json:"groupNames"`
	UpdatedAt  string   `json:"updatedAt,omitempty"`
}

// RealSpeedRecord persists passive 2-second sustained real-usage peak speed observed for one proxy node.
type RealSpeedRecord struct {
	NodeID       string  `json:"nodeId"`
	ProxyName    string  `json:"proxyName"`
	DownloadMbps float64 `json:"downloadMbps"`
	UploadMbps   float64 `json:"uploadMbps"`
	ObservedAt   string  `json:"observedAt,omitempty"`
}

// ApplyRealSpeedPeak updates cur upward when observed download or upload exceeds the threshold.
// Returns the updated record and whether either direction improved.
func ApplyRealSpeedPeak(cur RealSpeedRecord, dlMbps, ulMbps float64, at string) (RealSpeedRecord, bool) {
	dl := sanitizeSpeedMbps(dlMbps)
	ul := sanitizeSpeedMbps(ulMbps)

	dlUp := shouldRefreshRealPeak(cur.DownloadMbps, dl)
	ulUp := shouldRefreshRealPeak(cur.UploadMbps, ul)
	if !dlUp && !ulUp {
		return cur, false
	}
	next := cur
	if dlUp {
		next.DownloadMbps = dl
	}
	if ulUp {
		next.UploadMbps = ul
	}
	if trimmedAt := strings.TrimSpace(at); trimmedAt != "" {
		next.ObservedAt = trimmedAt
	}
	return next, true
}

func shouldRefreshRealPeak(current, observed float64) bool {
	if observed < RealSpeedMinValidMbps {
		return false
	}
	if current <= 0 {
		return true
	}
	return observed >= current+RealSpeedMinAbsoluteGainMbps &&
		observed >= current*(1.0+RealSpeedMinRelativeGainRatio)
}

func sanitizeSpeedMbps(v float64) float64 {
	if math.IsNaN(v) || math.IsInf(v, 0) || v <= 0 {
		return 0
	}
	return math.Round(v*100) / 100
}

// MemoryStats reports Go runtime and OS process memory usage alongside low-memory tuning state.
type MemoryStats struct {
	ProcessRSSBytes    uint64 `json:"processRssBytes"`
	ProcessPSSBytes    uint64 `json:"processPssBytes,omitempty"`
	GoRuntimeBytes     uint64 `json:"goRuntimeBytes,omitempty"`
	GoHeapAllocBytes   uint64 `json:"goHeapAllocBytes"`
	GoHeapInuseBytes   uint64 `json:"goHeapInuseBytes"`
	GoHeapSysBytes     uint64 `json:"goHeapSysBytes"`
	GoSysBytes         uint64 `json:"goSysBytes"`
	Goroutines         int    `json:"goroutines"`
	GCPercent          int    `json:"gcPercent"`
	MemoryLimitMB      int    `json:"memoryLimitMb"`
	LowMemoryMode      bool   `json:"lowMemoryMode"`
	LastTrimmedAt      string `json:"lastTrimmedAt,omitempty"`
	LastTrimReason     string `json:"lastTrimReason,omitempty"`
	FreedBytesEstimate uint64 `json:"freedBytesEstimate,omitempty"`
}

// ProxyRuntimeStatus describes the live status of the embedded Mihomo proxy core on Android.
type ProxyRuntimeStatus struct {
	Running             bool        `json:"running"`
	Starting            bool        `json:"starting"`
	Mode                string      `json:"mode"`                         // "rule", "global", "direct"
	ConfigSourceActive  string      `json:"configSourceActive,omitempty"` // "all_nodes", "vpn_only", ""
	GroupStrategyActive string      `json:"groupStrategyActive,omitempty"`
	GroupTemplateName   string      `json:"groupTemplateName,omitempty"`
	ActiveProfileLabel  string      `json:"activeProfileLabel,omitempty"`
	MixedPort           int         `json:"mixedPort"`
	AllowLan            bool        `json:"allowLan"`
	TunActive           bool        `json:"tunActive"`
	StartedAt           string      `json:"startedAt,omitempty"`
	UptimeSec           int64       `json:"uptimeSec"`
	ActiveGroup         string      `json:"activeGroup,omitempty"`
	SelectedNode        string      `json:"selectedNode,omitempty"`
	ProxyCount          int         `json:"proxyCount"`
	GroupCount          int         `json:"groupCount"`
	VPNCount            int         `json:"vpnCount"`
	VPNRuleCount        int         `json:"vpnRuleCount"`
	ActiveConnections   int         `json:"activeConnections"`
	LastError           string      `json:"lastError,omitempty"`
	MemoryStats         MemoryStats `json:"memoryStats"`
}

// ProxyTrafficSample captures one 1-second bandwidth, connection, and memory telemetry sample.
type ProxyTrafficSample struct {
	Timestamp         string `json:"timestamp"`
	UpBps             int64  `json:"upBps"`
	DownBps           int64  `json:"downBps"`
	UpTotal           int64  `json:"upTotal"`
	DownTotal         int64  `json:"downTotal"`
	ActiveConnections int    `json:"activeConnections"`
	MemoryRSSBytes    uint64 `json:"memoryRssBytes"`
	MemoryGoBytes     uint64 `json:"memoryGoBytes,omitempty"`
	MemoryPSSBytes    uint64 `json:"memoryPssBytes,omitempty"`
}

// ProxyItemView describes a selectable proxy node, VPN outbound, nested group, or builtin target.
type ProxyItemView struct {
	Name                 string  `json:"name"`
	DisplayName          string  `json:"displayName"`
	Type                 string  `json:"type"`
	ShortProtocol        string  `json:"shortProtocol"`
	Kind                 string  `json:"kind"` // "direct", "vpn", "group", "builtin"
	NodeID               string  `json:"nodeId,omitempty"`
	CountryCode          string  `json:"countryCode,omitempty"`
	CountryName          string  `json:"countryName,omitempty"`
	SupportUDP           bool    `json:"supportUdp"`
	Alive                bool    `json:"alive"`
	DelayMs              int     `json:"delayMs"` // >0 measured RTT, 0 untested, <0 timeout/error
	DownloadMbps         float64 `json:"downloadMbps,omitempty"`
	UploadMbps           float64 `json:"uploadMbps,omitempty"`
	RealPeakDownloadMbps float64 `json:"realPeakDownloadMbps,omitempty"`
	RealPeakUploadMbps   float64 `json:"realPeakUploadMbps,omitempty"`
	RealPeakAt           string  `json:"realPeakAt,omitempty"`
	Selected             bool    `json:"selected"`
}

// ProxyGroupView represents one proxy group exposed to the Android Compose UI.
type ProxyGroupView struct {
	Name    string          `json:"name"`
	Type    string          `json:"type"` // "Selector", "URLTest", "Fallback", "LoadBalance"
	Now     string          `json:"now"`
	All     []string        `json:"all"`
	Items   []ProxyItemView `json:"items"`
	Hidden  bool            `json:"hidden,omitempty"`
	IconKey string          `json:"iconKey,omitempty"` // semantic icon identifier (zero emojis)
}

// ProxyDelayResult reports the measured HTTP/URL-test RTT for a single proxy in the active runtime.
type ProxyDelayResult struct {
	Name    string `json:"name"`
	Alive   bool   `json:"alive"`
	DelayMs int    `json:"delayMs"`
	Error   string `json:"error,omitempty"`
}

// ProxyConnectionItem describes a single active connection tracked by Mihomo's statistic manager.
type ProxyConnectionItem struct {
	ID          string   `json:"id"`
	Host        string   `json:"host"`
	DstIP       string   `json:"dstIp,omitempty"`
	DstPort     string   `json:"dstPort,omitempty"`
	SrcIP       string   `json:"srcIp,omitempty"`
	SrcPort     string   `json:"srcPort,omitempty"`
	Network     string   `json:"network"` // "tcp", "udp"
	Type        string   `json:"type"`    // "HTTP", "Socks5", "TUN", "Inner"
	Process     string   `json:"process,omitempty"`
	Rule        string   `json:"rule,omitempty"`
	RulePayload string   `json:"rulePayload,omitempty"`
	Chains      []string `json:"chains"`
	Upload      int64    `json:"upload"`
	Download    int64    `json:"download"`
	Start       string   `json:"start"`
}

// ProxyConnectionsSnapshot holds a point-in-time list of active proxy connections and byte counters.
type ProxyConnectionsSnapshot struct {
	DownloadTotal int64                 `json:"downloadTotal"`
	UploadTotal   int64                 `json:"uploadTotal"`
	ActiveCount   int                   `json:"activeCount"`
	MemoryBytes   uint64                `json:"memoryBytes"`
	Connections   []ProxyConnectionItem `json:"connections"`
	Timestamp     string                `json:"timestamp"`
}

// ProxyLogEntry represents a single log record emitted by the embedded Mihomo core.
type ProxyLogEntry struct {
	ID        int64  `json:"id"`
	Timestamp string `json:"timestamp"`
	Level     string `json:"level"` // "debug", "info", "warning", "error"
	Payload   string `json:"payload"`
}

// ProxyLogBatch wraps one or more Mihomo core log entries pushed in a throttled callback batch.
type ProxyLogBatch struct {
	Entries []ProxyLogEntry `json:"entries"`
}

// GeoDBStatus describes the local offline Country.mmdb database state inside Mihomo HomeDir.
type GeoDBStatus struct {
	Ready     bool   `json:"ready"`
	Path      string `json:"path,omitempty"`
	SizeBytes int64  `json:"sizeBytes"`
	UpdatedAt string `json:"updatedAt,omitempty"`
	IsFullDB  bool   `json:"isFullDb"` // true when >= 1 MiB full DB, false when lightweight CN+Private DB
	Message   string `json:"message"`
}

// DisplayProtocol converts raw Mihomo proxy type identifiers into clean display strings.
func DisplayProtocol(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "ss", "shadowsocks":
		return "Shadowsocks"
	case "ssr", "shadowsocksr":
		return "ShadowsocksR"
	case "vmess":
		return "VMess"
	case "vless":
		return "VLESS"
	case "trojan":
		return "Trojan"
	case "hysteria":
		return "Hysteria"
	case "hysteria2", "hy2":
		return "Hysteria2"
	case "tuic":
		return "TUIC"
	case "wireguard", "wg":
		return "WireGuard"
	case "anytls":
		return "AnyTLS"
	case "mieru":
		return "Mieru"
	case "snell":
		return "Snell"
	case "http":
		return "HTTP"
	case "socks5", "socks":
		return "SOCKS5"
	case "ssh":
		return "SSH"
	case "tailscale":
		return "Tailscale"
	case "easytier":
		return "EasyTier"
	case "zerotier":
		return "ZeroTier"
	case "openvpn":
		return "OpenVPN"
	case "masque":
		return "MASQUE"
	case "trusttunnel":
		return "TrustTunnel"
	case "":
		return "UNKNOWN"
	default:
		return strings.ToUpper(strings.TrimSpace(raw))
	}
}

// ShortProtocolTag returns a compact zero-emoji uppercase badge label for proxy rows.
func ShortProtocolTag(raw string) string {
	switch strings.ToUpper(strings.TrimSpace(raw)) {
	case "HYSTERIA2", "HY2":
		return "HY2"
	case "HYSTERIA", "HY":
		return "HY"
	case "SHADOWSOCKS", "SS":
		return "SS"
	case "SHADOWSOCKSR", "SSR":
		return "SSR"
	case "WIREGUARD", "WG":
		return "WG"
	case "SELECTOR", "SELECT":
		return "策略组"
	case "URLTEST", "URL-TEST":
		return "自动"
	case "FALLBACK":
		return "容灾"
	case "LOADBALANCE", "LOAD-BALANCE":
		return "均衡"
	case "DIRECT":
		return "直连"
	case "REJECT", "REJECT-DROP":
		return "拦截"
	case "TAILSCALE":
		return "Tailscale"
	case "EASYTIER":
		return "EasyTier"
	case "ZEROTIER":
		return "ZeroTier"
	case "OPENVPN":
		return "OpenVPN"
	case "MASQUE":
		return "MASQUE"
	case "TRUSTTUNNEL":
		return "TrustTunnel"
	default:
		return strings.ToUpper(strings.TrimSpace(raw))
	}
}

type countryMeta struct {
	Code     string
	Name     string
	Priority int
}

var knownCountries = map[string]countryMeta{
	"HK": {Code: "HK", Name: "香港", Priority: 1},
	"TW": {Code: "TW", Name: "台湾", Priority: 2},
	"JP": {Code: "JP", Name: "日本", Priority: 3},
	"SG": {Code: "SG", Name: "新加坡", Priority: 4},
	"US": {Code: "US", Name: "美国", Priority: 5},
	"KR": {Code: "KR", Name: "韩国", Priority: 6},
	"GB": {Code: "GB", Name: "英国", Priority: 7},
	"DE": {Code: "DE", Name: "德国", Priority: 8},
	"FR": {Code: "FR", Name: "法国", Priority: 9},
	"NL": {Code: "NL", Name: "荷兰", Priority: 10},
	"CA": {Code: "CA", Name: "加拿大", Priority: 11},
	"AU": {Code: "AU", Name: "澳大利亚", Priority: 12},
	"MO": {Code: "MO", Name: "澳门", Priority: 13},
	"MY": {Code: "MY", Name: "马来西亚", Priority: 14},
	"TH": {Code: "TH", Name: "泰国", Priority: 15},
	"VN": {Code: "VN", Name: "越南", Priority: 16},
	"PH": {Code: "PH", Name: "菲律宾", Priority: 17},
	"ID": {Code: "ID", Name: "印度尼西亚", Priority: 18},
	"IN": {Code: "IN", Name: "印度", Priority: 19},
	"CH": {Code: "CH", Name: "瑞士", Priority: 20},
	"SE": {Code: "SE", Name: "瑞典", Priority: 21},
	"FI": {Code: "FI", Name: "芬兰", Priority: 22},
	"NO": {Code: "NO", Name: "挪威", Priority: 23},
	"IE": {Code: "IE", Name: "爱尔兰", Priority: 24},
	"IT": {Code: "IT", Name: "意大利", Priority: 25},
	"ES": {Code: "ES", Name: "西班牙", Priority: 26},
	"PT": {Code: "PT", Name: "葡萄牙", Priority: 27},
	"PL": {Code: "PL", Name: "波兰", Priority: 28},
	"AT": {Code: "AT", Name: "奥地利", Priority: 29},
	"BE": {Code: "BE", Name: "比利时", Priority: 30},
	"CZ": {Code: "CZ", Name: "捷克", Priority: 31},
	"HU": {Code: "HU", Name: "匈牙利", Priority: 32},
	"RO": {Code: "RO", Name: "罗马尼亚", Priority: 33},
	"DK": {Code: "DK", Name: "丹麦", Priority: 34},
	"TR": {Code: "TR", Name: "土耳其", Priority: 35},
	"RU": {Code: "RU", Name: "俄罗斯", Priority: 36},
	"UA": {Code: "UA", Name: "乌克兰", Priority: 37},
	"AE": {Code: "AE", Name: "阿联酋", Priority: 38},
	"IL": {Code: "IL", Name: "以色列", Priority: 39},
	"SA": {Code: "SA", Name: "沙特阿拉伯", Priority: 40},
	"NZ": {Code: "NZ", Name: "新西兰", Priority: 41},
	"MX": {Code: "MX", Name: "墨西哥", Priority: 42},
	"BR": {Code: "BR", Name: "巴西", Priority: 43},
	"AR": {Code: "AR", Name: "阿根廷", Priority: 44},
	"CL": {Code: "CL", Name: "智利", Priority: 45},
	"CO": {Code: "CO", Name: "哥伦比亚", Priority: 46},
	"ZA": {Code: "ZA", Name: "南非", Priority: 47},
	"NG": {Code: "NG", Name: "尼日利亚", Priority: 48},
	"EG": {Code: "EG", Name: "埃及", Priority: 49},
	"LU": {Code: "LU", Name: "卢森堡", Priority: 50},
	"IS": {Code: "IS", Name: "冰岛", Priority: 51},
	"GR": {Code: "GR", Name: "希腊", Priority: 52},
	"BG": {Code: "BG", Name: "保加利亚", Priority: 53},
	"EE": {Code: "EE", Name: "爱沙尼亚", Priority: 54},
	"LV": {Code: "LV", Name: "拉脱维亚", Priority: 55},
	"LT": {Code: "LT", Name: "立陶宛", Priority: 56},
	"SK": {Code: "SK", Name: "斯洛伐克", Priority: 57},
	"SI": {Code: "SI", Name: "斯洛文尼亚", Priority: 58},
	"HR": {Code: "HR", Name: "克罗地亚", Priority: 59},
	"RS": {Code: "RS", Name: "塞尔维亚", Priority: 60},
	"KZ": {Code: "KZ", Name: "哈萨克斯坦", Priority: 61},
	"KH": {Code: "KH", Name: "柬埔寨", Priority: 62},
	"PK": {Code: "PK", Name: "巴基斯坦", Priority: 63},
	"AQ": {Code: "AQ", Name: "南极洲", Priority: 80},
	"CN": {Code: "CN", Name: "中国", Priority: 90},
}

// NormalizeCountryCode standardizes ISO country codes and collapses unknown placeholders to "".
func NormalizeCountryCode(code string) string {
	c := strings.ToUpper(strings.TrimSpace(code))
	switch c {
	case "", "UN", "UNKNOWN", "ZZ", "XX", "PRIVATE", "LAN", "--", "N/A":
		return ""
	case "UK":
		return "GB"
	default:
		return c
	}
}

// CountryNameZh returns the concise zero-emoji Chinese country name for an ISO country code.
func CountryNameZh(code string) string {
	c := NormalizeCountryCode(code)
	if c == "" {
		return "其他地区"
	}
	if meta, ok := knownCountries[c]; ok {
		return meta.Name
	}
	return c
}

// CountryPriority returns the display/sorting priority rank for an ISO country code.
func CountryPriority(code string) int {
	c := NormalizeCountryCode(code)
	if meta, ok := knownCountries[c]; ok {
		return meta.Priority
	}
	return 100
}
