package proxycore

import (
	"bytes"
	"errors"
	"fmt"
	"net/netip"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"
	"unicode"
	"unicode/utf8"

	"github.com/metacubex/mihomo/constant"
	mihomorules "github.com/metacubex/mihomo/rules"
	"gopkg.in/yaml.v3"

	"mihomoturbo-phone/core/model"
	"mihomoturbo-phone/core/subscription"
	"mihomoturbo-phone/core/vpn"
)

const (
	// GroupNameMain is the primary manual select proxy group.
	GroupNameMain = "节点选择"
	// GroupNameVPN is the dedicated manual select group for VPN Center outbounds.
	GroupNameVPN = "VPN 出口"
	// GroupNameAI is the dedicated manual select group for AI platforms.
	GroupNameAI = "AI 专用"
	// GroupNameStreaming is the dedicated manual select group for streaming services.
	GroupNameStreaming = "流媒体解锁"
	// GroupNameDevGoogle is the dedicated manual select group for international dev tools and Google services.
	GroupNameDevGoogle = "国际开发与谷歌"
	// GroupNameSocial is the dedicated manual select group for overseas social and messaging platforms.
	GroupNameSocial = "海外社交"
	// GroupNameAppleMicrosoft is the dedicated manual select group for Apple and Microsoft cloud services.
	GroupNameAppleMicrosoft = "苹果与微软"
	// GroupNameDomestic is the dedicated manual select group for domestic CN websites and IPs.
	GroupNameDomestic = "国内直连"
	// GroupNameFallback is the dedicated manual select group for final MATCH catch-all traffic.
	GroupNameFallback = "漏网之鱼"
	// DefaultHomeDir is the default isolated runtime home directory for embedded Mihomo.
	DefaultHomeDir = "./data/mihomo"
	// DefaultTestURL is the default lightweight HTTP 204 endpoint for proxy RTT checks.
	DefaultTestURL = "https://www.gstatic.com/generate_204"
)

var (
	homeDirMu     sync.Mutex
	mihomoHomeDir string

	mihomoReservedTargets = map[string]struct{}{
		"DIRECT":      {},
		"REJECT":      {},
		"REJECT-DROP": {},
		"COMPATIBLE":  {},
		"PASS":        {},
		"PASS-RULE":   {},
		"GLOBAL":      {},
	}

	mihomoGroupAllowedBuiltins = map[string]struct{}{
		"DIRECT":      {},
		"REJECT":      {},
		"REJECT-DROP": {},
		"COMPATIBLE":  {},
		"PASS":        {},
	}

	allowedOfflineRuleTypes = map[string]struct{}{
		"DOMAIN":             {},
		"DOMAIN-SUFFIX":      {},
		"DOMAIN-KEYWORD":     {},
		"DOMAIN-WILDCARD":    {},
		"DOMAIN-REGEX":       {},
		"IP-CIDR":            {},
		"IP-CIDR6":           {},
		"SRC-IP-CIDR":        {},
		"IP-SUFFIX":          {},
		"SRC-IP-SUFFIX":      {},
		"GEOIP":              {},
		"SRC-GEOIP":          {},
		"DST-PORT":           {},
		"SRC-PORT":           {},
		"IN-PORT":            {},
		"IN-TYPE":            {},
		"IN-USER":            {},
		"IN-NAME":            {},
		"PROCESS-PATH":       {},
		"PROCESS-PATH-REGEX": {},
		"PROCESS-NAME":       {},
		"PROCESS-NAME-REGEX": {},
		"UID":                {},
		"NETWORK":            {},
		"DSCP":               {},
		"AND":                {},
		"OR":                 {},
		"NOT":                {},
	}
)

// VPNRuntimeItem pairs a persisted VPN profile with its decrypted credentials for in-memory compilation.
type VPNRuntimeItem struct {
	Profile model.VPNProfileRecord
	Secrets vpn.VPNSecretBundle
}

// TemplateLookup abstracts subscription template retrieval without coupling proxycore to store.
type TemplateLookup interface {
	GetTemplate(sourceID string) (model.SubscriptionTemplate, bool)
}

// BuildInput bundles all inputs required to compile a mobile Mihomo runtime configuration.
type BuildInput struct {
	Subscriptions    []model.SubscriptionSource
	Nodes            []model.ProxyNode
	RealSpeeds       map[string]model.RealSpeedRecord
	Config           model.MobileConfig
	Templates        TemplateLookup
	VPNItems         []VPNRuntimeItem
	HasVerifiedGeoIP bool
	TunFD            int
}

// ProxyRuntimeMeta stores enriched node/vpn metadata keyed by exact Mihomo runtime proxy name.
type ProxyRuntimeMeta struct {
	Name                 string
	Kind                 string // "direct" or "vpn"
	NodeID               string
	Protocol             string
	CountryCode          string
	CountryName          string
	SupportUDP           bool
	Alive                bool
	RealPeakDownloadMbps float64
	RealPeakUploadMbps   float64
	RealPeakAt           string
	GroupName            string
}

// BuiltConfig holds the compiled runtime YAML and structured metadata for embedded Mihomo execution.
type BuiltConfig struct {
	YAML                string
	ConfigSourceActive  string // "all_nodes" or "vpn_only"
	GroupStrategyActive string // "smart", "fine_grained", "overseas_only", "minimal", or "subscription"
	GroupTemplateName   string
	ActiveProfileLabel  string
	ProxyCount          int
	GroupCount          int
	VPNCount            int
	VPNRuleCount        int
	VPNProxyNames       map[string]string // profileID -> runtime proxy name
	GroupOrder          []string
	GroupMembers        map[string][]string
	GroupTypes          map[string]string
	ProxyMeta           map[string]ProxyRuntimeMeta
	DefaultMainNode     string
	HasAIGroup          bool
	HasStreamingGroup   bool
	HasGeoIPRule        bool
	TunEnabled          bool
	TunFD               int
}

type runtimeProfileConfig struct {
	StoreSelected bool `yaml:"store-selected"`
	StoreFakeIP   bool `yaml:"store-fake-ip"`
}

type runtimeDNSFallbackFilter struct {
	GeoIP  bool     `yaml:"geoip"`
	IPCIDR []string `yaml:"ipcidr,omitempty"`
}

type runtimeDNSConfig struct {
	Enable                bool                     `yaml:"enable"`
	Listen                string                   `yaml:"listen,omitempty"`
	IPv6                  bool                     `yaml:"ipv6"`
	RespectRules          bool                     `yaml:"respect-rules"`
	EnhancedMode          string                   `yaml:"enhanced-mode"`
	FakeIPRange           string                   `yaml:"fake-ip-range"`
	FakeIPFilter          []string                 `yaml:"fake-ip-filter,omitempty"`
	CacheAlgorithm        string                   `yaml:"cache-algorithm"`
	CacheMaxSize          int                      `yaml:"cache-max-size"`
	DefaultNameserver     []string                 `yaml:"default-nameserver"`
	ProxyServerNameserver []string                 `yaml:"proxy-server-nameserver"`
	DirectNameserver      []string                 `yaml:"direct-nameserver,omitempty"`
	Nameserver            []string                 `yaml:"nameserver"`
	NameserverPolicy      map[string]any           `yaml:"nameserver-policy,omitempty"`
	Fallback              []string                 `yaml:"fallback,omitempty"`
	FallbackFilter        runtimeDNSFallbackFilter `yaml:"fallback-filter"`
}

type runtimeTUNConfig struct {
	Enable              bool     `yaml:"enable"`
	Stack               string   `yaml:"stack,omitempty"`
	MTU                 uint32   `yaml:"mtu,omitempty"`
	FileDescriptor      int      `yaml:"file-descriptor,omitempty"`
	DNSHijack           []string `yaml:"dns-hijack,omitempty"`
	AutoRoute           bool     `yaml:"auto-route"`
	AutoDetectInterface bool     `yaml:"auto-detect-interface"`
	StrictRoute         bool     `yaml:"strict-route"`
}

type runtimeProxyGroup struct {
	Name      string   `yaml:"name"`
	Type      string   `yaml:"type"`
	Proxies   []string `yaml:"proxies"`
	URL       string   `yaml:"url,omitempty"`
	Interval  int      `yaml:"interval,omitempty"`
	Tolerance int      `yaml:"tolerance,omitempty"`
	Strategy  string   `yaml:"strategy,omitempty"`
	Hidden    bool     `yaml:"hidden,omitempty"`
}

type runtimeFullConfig struct {
	MixedPort       int                  `yaml:"mixed-port"`
	AllowLan        bool                 `yaml:"allow-lan"`
	BindAddress     string               `yaml:"bind-address"`
	Mode            string               `yaml:"mode"`
	LogLevel        string               `yaml:"log-level"`
	IPv6            bool                 `yaml:"ipv6"`
	UnifiedDelay    bool                 `yaml:"unified-delay"`
	TCPConcurrent   bool                 `yaml:"tcp-concurrent"`
	FindProcessMode string               `yaml:"find-process-mode"`
	GeodataMode     bool                 `yaml:"geodata-mode"`
	GeodataLoader   string               `yaml:"geodata-loader"`
	GeoAutoUpdate   bool                 `yaml:"geo-auto-update"`
	ExternalUI      string               `yaml:"external-ui"`
	ExternalUIName  string               `yaml:"external-ui-name"`
	Profile         runtimeProfileConfig `yaml:"profile"`
	DNS             runtimeDNSConfig     `yaml:"dns"`
	TUN             runtimeTUNConfig     `yaml:"tun"`
	Proxies         []map[string]any     `yaml:"proxies"`
	ProxyGroups     []runtimeProxyGroup  `yaml:"proxy-groups"`
	Rules           []string             `yaml:"rules"`
}

// InitHomeDir initializes Mihomo's isolated runtime home directory using an absolute forward-slash path.
func InitHomeDir(absDir string) error {
	target := strings.TrimSpace(absDir)
	if target == "" {
		target = DefaultHomeDir
	}
	abs, err := filepath.Abs(target)
	if err != nil {
		return fmt.Errorf("proxycore: resolve home dir %q: %w", target, err)
	}
	abs = filepath.Clean(abs)
	if err := os.MkdirAll(abs, 0o755); err != nil {
		return fmt.Errorf("proxycore: create home dir %q: %w", abs, err)
	}

	homeDirMu.Lock()
	mihomoHomeDir = abs
	constant.SetHomeDir(filepath.ToSlash(abs))
	homeDirMu.Unlock()
	return nil
}

// HomeDir returns the currently configured OS path for Mihomo's isolated home directory.
func HomeDir() string {
	homeDirMu.Lock()
	defer homeDirMu.Unlock()
	return mihomoHomeDir
}

// BuildRuntimeConfig compiles a low-memory, offline-safe Android Mihomo YAML configuration entirely in memory.
// Supports:
//   - Android VpnService TUN FD take-over when input.TunFD > 0 (gVisor stack, auto-route=false, dns-hijack).
//   - Pure local MixedPort proxy mode when input.TunFD <= 0.
//   - VPN-only standalone mode when no subscription nodes are enabled but >= 1 VPN profile is enabled.
//   - Five grouping strategies: 4 built-in pure manual select presets ("smart", "fine_grained",
//     "overseas_only", "minimal") plus "subscription" (preserves YAML template).
func BuildRuntimeConfig(input BuildInput) (BuiltConfig, error) {
	cfg := model.CloneMobileConfig(input.Config)
	model.NormalizeMobileConfig(&cfg)

	enabledNodes := make([]model.ProxyNode, 0, len(input.Nodes))
	for _, n := range input.Nodes {
		if !n.Disabled {
			enabledNodes = append(enabledNodes, n)
		}
	}

	enabledVPNs := make([]VPNRuntimeItem, 0, len(input.VPNItems))
	for _, item := range input.VPNItems {
		if item.Profile.Enabled {
			enabledVPNs = append(enabledVPNs, item)
		}
	}

	if len(enabledNodes) == 0 && len(enabledVPNs) == 0 {
		return BuiltConfig{}, errors.New("暂无可用代理节点，请先导入订阅或在 VPN 中心启用隧道")
	}

	var (
		proxies        []map[string]any
		groups         []runtimeProxyGroup
		proxyMeta      map[string]ProxyRuntimeMeta
		rules          []string
		hasAIGroup     bool
		hasStreamGroup bool
		sourceActive   string
		strategyActive = "smart"
		templateName   string
		hasGeoIPRule   bool
		compiledVPNs   []compiledVPNEntry
	)

	if len(enabledNodes) == 0 && len(enabledVPNs) > 0 {
		vpnProxies, vpnGroups, vpnMeta, builtVPNList, err := buildVPNStandaloneConfig(enabledVPNs)
		if err != nil {
			return BuiltConfig{}, err
		}
		proxies, groups, proxyMeta, hasAIGroup, hasStreamGroup, err = sanitizeAndVerifyBuiltProxies(vpnProxies, vpnGroups, vpnMeta, false, GroupNameMain)
		if err != nil {
			return BuiltConfig{}, err
		}
		compiledVPNs = builtVPNList
		sourceActive = "vpn_only"
		strategyActive = "smart"
		rules = append(offlineSafeLANRules(cfg.BypassLan), "MATCH,"+GroupNameMain)
		hasGeoIPRule = false
	} else {
		if tpl, useSubTpl := selectActiveSubscriptionTemplate(input.Subscriptions, cfg, input.Templates); useSubTpl {
			subProxies, subGroups, subMeta, subResolver, subPrimary, err := buildSubscriptionModeConfig(enabledNodes, input.RealSpeeds, tpl)
			if err == nil && len(subProxies) > 0 && len(subGroups) > 0 {
				var subCompiledVPNs []compiledVPNEntry
				if len(enabledVPNs) > 0 {
					subProxies, subGroups, subMeta, subCompiledVPNs = appendVPNOutboundsToConfig(subProxies, subGroups, subMeta, enabledVPNs, subPrimary)
				}
				var sanitizeErr error
				proxies, groups, proxyMeta, hasAIGroup, hasStreamGroup, sanitizeErr = sanitizeAndVerifyBuiltProxies(
					subProxies,
					subGroups,
					subMeta,
					true,
					subPrimary,
				)
				if sanitizeErr == nil && len(proxies) > 0 && len(groups) > 0 {
					primaryGroup := groups[0].Name
					for _, g := range groups {
						if g.Name == subPrimary {
							primaryGroup = g.Name
							break
						}
					}
					validTargets := collectValidRuleTargets(proxies, groups)
					rules = compileSubscriptionRules(tpl.Rules, validTargets, subResolver, primaryGroup, input.HasVerifiedGeoIP, cfg.BypassLan)
					strategyActive = "subscription"
					templateName = strings.TrimSpace(tpl.SourceName)
					if templateName == "" {
						templateName = tpl.SourceID
					}
					sourceActive = "all_nodes"
					hasGeoIPRule = input.HasVerifiedGeoIP && containsGeoIPRule(rules)
					compiledVPNs = subCompiledVPNs
				}
			}
		}

		if strategyActive != model.GroupStrategySubscription {
			builtinStrategy := cfg.GroupStrategy
			if builtinStrategy == model.GroupStrategySubscription || !model.IsValidGroupStrategy(builtinStrategy) {
				builtinStrategy = model.GroupStrategySmart
			}
			var err error
			proxies, groups, proxyMeta, err = buildBuiltinManualConfig(builtinStrategy, enabledNodes, input.RealSpeeds)
			if err != nil {
				return BuiltConfig{}, err
			}
			sourceActive = "all_nodes"
			strategyActive = builtinStrategy

			if len(enabledVPNs) > 0 {
				proxies, groups, proxyMeta, compiledVPNs = appendVPNOutboundsToConfig(proxies, groups, proxyMeta, enabledVPNs, GroupNameMain)
			}

			proxies, groups, proxyMeta, hasAIGroup, hasStreamGroup, err = sanitizeAndVerifyBuiltProxies(proxies, groups, proxyMeta, false, GroupNameMain)
			if err != nil {
				return BuiltConfig{}, err
			}

			flags := detectStrategyGroupFlags(groups)
			rules = buildStrategyRules(builtinStrategy, flags, input.HasVerifiedGeoIP, cfg.BypassLan)
			hasGeoIPRule = input.HasVerifiedGeoIP && containsGeoIPRule(rules)
		}
	}

	vpnRules, nameserverPolicy, vpnFakeIPFilters, vpnProxyNames, vpnCount := buildSurvivingVPNRulesAndDNS(compiledVPNs, proxies)
	if len(vpnRules) > 0 {
		rules = append(vpnRules, rules...)
	}
	vpnRuleCount := len(vpnRules)

	bindAddr := "127.0.0.1"
	if cfg.AllowLan {
		bindAddr = "*"
	}

	tunCfg := runtimeTUNConfig{
		Enable:              false,
		AutoRoute:           false,
		AutoDetectInterface: false,
		StrictRoute:         false,
	}
	if input.TunFD > 0 {
		tunCfg = runtimeTUNConfig{
			Enable:              true,
			Stack:               "gvisor",
			MTU:                 9000,
			FileDescriptor:      input.TunFD,
			DNSHijack:           []string{"any:53", "tcp://any:53"},
			AutoRoute:           false,
			AutoDetectInterface: false,
			StrictRoute:         false,
		}
	}

	doc := runtimeFullConfig{
		MixedPort:       cfg.MixedPort,
		AllowLan:        cfg.AllowLan,
		BindAddress:     bindAddr,
		Mode:            cfg.Mode,
		LogLevel:        cfg.LogLevel,
		IPv6:            cfg.IPv6,
		UnifiedDelay:    true,
		TCPConcurrent:   true,
		FindProcessMode: "off",
		GeodataMode:     false,
		GeodataLoader:   "memconservative",
		GeoAutoUpdate:   false,
		ExternalUI:      "",
		ExternalUIName:  "",
		Profile: runtimeProfileConfig{
			StoreSelected: false,
			StoreFakeIP:   false,
		},
		DNS: runtimeDNSConfig{
			Enable:       true,
			Listen:       "",
			IPv6:         cfg.IPv6,
			RespectRules: false,
			EnhancedMode: "fake-ip",
			FakeIPRange:  "198.18.0.1/16",
			FakeIPFilter: appendUniqueStrings([]string{
				"*.lan",
				"*.local",
				"*.localhost",
				"localhost.ptlogin2.qq.com",
				"+.msftconnecttest.com",
				"+.msftncsi.com",
				"connectivitycheck.gstatic.com",
				"connectivitycheck.android.com",
				"time.*.com",
				"ntp.*.com",
				"+.ntp.org.cn",
				"dns.alidns.com",
				"doh.pub",
				"dns.pub",
			}, vpnFakeIPFilters...),
			CacheAlgorithm: "arc",
			CacheMaxSize:   2048,
			DefaultNameserver: []string{
				"223.5.5.5",
				"119.29.29.29",
			},
			ProxyServerNameserver: []string{
				"223.5.5.5",
				"119.29.29.29",
				"https://dns.alidns.com/dns-query",
				"https://doh.pub/dns-query",
			},
			DirectNameserver: []string{
				"223.5.5.5",
				"119.29.29.29",
			},
			Nameserver: []string{
				"https://dns.alidns.com/dns-query",
				"https://doh.pub/dns-query",
				"223.5.5.5",
			},
			NameserverPolicy: nameserverPolicy,
			Fallback: []string{
				"https://1.1.1.1/dns-query",
				"https://dns.google/dns-query",
			},
			FallbackFilter: runtimeDNSFallbackFilter{
				GeoIP:  false,
				IPCIDR: []string{"240.0.0.0/4", "0.0.0.0/32"},
			},
		},
		TUN:         tunCfg,
		Proxies:     proxies,
		ProxyGroups: groups,
		Rules:       rules,
	}

	yamlBytes, err := marshalYAML2Indent(doc)
	if err != nil {
		return BuiltConfig{}, fmt.Errorf("proxycore: encode runtime YAML: %w", err)
	}

	groupOrder := make([]string, 0, len(groups))
	groupMembers := make(map[string][]string, len(groups))
	groupTypes := make(map[string]string, len(groups))
	defaultMain := ""
	for _, g := range groups {
		groupOrder = append(groupOrder, g.Name)
		cp := append([]string(nil), g.Proxies...)
		groupMembers[g.Name] = cp
		groupTypes[g.Name] = normalizeRuntimeGroupType(g.Type)
		if g.Name == GroupNameMain && len(cp) > 0 {
			defaultMain = cp[0]
		}
	}
	if defaultMain == "" && len(groups) > 0 && len(groups[0].Proxies) > 0 {
		defaultMain = groups[0].Proxies[0]
	}

	profileLabel := formatActiveProfileLabel(sourceActive, strategyActive, templateName, len(proxies), vpnCount)

	return BuiltConfig{
		YAML:                string(yamlBytes),
		ConfigSourceActive:  sourceActive,
		GroupStrategyActive: strategyActive,
		GroupTemplateName:   templateName,
		ActiveProfileLabel:  profileLabel,
		ProxyCount:          len(proxies),
		GroupCount:          len(groups),
		VPNCount:            vpnCount,
		VPNRuleCount:        vpnRuleCount,
		VPNProxyNames:       vpnProxyNames,
		GroupOrder:          groupOrder,
		GroupMembers:        groupMembers,
		GroupTypes:          groupTypes,
		ProxyMeta:           proxyMeta,
		DefaultMainNode:     defaultMain,
		HasAIGroup:          hasAIGroup,
		HasStreamingGroup:   hasStreamGroup,
		HasGeoIPRule:        hasGeoIPRule,
		TunEnabled:          tunCfg.Enable,
		TunFD:               tunCfg.FileDescriptor,
	}, nil
}

func formatActiveProfileLabel(sourceActive, strategyActive, templateName string, proxyCount, vpnCount int) string {
	if sourceActive == "vpn_only" {
		return fmt.Sprintf("VPN 独立模式 (%d 条隧道)", vpnCount)
	}
	var label string
	switch strategyActive {
	case model.GroupStrategySubscription:
		lbl := strings.TrimSpace(templateName)
		if lbl == "" {
			lbl = "订阅模板"
		}
		label = fmt.Sprintf("订阅原分组 · %s (%d 节点)", lbl, proxyCount)
	case model.GroupStrategyFineGrained:
		label = fmt.Sprintf("精细场景 (%d 节点)", proxyCount)
	case model.GroupStrategyOverseasOnly:
		label = fmt.Sprintf("仅代理海外 (%d 节点)", proxyCount)
	case model.GroupStrategyMinimal:
		label = fmt.Sprintf("精简分流 (%d 节点)", proxyCount)
	default:
		label = fmt.Sprintf("智能分流 (%d 节点)", proxyCount)
	}
	if vpnCount > 0 {
		label = fmt.Sprintf("%s · %d VPN", label, vpnCount)
	}
	return label
}

func reserveBuiltinGroupNames(used map[string]struct{}) {
	for reserved := range mihomoReservedTargets {
		used[reserved] = struct{}{}
	}
	used[GroupNameMain] = struct{}{}
	used[GroupNameVPN] = struct{}{}
	used[GroupNameAI] = struct{}{}
	used[GroupNameStreaming] = struct{}{}
	used[GroupNameDevGoogle] = struct{}{}
	used[GroupNameSocial] = struct{}{}
	used[GroupNameAppleMicrosoft] = struct{}{}
	used[GroupNameDomestic] = struct{}{}
	used[GroupNameFallback] = struct{}{}
}

func detectStrategyGroupFlags(groups []runtimeProxyGroup) strategyGroupFlags {
	var flags strategyGroupFlags
	for _, g := range groups {
		switch g.Name {
		case GroupNameAI:
			flags.HasAI = true
		case GroupNameStreaming:
			flags.HasStreaming = true
		case GroupNameDevGoogle:
			flags.HasDevGoogle = true
		case GroupNameSocial:
			flags.HasSocial = true
		case GroupNameAppleMicrosoft:
			flags.HasAppleMicrosoft = true
		case GroupNameDomestic:
			flags.HasDomestic = true
		case GroupNameFallback:
			flags.HasFallback = true
		}
	}
	return flags
}

type localProxyEntry struct {
	name string
	meta ProxyRuntimeMeta
}

func buildBuiltinManualConfig(
	strategy string,
	enabledNodes []model.ProxyNode,
	realSpeeds map[string]model.RealSpeedRecord,
) ([]map[string]any, []runtimeProxyGroup, map[string]ProxyRuntimeMeta, error) {
	usedNames := make(map[string]struct{}, len(enabledNodes)+24)
	reserveBuiltinGroupNames(usedNames)

	proxies := make([]map[string]any, 0, len(enabledNodes))
	entries := make([]localProxyEntry, 0, len(enabledNodes))
	metaMap := make(map[string]ProxyRuntimeMeta, len(enabledNodes))

	for idx, n := range enabledNodes {
		baseName := strings.TrimSpace(n.Name)
		if baseName == "" {
			baseName = fmt.Sprintf("节点-%d", idx+1)
		}
		finalName := ensureUniqueName(baseName, usedNames)
		raw := cloneDirectRawConfig(n, finalName)
		if !isMinimalProxyValid(raw) {
			continue
		}
		proxies = append(proxies, raw)

		meta := buildDirectRuntimeMeta(finalName, n, realSpeeds)
		metaMap[finalName] = meta
		entries = append(entries, localProxyEntry{name: finalName, meta: meta})
	}

	if len(proxies) == 0 {
		return nil, nil, nil, errors.New("没有符合 Mihomo 格式的有效代理节点")
	}

	groups := buildManualSelectGroupsForStrategy(strategy, entries, usedNames)
	return proxies, groups, metaMap, nil
}

// buildManualSelectGroupsForStrategy builds a strictly acyclic 3-layer pure manual select DAG:
// Layer 1 (scenarios & catch-all) -> Layer 2 (节点选择 / VPN 出口) -> Layer 3 (regional groups & leaf nodes).
func buildManualSelectGroupsForStrategy(
	strategy string,
	entries []localProxyEntry,
	usedNames map[string]struct{},
) []runtimeProxyGroup {
	norm := model.NormalizeGroupStrategy(strategy)
	allNames := make([]string, 0, len(entries))
	for _, e := range entries {
		allNames = append(allNames, e.name)
	}

	byCountry := make(map[string][]localProxyEntry)
	for _, e := range entries {
		cc := model.NormalizeCountryCode(e.meta.CountryCode)
		if cc == "" {
			cc = "OTHER"
		}
		byCountry[cc] = append(byCountry[cc], e)
	}
	codes := make([]string, 0, len(byCountry))
	for cc := range byCountry {
		codes = append(codes, cc)
	}
	sort.Slice(codes, func(i, j int) bool {
		pi, pj := model.CountryPriority(codes[i]), model.CountryPriority(codes[j])
		if codes[i] == "OTHER" {
			pi = 999
		}
		if codes[j] == "OTHER" {
			pj = 999
		}
		if pi != pj {
			return pi < pj
		}
		return codes[i] < codes[j]
	})

	var countryGroups []runtimeProxyGroup
	var countryGroupNames []string
	var aiCountryGroupNames []string
	for _, cc := range codes {
		members := byCountry[cc]
		names := make([]string, 0, len(members))
		for _, m := range members {
			names = append(names, m.name)
		}
		if len(names) == 0 {
			continue
		}
		gName := "其他地区节点"
		if cc != "OTHER" {
			gName = fmt.Sprintf("%s节点", model.CountryNameZh(cc))
		}
		gName = ensureUniqueName(gName, usedNames)
		countryGroupNames = append(countryGroupNames, gName)
		if cc != "CN" && cc != "HK" && cc != "MO" {
			aiCountryGroupNames = append(aiCountryGroupNames, gName)
		}
		countryGroups = append(countryGroups, runtimeProxyGroup{
			Name:    gName,
			Type:    "select",
			Proxies: names,
		})
	}

	// Primary group contains only leaf proxies + regional groups (never references scenario groups,
	// guaranteeing a clean acyclic DAG when scenario groups delegate to 节点选择).
	mainRefs := appendUniqueStrings(nil, allNames...)
	mainRefs = appendUniqueStrings(mainRefs, countryGroupNames...)
	if len(mainRefs) == 0 {
		mainRefs = []string{"DIRECT"}
	}

	// Helper builders for scenario/catch-all pure manual select groups.
	makeAIGroup := func() runtimeProxyGroup {
		aiNodes := make([]string, 0, len(entries))
		for _, e := range entries {
			cc := model.NormalizeCountryCode(e.meta.CountryCode)
			if cc != "CN" && cc != "HK" && cc != "MO" {
				aiNodes = append(aiNodes, e.name)
			}
		}
		var refs []string
		if len(aiNodes) > 0 {
			refs = appendUniqueStrings(refs, aiNodes...)
			refs = appendUniqueStrings(refs, aiCountryGroupNames...)
		} else {
			refs = appendUniqueStrings(refs, allNames...)
			refs = appendUniqueStrings(refs, countryGroupNames...)
		}
		refs = appendUniqueStrings(refs, GroupNameMain)
		return runtimeProxyGroup{
			Name:    GroupNameAI,
			Type:    "select",
			Proxies: refs,
		}
	}

	makeLinkedProxyGroup := func(name string) runtimeProxyGroup {
		refs := []string{GroupNameMain}
		refs = appendUniqueStrings(refs, countryGroupNames...)
		refs = appendUniqueStrings(refs, allNames...)
		refs = appendUniqueStrings(refs, "DIRECT")
		return runtimeProxyGroup{
			Name:    name,
			Type:    "select",
			Proxies: refs,
		}
	}

	makeDirectFirstGroup := func(name string, includeLeafNodes bool) runtimeProxyGroup {
		refs := []string{"DIRECT", GroupNameMain}
		refs = appendUniqueStrings(refs, countryGroupNames...)
		if includeLeafNodes {
			refs = appendUniqueStrings(refs, allNames...)
		}
		return runtimeProxyGroup{
			Name:    name,
			Type:    "select",
			Proxies: refs,
		}
	}

	makeFallbackGroup := func() runtimeProxyGroup {
		refs := []string{GroupNameMain, "DIRECT"}
		refs = appendUniqueStrings(refs, countryGroupNames...)
		refs = appendUniqueStrings(refs, allNames...)
		return runtimeProxyGroup{
			Name:    GroupNameFallback,
			Type:    "select",
			Proxies: refs,
		}
	}

	var secondaryGroups []runtimeProxyGroup
	switch norm {
	case model.GroupStrategyMinimal:
		// Primary + regional groups only (minimal chips in ProxyScreen).
	case model.GroupStrategyOverseasOnly:
		secondaryGroups = append(secondaryGroups,
			makeAIGroup(),
			makeLinkedProxyGroup(GroupNameStreaming),
		)
	case model.GroupStrategyFineGrained:
		secondaryGroups = append(secondaryGroups,
			makeAIGroup(),
			makeLinkedProxyGroup(GroupNameStreaming),
			makeLinkedProxyGroup(GroupNameDevGoogle),
			makeLinkedProxyGroup(GroupNameSocial),
			makeDirectFirstGroup(GroupNameAppleMicrosoft, true),
			makeDirectFirstGroup(GroupNameDomestic, false),
			makeFallbackGroup(),
		)
	default: // model.GroupStrategySmart
		secondaryGroups = append(secondaryGroups,
			makeAIGroup(),
			makeLinkedProxyGroup(GroupNameStreaming),
			makeFallbackGroup(),
		)
	}

	groups := make([]runtimeProxyGroup, 0, 1+len(secondaryGroups)+len(countryGroups))
	groups = append(groups, runtimeProxyGroup{
		Name:    GroupNameMain,
		Type:    "select",
		Proxies: mainRefs,
	})
	groups = append(groups, secondaryGroups...)
	groups = append(groups, countryGroups...)
	return groups
}

func selectActiveSubscriptionTemplate(
	subs []model.SubscriptionSource,
	cfg model.MobileConfig,
	tplLookup TemplateLookup,
) (model.SubscriptionTemplate, bool) {
	if cfg.GroupStrategy != "subscription" || tplLookup == nil {
		return model.SubscriptionTemplate{}, false
	}

	enabledSubs := make([]model.SubscriptionSource, 0, len(subs))
	enabledByID := make(map[string]model.SubscriptionSource, len(subs))
	for _, sub := range subs {
		if sub.Enabled {
			enabledSubs = append(enabledSubs, sub)
			enabledByID[sub.ID] = sub
		}
	}

	prefID := strings.TrimSpace(cfg.GroupTemplateSourceID)
	if prefID != "" {
		if len(subs) > 0 {
			if sub, ok := enabledByID[prefID]; ok {
				if tpl, found := tplLookup.GetTemplate(sub.ID); found && len(tpl.ProxyGroups) > 0 {
					if strings.TrimSpace(tpl.SourceName) == "" {
						tpl.SourceName = sub.Name
					}
					return tpl, true
				}
			}
		} else {
			if tpl, found := tplLookup.GetTemplate(prefID); found && len(tpl.ProxyGroups) > 0 {
				return tpl, true
			}
		}
	}

	for _, sub := range enabledSubs {
		if tpl, found := tplLookup.GetTemplate(sub.ID); found && len(tpl.ProxyGroups) > 0 {
			if strings.TrimSpace(tpl.SourceName) == "" {
				tpl.SourceName = sub.Name
			}
			return tpl, true
		}
	}

	return model.SubscriptionTemplate{}, false
}

type subProxyResolver struct {
	allProxyNames []string
	matchTexts    map[string][]string
	exactByName   map[string]string
	exactByOrig   map[string]string
	cleanByName   map[string]string
}

func (r *subProxyResolver) resolve(ref string) (string, bool) {
	if r == nil {
		return "", false
	}
	trimmed := strings.TrimSpace(ref)
	if trimmed == "" {
		return "", false
	}
	if name, ok := r.exactByName[trimmed]; ok {
		return name, true
	}
	if name, ok := r.exactByOrig[trimmed]; ok {
		return name, true
	}
	if cleaned := cleanProxyMatchName(trimmed); cleaned != "" {
		if name, ok := r.cleanByName[cleaned]; ok {
			return name, true
		}
	}
	return "", false
}

func buildSubscriptionModeConfig(
	enabledNodes []model.ProxyNode,
	realSpeeds map[string]model.RealSpeedRecord,
	tpl model.SubscriptionTemplate,
) ([]map[string]any, []runtimeProxyGroup, map[string]ProxyRuntimeMeta, *subProxyResolver, string, error) {
	if len(tpl.ProxyGroups) == 0 {
		return nil, nil, nil, nil, "", errors.New("订阅模板中不包含有效策略组")
	}
	if len(enabledNodes) == 0 {
		return nil, nil, nil, nil, "", errors.New("暂无可用代理节点")
	}

	usedNames := make(map[string]struct{}, len(enabledNodes)+len(tpl.ProxyGroups)+16)
	for reserved := range mihomoReservedTargets {
		usedNames[reserved] = struct{}{}
	}
	templateGroupNames := make(map[string]struct{}, len(tpl.ProxyGroups))
	for _, tg := range tpl.ProxyGroups {
		if gn := strings.TrimSpace(tg.Name); gn != "" {
			if _, isReserved := mihomoReservedTargets[gn]; !isReserved {
				templateGroupNames[gn] = struct{}{}
				usedNames[gn] = struct{}{}
			}
		}
	}

	proxies := make([]map[string]any, 0, len(enabledNodes))
	metaMap := make(map[string]ProxyRuntimeMeta, len(enabledNodes))

	resolver := &subProxyResolver{
		allProxyNames: make([]string, 0, len(enabledNodes)),
		matchTexts:    make(map[string][]string, len(enabledNodes)),
		exactByName:   make(map[string]string, len(enabledNodes)),
		exactByOrig:   make(map[string]string, len(enabledNodes)),
		cleanByName:   make(map[string]string, len(enabledNodes)*2),
	}

	exactByNamePref := make(map[string]bool, len(enabledNodes))
	exactByOrigPref := make(map[string]bool, len(enabledNodes))
	cleanByNamePref := make(map[string]bool, len(enabledNodes)*2)

	registerMatch := func(finalName, nodeName, origName string, prefer bool) {
		resolver.exactByName[finalName] = finalName
		exactByNamePref[finalName] = true
		if nodeName = strings.TrimSpace(nodeName); nodeName != "" {
			if _, exists := resolver.exactByName[nodeName]; !exists || (prefer && !exactByNamePref[nodeName]) {
				resolver.exactByName[nodeName] = finalName
				exactByNamePref[nodeName] = prefer
			}
		}
		if origName = strings.TrimSpace(origName); origName != "" {
			if _, exists := resolver.exactByOrig[origName]; !exists || (prefer && !exactByOrigPref[origName]) {
				resolver.exactByOrig[origName] = finalName
				exactByOrigPref[origName] = prefer
			}
		}
		for _, candidate := range []string{finalName, nodeName, origName} {
			if cleaned := cleanProxyMatchName(candidate); cleaned != "" {
				if _, exists := resolver.cleanByName[cleaned]; !exists || (prefer && !cleanByNamePref[cleaned]) {
					resolver.cleanByName[cleaned] = finalName
					cleanByNamePref[cleaned] = prefer
				}
			}
		}
		texts := []string{finalName}
		if origName != "" && origName != finalName {
			texts = append(texts, origName)
		}
		if nodeName != "" && nodeName != finalName && nodeName != origName {
			texts = append(texts, nodeName)
		}
		resolver.matchTexts[finalName] = texts
	}

	for idx, n := range enabledNodes {
		baseName := strings.TrimSpace(n.Name)
		if baseName == "" {
			baseName = strings.TrimSpace(n.OriginalName)
		}
		if baseName == "" {
			baseName = fmt.Sprintf("节点-%d", idx+1)
		}
		finalName := ensureUniqueName(baseName, usedNames)
		raw := cloneDirectRawConfig(n, finalName)
		if !isMinimalProxyValid(raw) {
			continue
		}
		proxies = append(proxies, raw)
		resolver.allProxyNames = append(resolver.allProxyNames, finalName)

		meta := buildDirectRuntimeMeta(finalName, n, realSpeeds)
		metaMap[finalName] = meta
		registerMatch(finalName, n.Name, n.OriginalName, tpl.SourceID != "" && n.SourceID == tpl.SourceID)
	}

	if len(proxies) == 0 {
		return nil, nil, nil, nil, "", errors.New("没有符合 Mihomo 格式的有效代理节点")
	}

	primaryGroupName := ""
	groups := make([]runtimeProxyGroup, 0, len(tpl.ProxyGroups))
	for _, tg := range tpl.ProxyGroups {
		gName := strings.TrimSpace(tg.Name)
		if gName == "" {
			continue
		}
		if _, isReserved := mihomoReservedTargets[gName]; isReserved {
			continue
		}
		if primaryGroupName == "" {
			primaryGroupName = gName
		}

		members := make([]string, 0, len(tg.Proxies)+8)
		seenMember := make(map[string]struct{}, len(tg.Proxies)+8)
		addMember := func(m string) {
			m = strings.TrimSpace(m)
			if m == "" || m == gName {
				return
			}
			if _, dup := seenMember[m]; dup {
				return
			}
			seenMember[m] = struct{}{}
			members = append(members, m)
		}

		for _, ref := range tg.Proxies {
			ref = strings.TrimSpace(ref)
			if ref == "" || ref == gName {
				continue
			}
			if _, isBuiltin := mihomoGroupAllowedBuiltins[ref]; isBuiltin {
				addMember(ref)
				continue
			}
			if _, isGroup := templateGroupNames[ref]; isGroup {
				addMember(ref)
				continue
			}
			if resolved, ok := resolver.resolve(ref); ok {
				addMember(resolved)
			}
		}

		if tg.IncludeAll || tg.IncludeAllProxies || tg.IncludeAllProviders || len(tg.Use) > 0 {
			filterRe := compileSafeRegex(tg.Filter)
			excludeRe := compileSafeRegex(tg.ExcludeFilter)
			for _, pName := range resolver.allProxyNames {
				texts := resolver.matchTexts[pName]
				if filterRe != nil && !matchesAnyText(filterRe, texts) {
					continue
				}
				if excludeRe != nil && matchesAnyText(excludeRe, texts) {
					continue
				}
				addMember(pName)
			}
		}

		groups = append(groups, normalizeRuntimeProxyGroup(runtimeProxyGroup{
			Name:      gName,
			Type:      tg.Type,
			Proxies:   members,
			URL:       tg.URL,
			Interval:  tg.Interval,
			Tolerance: tg.Tolerance,
			Strategy:  tg.Strategy,
			Hidden:    tg.Hidden,
		}, gName, true))
	}

	if primaryGroupName != "" {
		for name, meta := range metaMap {
			meta.GroupName = primaryGroupName
			metaMap[name] = meta
		}
	}

	return proxies, groups, metaMap, resolver, primaryGroupName, nil
}

func sanitizeAndVerifyBuiltProxies(
	proxies []map[string]any,
	groups []runtimeProxyGroup,
	metaMap map[string]ProxyRuntimeMeta,
	allowAutoTypes bool,
	primaryGroupName string,
) ([]map[string]any, []runtimeProxyGroup, map[string]ProxyRuntimeMeta, bool, bool, error) {
	validNames := make(map[string]struct{}, len(proxies))
	cleaned := make([]map[string]any, 0, len(proxies))
	for _, raw := range proxies {
		c := sanitizeRawProxy(raw)
		name := strings.TrimSpace(stringValue(c["name"]))
		if name == "" || !isMinimalProxyValid(c) {
			continue
		}
		if _, dup := validNames[name]; dup {
			continue
		}
		c["name"] = name
		validNames[name] = struct{}{}
		cleaned = append(cleaned, c)
	}
	if len(cleaned) == 0 {
		return nil, nil, nil, false, false, errors.New("暂无可加载的有效代理节点")
	}

	workingGroups := make([]runtimeProxyGroup, 0, len(groups))
	seenGroupName := make(map[string]struct{}, len(groups))
	for _, g := range groups {
		gName := strings.TrimSpace(g.Name)
		if gName == "" {
			continue
		}
		if _, isReserved := mihomoReservedTargets[gName]; isReserved {
			continue
		}
		if _, isProxy := validNames[gName]; isProxy {
			continue
		}
		if _, dup := seenGroupName[gName]; dup {
			continue
		}
		seenGroupName[gName] = struct{}{}
		workingGroups = append(workingGroups, normalizeRuntimeProxyGroup(g, gName, allowAutoTypes))
	}

	workingGroups = breakProxyGroupCycles(workingGroups)

	surviving := cleaned
	survivingNames := validNames
	for {
		changed := false

		groupSet := make(map[string]struct{}, len(workingGroups))
		for _, g := range workingGroups {
			groupSet[g.Name] = struct{}{}
		}
		allSurvivingNames := make([]string, 0, len(surviving))
		for _, p := range surviving {
			allSurvivingNames = append(allSurvivingNames, stringValue(p["name"]))
		}

		nextGroups := make([]runtimeProxyGroup, 0, len(workingGroups))
		for _, g := range workingGroups {
			members := make([]string, 0, len(g.Proxies))
			seenM := make(map[string]struct{}, len(g.Proxies))
			for _, m := range g.Proxies {
				m = strings.TrimSpace(m)
				if m == "" || m == g.Name {
					changed = true
					continue
				}
				if _, dup := seenM[m]; dup {
					changed = true
					continue
				}
				_, isProxy := survivingNames[m]
				_, isGroup := groupSet[m]
				_, isBuiltin := mihomoGroupAllowedBuiltins[m]
				if !isProxy && !isGroup && !isBuiltin {
					changed = true
					continue
				}
				seenM[m] = struct{}{}
				members = append(members, m)
			}
			if len(members) == 0 {
				if allowAutoTypes && g.Name == primaryGroupName && len(allSurvivingNames) > 0 {
					members = append([]string(nil), allSurvivingNames...)
					changed = true
				} else {
					changed = true
					continue
				}
			}
			gc := g
			gc.Proxies = members
			nextGroups = append(nextGroups, gc)
		}
		workingGroups = nextGroups

		groupMembersByName := make(map[string][]string, len(workingGroups))
		for _, g := range workingGroups {
			groupMembersByName[g.Name] = g.Proxies
		}

		dialerOf := make(map[string]string, len(surviving))
		for _, p := range surviving {
			name := stringValue(p["name"])
			if dp := strings.TrimSpace(stringValue(p["dialer-proxy"])); dp != "" {
				dialerOf[name] = dp
			}
		}

		nextProxies := make([]map[string]any, 0, len(surviving))
		nextNames := make(map[string]struct{}, len(surviving))
		for _, p := range surviving {
			name := stringValue(p["name"])
			dp := dialerOf[name]
			if dp != "" {
				if dp == name {
					changed = true
					continue
				}
				_, isProxy := survivingNames[dp]
				_, isGroup := groupMembersByName[dp]
				if !isProxy && !isGroup {
					changed = true
					continue
				}
				if isGroup && isTrivialGroupSelfLoop(name, dp, groupMembersByName) {
					changed = true
					continue
				}
				if hasDialerProxyCycle(name, dialerOf) {
					changed = true
					continue
				}
			}
			nextProxies = append(nextProxies, p)
			nextNames[name] = struct{}{}
		}
		surviving = nextProxies
		survivingNames = nextNames

		if !changed {
			break
		}
	}

	if len(surviving) == 0 {
		return nil, nil, nil, false, false, errors.New("所有代理节点均存在无效引用，无法生成配置")
	}

	allFinalNames := make([]string, 0, len(surviving))
	for _, p := range surviving {
		allFinalNames = append(allFinalNames, stringValue(p["name"]))
	}

	if len(workingGroups) == 0 {
		workingGroups = []runtimeProxyGroup{
			{
				Name:    GroupNameMain,
				Type:    "select",
				Proxies: allFinalNames,
			},
		}
	}

	hasAI := false
	hasStream := false
	for _, g := range workingGroups {
		if g.Name == GroupNameAI {
			hasAI = true
		}
		if g.Name == GroupNameStreaming {
			hasStream = true
		}
	}

	finalMeta := make(map[string]ProxyRuntimeMeta, len(surviving))
	for name := range survivingNames {
		if m, ok := metaMap[name]; ok {
			finalMeta[name] = m
		}
	}

	return surviving, workingGroups, finalMeta, hasAI, hasStream, nil
}

func normalizeRuntimeGroupType(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "url-test", "urltest":
		return "url-test"
	case "fallback":
		return "fallback"
	case "load-balance", "loadbalance":
		return "load-balance"
	default:
		return "select"
	}
}

func normalizeRuntimeProxyGroup(g runtimeProxyGroup, name string, allowAutoTypes bool) runtimeProxyGroup {
	out := runtimeProxyGroup{
		Name:    name,
		Type:    "select",
		Proxies: append([]string(nil), g.Proxies...),
		Hidden:  g.Hidden,
	}
	if !allowAutoTypes {
		return out
	}
	gt := normalizeRuntimeGroupType(g.Type)
	out.Type = gt
	switch gt {
	case "url-test":
		out.URL = strings.TrimSpace(g.URL)
		if out.URL == "" {
			out.URL = DefaultTestURL
		}
		out.Interval = g.Interval
		if out.Interval <= 0 {
			out.Interval = 300
		}
		out.Tolerance = g.Tolerance
		if out.Tolerance <= 0 {
			out.Tolerance = 50
		}
	case "fallback":
		out.URL = strings.TrimSpace(g.URL)
		if out.URL == "" {
			out.URL = DefaultTestURL
		}
		out.Interval = g.Interval
		if out.Interval <= 0 {
			out.Interval = 300
		}
	case "load-balance":
		out.URL = strings.TrimSpace(g.URL)
		if out.URL == "" {
			out.URL = DefaultTestURL
		}
		out.Interval = g.Interval
		if out.Interval <= 0 {
			out.Interval = 300
		}
		strat := strings.ToLower(strings.TrimSpace(g.Strategy))
		if strat != "consistent-hashing" && strat != "round-robin" {
			strat = "consistent-hashing"
		}
		out.Strategy = strat
	}
	return out
}

func breakProxyGroupCycles(groups []runtimeProxyGroup) []runtimeProxyGroup {
	if len(groups) == 0 {
		return groups
	}
	groupSet := make(map[string]struct{}, len(groups))
	for _, g := range groups {
		groupSet[g.Name] = struct{}{}
	}
	adj := make(map[string][]string, len(groups))
	canReach := func(start, target string) bool {
		if start == target {
			return true
		}
		visited := map[string]struct{}{start: {}}
		queue := []string{start}
		for len(queue) > 0 {
			curr := queue[0]
			queue = queue[1:]
			for _, nxt := range adj[curr] {
				if nxt == target {
					return true
				}
				if _, seen := visited[nxt]; !seen {
					visited[nxt] = struct{}{}
					queue = append(queue, nxt)
				}
			}
		}
		return false
	}

	out := make([]runtimeProxyGroup, 0, len(groups))
	for _, g := range groups {
		filtered := make([]string, 0, len(g.Proxies))
		for _, m := range g.Proxies {
			m = strings.TrimSpace(m)
			if m == "" || m == g.Name {
				continue
			}
			if _, isGroup := groupSet[m]; isGroup {
				if canReach(m, g.Name) {
					continue
				}
				adj[g.Name] = append(adj[g.Name], m)
			}
			filtered = append(filtered, m)
		}
		gc := g
		gc.Proxies = filtered
		out = append(out, gc)
	}
	return out
}

func compileSafeRegex(pattern string) *regexp.Regexp {
	trimmed := strings.TrimSpace(pattern)
	if trimmed == "" {
		return nil
	}
	re, err := regexp.Compile(trimmed)
	if err != nil {
		return nil
	}
	return re
}

func matchesAnyText(re *regexp.Regexp, texts []string) bool {
	if re == nil {
		return true
	}
	for _, s := range texts {
		if re.MatchString(s) {
			return true
		}
	}
	return false
}

func cleanProxyMatchName(raw string) string {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return ""
	}
	var b strings.Builder
	b.Grow(len(trimmed))
	lastSpace := false
	for _, r := range trimmed {
		if r >= 0x1F000 || (r >= 0x2600 && r <= 0x27BF) || r == 0xFE0F || r == 0x200D {
			continue
		}
		if unicode.IsSpace(r) {
			if !lastSpace && b.Len() > 0 {
				b.WriteByte(' ')
				lastSpace = true
			}
			continue
		}
		b.WriteRune(unicode.ToLower(r))
		lastSpace = false
	}
	return strings.TrimSpace(b.String())
}

func collectValidRuleTargets(proxies []map[string]any, groups []runtimeProxyGroup) map[string]struct{} {
	valid := make(map[string]struct{}, len(proxies)+len(groups)+len(mihomoGroupAllowedBuiltins))
	for k := range mihomoGroupAllowedBuiltins {
		valid[k] = struct{}{}
	}
	for _, p := range proxies {
		if name := strings.TrimSpace(stringValue(p["name"])); name != "" {
			valid[name] = struct{}{}
		}
	}
	for _, g := range groups {
		if name := strings.TrimSpace(g.Name); name != "" {
			valid[name] = struct{}{}
		}
	}
	return valid
}

func compileSubscriptionRules(
	rawRules []string,
	validTargets map[string]struct{},
	resolver *subProxyResolver,
	primaryGroup string,
	hasVerifiedGeoIP bool,
	bypassLan bool,
) []string {
	resolveTarget := func(rawTarget string) (string, bool) {
		t := strings.TrimSpace(rawTarget)
		if t == "" {
			return "", false
		}
		if _, ok := validTargets[t]; ok {
			return t, true
		}
		if resolved, ok := resolver.resolve(t); ok {
			if _, valid := validTargets[resolved]; valid {
				return resolved, true
			}
		}
		return "", false
	}

	compiled := make([]string, 0, len(rawRules)+16)
	matchTarget := ""

	for _, raw := range rawRules {
		line := strings.TrimSpace(raw)
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		parts := splitTopLevelCSV(line)
		if len(parts) < 2 {
			continue
		}
		rType := strings.ToUpper(strings.TrimSpace(parts[0]))
		if rType == "MATCH" || rType == "FINAL" {
			if target, ok := resolveTarget(parts[1]); ok && matchTarget == "" {
				matchTarget = target
			}
			continue
		}

		switch rType {
		case "RULE-SET", "GEOSITE", "IP-ASN", "SRC-IP-ASN", "SUB-RULE", "SCRIPT":
			continue
		case "GEOIP", "SRC-GEOIP":
			if !hasVerifiedGeoIP {
				continue
			}
		}

		if _, allowed := allowedOfflineRuleTypes[rType]; !allowed {
			continue
		}
		if len(parts) < 3 {
			continue
		}

		payload := strings.TrimSpace(parts[1])
		if payload == "" {
			continue
		}

		logicContainsGeoIP := false
		if rType == "AND" || rType == "OR" || rType == "NOT" {
			compactUpper := compactUpperRuleExpr(payload)
			if strings.Contains(compactUpper, "RULE-SET,") ||
				strings.Contains(compactUpper, "GEOSITE,") ||
				strings.Contains(compactUpper, "IP-ASN,") ||
				strings.Contains(compactUpper, "SRC-IP-ASN,") ||
				strings.Contains(compactUpper, "SUB-RULE,") ||
				strings.Contains(compactUpper, "SCRIPT,") {
				continue
			}
			logicContainsGeoIP = strings.Contains(compactUpper, "GEOIP,") || strings.Contains(compactUpper, "SRC-GEOIP,")
			if !hasVerifiedGeoIP && logicContainsGeoIP {
				continue
			}
			if !hasBalancedRuleParens(payload) {
				continue
			}
		}

		target, ok := resolveTarget(parts[2])
		if !ok {
			continue
		}

		extraParams := make([]string, 0, len(parts)-3)
		for _, extra := range parts[3:] {
			if opt := strings.TrimSpace(extra); opt != "" {
				extraParams = append(extraParams, opt)
			}
		}

		if rType == "GEOIP" || rType == "SRC-GEOIP" {
			if !isValidOfflineGeoIPRule(payload, extraParams) {
				continue
			}
		} else if !logicContainsGeoIP {
			if !validateMihomoOfflineRule(rType, payload, target, extraParams) {
				continue
			}
		}

		outParts := append([]string{rType, payload, target}, extraParams...)
		compiled = append(compiled, strings.Join(outParts, ","))
	}

	if len(compiled) == 0 {
		compiled = append(compiled, offlineSafeLANRules(bypassLan)...)
	}

	if matchTarget == "" {
		if _, ok := validTargets[primaryGroup]; ok {
			matchTarget = primaryGroup
		} else {
			matchTarget = "DIRECT"
		}
	}
	compiled = append(compiled, "MATCH,"+matchTarget)
	return compiled
}

func offlineSafeLANRules(bypassLan bool) []string {
	if !bypassLan {
		return []string{
			"DOMAIN-SUFFIX,localhost,DIRECT",
			"IP-CIDR,127.0.0.0/8,DIRECT,no-resolve",
			"IP-CIDR6,::1/128,DIRECT,no-resolve",
		}
	}
	return []string{
		"DOMAIN-SUFFIX,local,DIRECT",
		"DOMAIN-SUFFIX,localhost,DIRECT",
		"DOMAIN-SUFFIX,lan,DIRECT",
		"IP-CIDR,127.0.0.0/8,DIRECT,no-resolve",
		"IP-CIDR,10.0.0.0/8,DIRECT,no-resolve",
		"IP-CIDR,172.16.0.0/12,DIRECT,no-resolve",
		"IP-CIDR,192.168.0.0/16,DIRECT,no-resolve",
		"IP-CIDR,169.254.0.0/16,DIRECT,no-resolve",
		"IP-CIDR,100.64.0.0/10,DIRECT,no-resolve",
		"IP-CIDR,224.0.0.0/4,DIRECT,no-resolve",
		"IP-CIDR6,::1/128,DIRECT,no-resolve",
		"IP-CIDR6,fc00::/7,DIRECT,no-resolve",
		"IP-CIDR6,fe80::/10,DIRECT,no-resolve",
		"GEOIP,LAN,DIRECT,no-resolve",
	}
}

func buildDirectRuntimeMeta(finalName string, n model.ProxyNode, realSpeeds map[string]model.RealSpeedRecord) ProxyRuntimeMeta {
	cc := model.NormalizeCountryCode(n.NameCountry)
	if cc == "" {
		cc = subscription.ExtractCountryFromName(n.OriginalName)
	}
	countryName := ""
	if cc != "" {
		countryName = model.CountryNameZh(cc)
	}
	meta := ProxyRuntimeMeta{
		Name:        finalName,
		Kind:        "direct",
		NodeID:      n.ID,
		Protocol:    model.DisplayProtocol(n.Type),
		CountryCode: cc,
		CountryName: countryName,
		SupportUDP:  n.SupportUDP,
		Alive:       true,
		GroupName:   GroupNameMain,
	}
	if realSpeeds != nil && n.ID != "" {
		if rs, ok := realSpeeds[n.ID]; ok {
			meta.RealPeakDownloadMbps = rs.DownloadMbps
			meta.RealPeakUploadMbps = rs.UploadMbps
			meta.RealPeakAt = rs.ObservedAt
		}
	}
	return meta
}

type compiledVPNEntry struct {
	item        VPNRuntimeItem
	runtimeName string
}

func allocateUniqueVPNProxyName(profile model.VPNProfileRecord, used map[string]struct{}) string {
	base := vpn.SanitizeRuntimeProxyName(profile.Protocol, profile.Name, profile.ID)
	if _, exists := used[base]; !exists {
		used[base] = struct{}{}
		return base
	}
	for i := 2; ; i++ {
		candidate := vpn.SanitizeRuntimeProxyName(profile.Protocol, fmt.Sprintf("%s-%d", base, i), profile.ID)
		if _, exists := used[candidate]; !exists {
			used[candidate] = struct{}{}
			return candidate
		}
	}
}

func vpnSupportsUDP(profile model.VPNProfileRecord) bool {
	switch model.NormalizeVPNProtocol(profile.Protocol) {
	case model.VPNProtocolWireGuard:
		return profile.WireGuard != nil && profile.WireGuard.UDP
	case model.VPNProtocolEasyTier:
		return profile.EasyTier != nil && profile.EasyTier.UDP
	case model.VPNProtocolTailscale:
		return profile.Tailscale != nil && profile.Tailscale.UDP
	case model.VPNProtocolSSH:
		return false
	case model.VPNProtocolMasque:
		return profile.Masque != nil && profile.Masque.UDP
	case model.VPNProtocolTrustTunnel:
		return profile.TrustTunnel != nil && profile.TrustTunnel.UDP
	case model.VPNProtocolZeroTier:
		return profile.ZeroTier != nil && profile.ZeroTier.UDP
	case model.VPNProtocolOpenVPN:
		return profile.OpenVPN != nil && profile.OpenVPN.UDP
	default:
		return false
	}
}

func buildVPNRuntimeMeta(runtimeName string, profile model.VPNProfileRecord) ProxyRuntimeMeta {
	return ProxyRuntimeMeta{
		Name:       runtimeName,
		Kind:       "vpn",
		Protocol:   model.VPNProtocolDisplayName(profile.Protocol),
		SupportUDP: vpnSupportsUDP(profile),
		Alive:      true,
		GroupName:  GroupNameVPN,
	}
}

func buildVPNStandaloneConfig(enabledVPNs []VPNRuntimeItem) (
	[]map[string]any,
	[]runtimeProxyGroup,
	map[string]ProxyRuntimeMeta,
	[]compiledVPNEntry,
	error,
) {
	usedNames := make(map[string]struct{}, len(enabledVPNs)+24)
	reserveBuiltinGroupNames(usedNames)

	proxies := make([]map[string]any, 0, len(enabledVPNs))
	metaMap := make(map[string]ProxyRuntimeMeta, len(enabledVPNs))
	compiled := make([]compiledVPNEntry, 0, len(enabledVPNs))
	allVPNNames := make([]string, 0, len(enabledVPNs))

	var firstErr error
	for _, item := range enabledVPNs {
		rName := allocateUniqueVPNProxyName(item.Profile, usedNames)
		outMap, err := vpn.BuildOutboundMap(item.Profile, item.Secrets, rName, "")
		if err != nil {
			if firstErr == nil {
				firstErr = err
			}
			continue
		}
		proxies = append(proxies, outMap)
		metaMap[rName] = buildVPNRuntimeMeta(rName, item.Profile)
		compiled = append(compiled, compiledVPNEntry{item: item, runtimeName: rName})
		allVPNNames = append(allVPNNames, rName)
	}

	if len(proxies) == 0 {
		if firstErr != nil {
			return nil, nil, nil, nil, fmt.Errorf("构建 VPN 出站配置失败: %w", firstErr)
		}
		return nil, nil, nil, nil, errors.New("没有可加载的有效 VPN 配置")
	}

	mainMembers := make([]string, 0, 2+len(allVPNNames))
	mainMembers = append(mainMembers, "DIRECT", GroupNameVPN)
	mainMembers = append(mainMembers, allVPNNames...)

	groups := []runtimeProxyGroup{
		{
			Name:    GroupNameMain,
			Type:    "select",
			Proxies: mainMembers,
		},
		{
			Name:    GroupNameVPN,
			Type:    "select",
			Proxies: append([]string(nil), allVPNNames...),
		},
	}

	return proxies, groups, metaMap, compiled, nil
}

func appendVPNOutboundsToConfig(
	proxies []map[string]any,
	groups []runtimeProxyGroup,
	metaMap map[string]ProxyRuntimeMeta,
	enabledVPNs []VPNRuntimeItem,
	primaryGroupName string,
) ([]map[string]any, []runtimeProxyGroup, map[string]ProxyRuntimeMeta, []compiledVPNEntry) {
	if len(enabledVPNs) == 0 {
		return proxies, groups, metaMap, nil
	}
	if metaMap == nil {
		metaMap = make(map[string]ProxyRuntimeMeta, len(proxies)+len(enabledVPNs))
	}

	usedNames := make(map[string]struct{}, len(proxies)+len(groups)+len(enabledVPNs)+24)
	reserveBuiltinGroupNames(usedNames)
	for _, p := range proxies {
		if n := strings.TrimSpace(stringValue(p["name"])); n != "" {
			usedNames[n] = struct{}{}
		}
	}
	for _, g := range groups {
		if n := strings.TrimSpace(g.Name); n != "" {
			usedNames[n] = struct{}{}
		}
	}

	compiled := make([]compiledVPNEntry, 0, len(enabledVPNs))
	vpnGroupMembers := make([]string, 0, len(enabledVPNs))
	for _, item := range enabledVPNs {
		rName := allocateUniqueVPNProxyName(item.Profile, usedNames)
		outMap, err := vpn.BuildOutboundMap(item.Profile, item.Secrets, rName, "")
		if err != nil {
			continue
		}
		proxies = append(proxies, outMap)
		metaMap[rName] = buildVPNRuntimeMeta(rName, item.Profile)
		compiled = append(compiled, compiledVPNEntry{item: item, runtimeName: rName})
		if item.Profile.Routing.IncludeInVPNGroup {
			vpnGroupMembers = append(vpnGroupMembers, rName)
		}
	}

	if len(vpnGroupMembers) == 0 {
		return proxies, groups, metaMap, compiled
	}

	vpnGroupIdx := -1
	for i := range groups {
		if strings.TrimSpace(groups[i].Name) == GroupNameVPN {
			vpnGroupIdx = i
			break
		}
	}
	if vpnGroupIdx >= 0 {
		groups[vpnGroupIdx].Type = "select"
		groups[vpnGroupIdx].Proxies = appendUniqueStrings(groups[vpnGroupIdx].Proxies, vpnGroupMembers...)
	} else {
		vpnGrp := runtimeProxyGroup{
			Name:    GroupNameVPN,
			Type:    "select",
			Proxies: vpnGroupMembers,
		}
		if len(groups) > 0 {
			outGroups := make([]runtimeProxyGroup, 0, len(groups)+1)
			outGroups = append(outGroups, groups[0], vpnGrp)
			outGroups = append(outGroups, groups[1:]...)
			groups = outGroups
		} else {
			groups = append(groups, vpnGrp)
		}
	}

	targetIdx := -1
	for i := range groups {
		if strings.TrimSpace(groups[i].Name) == primaryGroupName && normalizeRuntimeGroupType(groups[i].Type) == "select" {
			targetIdx = i
			break
		}
	}
	if targetIdx < 0 {
		for i := range groups {
			if strings.TrimSpace(groups[i].Name) != GroupNameVPN && normalizeRuntimeGroupType(groups[i].Type) == "select" {
				targetIdx = i
				break
			}
		}
	}
	if targetIdx >= 0 {
		groups[targetIdx].Proxies = appendUniqueStrings(groups[targetIdx].Proxies, GroupNameVPN)
	}

	return proxies, groups, metaMap, compiled
}

func buildSurvivingVPNRulesAndDNS(
	compiled []compiledVPNEntry,
	finalProxies []map[string]any,
) (vpnRules []string, nameserverPolicy map[string]any, fakeIPFilters []string, proxyNames map[string]string, vpnCount int) {
	if len(compiled) == 0 {
		return nil, nil, nil, nil, 0
	}
	finalProxySet := make(map[string]struct{}, len(finalProxies))
	for _, p := range finalProxies {
		if name := strings.TrimSpace(stringValue(p["name"])); name != "" {
			finalProxySet[name] = struct{}{}
		}
	}

	validateAndCanonicalize := func(rawRule string, runtimeTarget string) (string, bool) {
		parts := splitTopLevelCSV(rawRule)
		if len(parts) < 3 {
			return "", false
		}
		rType := strings.ToUpper(strings.TrimSpace(parts[0]))
		payload := strings.TrimSpace(parts[1])
		target := strings.TrimSpace(parts[2])
		if rType == "" || payload == "" {
			return "", false
		}
		if target != runtimeTarget && target != "DIRECT" {
			return "", false
		}
		if _, allowed := allowedOfflineRuleTypes[rType]; !allowed {
			return "", false
		}
		extraParams := make([]string, 0, len(parts)-3)
		for _, ex := range parts[3:] {
			if opt := strings.TrimSpace(ex); opt != "" {
				extraParams = append(extraParams, opt)
			}
		}
		if !validateMihomoOfflineRule(rType, payload, target, extraParams) {
			return "", false
		}
		return strings.Join(append([]string{rType, payload, target}, extraParams...), ","), true
	}

	proxyNames = make(map[string]string, len(compiled))
	policyMap := make(map[string]any)
	var tier1Specific []string
	var tier2Private []string
	var tier3Global []string

	for _, entry := range compiled {
		if _, survived := finalProxySet[entry.runtimeName]; !survived {
			continue
		}
		vpnCount++
		if id := strings.TrimSpace(entry.item.Profile.ID); id != "" {
			proxyNames[id] = entry.runtimeName
		}

		bundle := vpn.BuildRoutingRulesAndDNS(entry.item.Profile, entry.runtimeName)
		for _, rawRule := range bundle.SpecificRules {
			if canonical, ok := validateAndCanonicalize(rawRule, entry.runtimeName); ok {
				tier1Specific = append(tier1Specific, canonical)
			}
		}
		for _, rawRule := range bundle.PrivateRules {
			if canonical, ok := validateAndCanonicalize(rawRule, entry.runtimeName); ok {
				tier2Private = append(tier2Private, canonical)
			}
		}
		for _, rawRule := range bundle.GlobalRules {
			if canonical, ok := validateAndCanonicalize(rawRule, entry.runtimeName); ok {
				tier3Global = append(tier3Global, canonical)
			}
		}
		if len(bundle.FakeIPFilter) > 0 {
			fakeIPFilters = appendUniqueStrings(fakeIPFilters, bundle.FakeIPFilter...)
		}

		if len(bundle.NameserverPolicy) > 0 {
			keys := make([]string, 0, len(bundle.NameserverPolicy))
			for k := range bundle.NameserverPolicy {
				keys = append(keys, k)
			}
			sort.Strings(keys)
			for _, domainKey := range keys {
				servers := bundle.NameserverPolicy[domainKey]
				if len(servers) == 0 {
					continue
				}
				if _, claimed := policyMap[domainKey]; claimed {
					continue
				}
				if len(servers) == 1 {
					policyMap[domainKey] = servers[0]
				} else {
					cp := append([]string(nil), servers...)
					policyMap[domainKey] = cp
				}
			}
		}
	}

	// Assemble strictly in Tier 1 (all tunnels' specific domains/CIDRs/excludes)
	// -> Tier 2 (private RFC1918 takeover)
	// -> Tier 3 (mandatory loopback/link-local/multicast DIRECT guardrails + global NETWORK TCP/UDP).
	seenRule := make(map[string]struct{}, len(tier1Specific)+len(tier2Private)+len(tier3Global)+8)
	appendTier := func(items []string) {
		for _, canonical := range items {
			if _, dup := seenRule[canonical]; dup {
				continue
			}
			seenRule[canonical] = struct{}{}
			vpnRules = append(vpnRules, canonical)
		}
	}
	appendTier(tier1Specific)
	appendTier(tier2Private)
	if len(tier3Global) > 0 {
		for _, rawSafety := range vpn.GlobalSafetyDirectRules() {
			if canonical, ok := validateAndCanonicalize(rawSafety, "DIRECT"); ok {
				if _, dup := seenRule[canonical]; !dup {
					seenRule[canonical] = struct{}{}
					vpnRules = append(vpnRules, canonical)
				}
			}
		}
		appendTier(tier3Global)
	}

	if len(policyMap) > 0 {
		nameserverPolicy = policyMap
	}
	if len(proxyNames) == 0 {
		proxyNames = nil
	}
	return vpnRules, nameserverPolicy, fakeIPFilters, proxyNames, vpnCount
}

func cloneDirectRawConfig(n model.ProxyNode, finalName string) map[string]any {
	var raw map[string]any
	if n.RawConfig != nil {
		if m, ok := deepCloneValue(n.RawConfig).(map[string]any); ok {
			raw = m
		}
	}
	if raw == nil {
		raw = make(map[string]any, 6)
	}
	raw["name"] = finalName
	if _, ok := raw["type"]; !ok && n.Type != "" {
		raw["type"] = n.Type
	}
	if _, ok := raw["server"]; !ok && n.Server != "" {
		raw["server"] = n.Server
	}
	if _, ok := raw["port"]; !ok && n.Port > 0 {
		raw["port"] = n.Port
	}
	if _, ok := raw["udp"]; !ok && n.SupportUDP {
		raw["udp"] = true
	}
	delete(raw, "dialer-proxy")
	return sanitizeRawProxy(raw)
}

func sanitizeRawProxy(raw map[string]any) map[string]any {
	if raw == nil {
		return nil
	}
	clean := cleanMapRecursive(raw)
	if tp, ok := clean["type"].(string); ok {
		norm := strings.ToLower(strings.TrimSpace(tp))
		switch norm {
		case "hy2":
			norm = "hysteria2"
		case "wg":
			norm = "wireguard"
		case "shadowsocks":
			norm = "ss"
		case "shadowsocksr":
			norm = "ssr"
		}
		clean["type"] = norm
	}
	if port, ok := clean["port"]; ok {
		switch p := port.(type) {
		case float64:
			clean["port"] = int(p)
		case int64:
			clean["port"] = int(p)
		case uint64:
			clean["port"] = int(p)
		}
	}
	if dp, ok := clean["dialer-proxy"].(string); ok && strings.TrimSpace(dp) == "" {
		delete(clean, "dialer-proxy")
	}
	return clean
}

func isMinimalProxyValid(raw map[string]any) bool {
	if len(raw) == 0 {
		return false
	}
	if strings.TrimSpace(stringValue(raw["name"])) == "" {
		return false
	}
	tp := strings.ToLower(strings.TrimSpace(stringValue(raw["type"])))
	if tp == "" {
		return false
	}
	switch tp {
	case "easytier", "tailscale", "zerotier":
		return true
	case "wireguard", "wg":
		if strings.TrimSpace(stringValue(raw["server"])) != "" {
			return true
		}
		return hasValidWireGuardPeers(raw["peers"])
	}
	return strings.TrimSpace(stringValue(raw["server"])) != ""
}

func hasValidWireGuardPeers(v any) bool {
	switch peers := v.(type) {
	case []map[string]any:
		for _, p := range peers {
			if strings.TrimSpace(stringValue(p["server"])) != "" {
				return true
			}
		}
	case []any:
		for _, item := range peers {
			if p, ok := item.(map[string]any); ok && strings.TrimSpace(stringValue(p["server"])) != "" {
				return true
			}
		}
	}
	return false
}

func isTrivialGroupSelfLoop(proxyName, groupName string, groupMembers map[string][]string) bool {
	if groupName == GroupNameVPN {
		return true
	}
	members, ok := groupMembers[groupName]
	if !ok || len(members) == 0 {
		return true
	}
	return len(members) == 1 && members[0] == proxyName
}

func hasDialerProxyCycle(start string, dialerOf map[string]string) bool {
	visited := map[string]struct{}{start: {}}
	curr := dialerOf[start]
	for curr != "" {
		if _, seen := visited[curr]; seen {
			return true
		}
		visited[curr] = struct{}{}
		curr = dialerOf[curr]
	}
	return false
}

func splitTopLevelCSV(line string) []string {
	parts := make([]string, 0, 4)
	depth := 0
	start := 0
	for i := 0; i < len(line); i++ {
		switch line[i] {
		case '(':
			depth++
		case ')':
			if depth > 0 {
				depth--
			}
		case ',':
			if depth == 0 {
				parts = append(parts, strings.TrimSpace(line[start:i]))
				start = i + 1
			}
		}
	}
	parts = append(parts, strings.TrimSpace(line[start:]))
	return parts
}

func containsGeoIPRule(rules []string) bool {
	for _, r := range rules {
		upper := strings.ToUpper(strings.TrimSpace(r))
		if strings.HasPrefix(upper, "GEOIP,") || strings.HasPrefix(upper, "SRC-GEOIP,") {
			return true
		}
	}
	return false
}

func compactUpperRuleExpr(expr string) string {
	var b strings.Builder
	b.Grow(len(expr))
	for _, r := range expr {
		if unicode.IsSpace(r) {
			continue
		}
		b.WriteRune(unicode.ToUpper(r))
	}
	return b.String()
}

func hasBalancedRuleParens(expr string) bool {
	depth := 0
	sawParen := false
	for _, r := range expr {
		switch r {
		case '(':
			depth++
			sawParen = true
		case ')':
			depth--
			if depth < 0 {
				return false
			}
		}
	}
	return sawParen && depth == 0
}

func isValidOfflineGeoIPRule(payload string, extraParams []string) bool {
	if payload == "" {
		return false
	}
	for _, r := range payload {
		if unicode.IsSpace(r) || r == ',' {
			return false
		}
	}
	for _, p := range extraParams {
		switch strings.ToLower(strings.TrimSpace(p)) {
		case "no-resolve", "src":
		default:
			return false
		}
	}
	return true
}

func validateMihomoOfflineRule(rType, payload, target string, extraParams []string) (valid bool) {
	defer func() {
		if rec := recover(); rec != nil {
			valid = false
		}
	}()
	switch rType {
	case "IP-CIDR", "IP-CIDR6", "SRC-IP-CIDR":
		if _, err := netip.ParsePrefix(payload); err != nil {
			return false
		}
	}
	parsed, err := mihomorules.ParseRule(rType, payload, target, extraParams, nil)
	if err != nil || parsed == nil {
		return false
	}
	if len(parsed.ProviderNames()) > 0 {
		return false
	}
	return true
}

func appendUniqueStrings(dst []string, items ...string) []string {
	seen := make(map[string]struct{}, len(dst)+len(items))
	out := make([]string, 0, len(dst)+len(items))
	for _, s := range dst {
		if _, dup := seen[s]; !dup {
			seen[s] = struct{}{}
			out = append(out, s)
		}
	}
	for _, s := range items {
		if _, dup := seen[s]; !dup {
			seen[s] = struct{}{}
			out = append(out, s)
		}
	}
	return out
}

func cleanMapRecursive(m map[string]any) map[string]any {
	out := make(map[string]any, len(m))
	for k, v := range m {
		if v == nil {
			continue
		}
		switch val := v.(type) {
		case map[string]any:
			sub := cleanMapRecursive(val)
			if len(sub) > 0 {
				out[k] = sub
			}
		case map[any]any:
			conv := make(map[string]any, len(val))
			for sk, sv := range val {
				conv[fmt.Sprint(sk)] = sv
			}
			sub := cleanMapRecursive(conv)
			if len(sub) > 0 {
				out[k] = sub
			}
		case []any:
			arr := make([]any, 0, len(val))
			for _, elem := range val {
				if elem == nil {
					continue
				}
				if subMap, ok := elem.(map[string]any); ok {
					arr = append(arr, cleanMapRecursive(subMap))
				} else {
					arr = append(arr, elem)
				}
			}
			if len(arr) > 0 {
				out[k] = arr
			}
		default:
			out[k] = v
		}
	}
	return out
}

func deepCloneValue(v any) any {
	switch val := v.(type) {
	case map[string]any:
		cp := make(map[string]any, len(val))
		for k, item := range val {
			cp[k] = deepCloneValue(item)
		}
		return cp
	case map[any]any:
		cp := make(map[string]any, len(val))
		for k, item := range val {
			cp[fmt.Sprint(k)] = deepCloneValue(item)
		}
		return cp
	case []any:
		cp := make([]any, len(val))
		for i, item := range val {
			cp[i] = deepCloneValue(item)
		}
		return cp
	case []string:
		cp := make([]string, len(val))
		copy(cp, val)
		return cp
	default:
		return v
	}
}

func ensureUniqueName(base string, used map[string]struct{}) string {
	name := strings.TrimSpace(base)
	if name == "" {
		name = "节点"
	}
	if _, exists := used[name]; !exists {
		used[name] = struct{}{}
		return name
	}
	for i := 2; ; i++ {
		candidate := fmt.Sprintf("%s #%d", name, i)
		if _, exists := used[candidate]; !exists {
			used[candidate] = struct{}{}
			return candidate
		}
	}
}

func stringValue(v any) string {
	s, _ := v.(string)
	return s
}

func marshalYAML2Indent(v any) ([]byte, error) {
	var buf bytes.Buffer
	enc := yaml.NewEncoder(&buf)
	enc.SetIndent(2)
	if err := enc.Encode(v); err != nil {
		_ = enc.Close()
		return nil, err
	}
	if err := enc.Close(); err != nil {
		return nil, err
	}
	return unescapeYAMLUnicodeScalars(buf.Bytes()), nil
}

func unescapeYAMLUnicodeScalars(src []byte) []byte {
	if !bytes.Contains(src, []byte(`\U000`)) {
		return src
	}
	out := make([]byte, 0, len(src))
	for i := 0; i < len(src); {
		if src[i] == '\\' && i+10 <= len(src) && src[i+1] == 'U' {
			backslashes := 0
			for j := i - 1; j >= 0 && src[j] == '\\'; j-- {
				backslashes++
			}
			if backslashes%2 == 0 {
				if code, err := strconv.ParseUint(string(src[i+2:i+10]), 16, 32); err == nil {
					r := rune(code)
					if r >= 0x10000 && r <= 0x10FFFF && utf8.ValidRune(r) && !unicode.IsControl(r) {
						var enc [utf8.UTFMax]byte
						n := utf8.EncodeRune(enc[:], r)
						out = append(out, enc[:n]...)
						i += 10
						continue
					}
				}
			}
		}
		out = append(out, src[i])
		i++
	}
	return out
}
