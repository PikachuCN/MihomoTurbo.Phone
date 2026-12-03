package proxycore

import (
	"context"
	"net"
	"net/netip"
	"strings"
	"time"

	"github.com/metacubex/mihomo/adapter/outboundgroup"
	"github.com/metacubex/mihomo/component/mmdb"
	"github.com/metacubex/mihomo/component/resolver"
	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/tunnel"

	"mihomoturbo-phone/core/model"
	"mihomoturbo-phone/core/subscription"
)

// PrimaryGroupName returns the active primary proxy group name ("节点选择" in smart mode,
// or the first selectable group in subscription template mode).
func (m *Manager) PrimaryGroupName() string {
	m.stateMu.RLock()
	built := m.built
	m.stateMu.RUnlock()
	return primaryGroupNameForBuilt(built)
}

// EffectiveGroupChain unwraps groupName recursively to its effective leaf proxy name
// along with the full resolution chain (from groupName to leaf).
func (m *Manager) EffectiveGroupChain(groupName string) (leaf string, chains []string, exists bool) {
	group := strings.TrimSpace(groupName)
	if group == "" {
		return "", nil, false
	}

	if m.IsRunning() {
		proxies := tunnel.Proxies()
		return resolveChainFromProxyMap(proxies, group)
	}

	m.stateMu.RLock()
	selected := make(map[string]string, len(m.activeCfg.SelectedNodes))
	for k, v := range m.activeCfg.SelectedNodes {
		selected[k] = v
	}
	built := cloneBuiltSnapshot(m.built)
	m.stateMu.RUnlock()

	hasInBuilt := built != nil && len(built.GroupMembers[group]) > 0
	_, hasInSel := selected[group]
	if !hasInBuilt && !hasInSel {
		return "", nil, false
	}

	visited := make(map[string]struct{}, 16)
	curr := group
	chains = make([]string, 0, 4)
	for depth := 0; depth < 16; depth++ {
		if _, dup := visited[curr]; dup {
			break
		}
		visited[curr] = struct{}{}
		chains = append(chains, curr)

		var next string
		if sel := strings.TrimSpace(selected[curr]); sel != "" {
			next = sel
		} else if built != nil {
			if members := built.GroupMembers[curr]; len(members) > 0 {
				next = strings.TrimSpace(members[0])
			}
		}
		if next == "" {
			break
		}
		curr = next
		// Stop if curr is not itself another group.
		if built != nil {
			if _, isSubGroup := built.GroupMembers[curr]; !isSubGroup {
				chains = append(chains, curr)
				break
			}
		} else if _, isSubSel := selected[curr]; !isSubSel {
			chains = append(chains, curr)
			break
		}
	}

	if len(chains) == 0 {
		return "", nil, false
	}
	return chains[len(chains)-1], chains, true
}

// HasAutoSwitchGroups reports whether the active runtime or most recently compiled config
// contains any automatic proxy switching group (URLTest, Fallback, or LoadBalance).
func (m *Manager) HasAutoSwitchGroups() bool {
	if m.IsRunning() {
		proxies := tunnel.Proxies()
		for name, p := range proxies {
			if name == "GLOBAL" || p == nil {
				continue
			}
			switch p.Type() {
			case constant.URLTest, constant.Fallback, constant.LoadBalance:
				return true
			}
		}
		return false
	}

	m.stateMu.RLock()
	built := m.built
	if built != nil && len(built.GroupTypes) > 0 {
		for _, gt := range built.GroupTypes {
			switch strings.ToLower(strings.TrimSpace(gt)) {
			case "url-test", "urltest", "fallback", "load-balance", "loadbalance":
				m.stateMu.RUnlock()
				return true
			}
		}
	}
	m.stateMu.RUnlock()
	return false
}

// LookupRuntimeProxy locates an active Mihomo constant.Proxy while running by exact runtime name,
// persisted NodeID/VPN profile ID, or cleaned display name.
func (m *Manager) LookupRuntimeProxy(name string, nodeID string) (constant.Proxy, string, bool) {
	if !m.IsRunning() {
		return nil, "", false
	}
	trimmedName := strings.TrimSpace(name)
	trimmedID := strings.TrimSpace(nodeID)
	if trimmedName == "" && trimmedID == "" {
		return nil, "", false
	}

	var candidateNames []string
	appendCand := func(c string) {
		c = strings.TrimSpace(c)
		if c == "" {
			return
		}
		for _, existing := range candidateNames {
			if existing == c {
				return
			}
		}
		candidateNames = append(candidateNames, c)
	}

	// Resolve runtime name hints from m.built without holding coreMu.
	m.stateMu.RLock()
	if m.built != nil {
		if trimmedID != "" {
			if vpnName, ok := m.built.VPNProxyNames[trimmedID]; ok {
				appendCand(vpnName)
			}
			for runtimeName, meta := range m.built.ProxyMeta {
				if meta.NodeID == trimmedID {
					appendCand(runtimeName)
				}
			}
		}
		if trimmedName != "" {
			if _, ok := m.built.ProxyMeta[trimmedName]; ok {
				appendCand(trimmedName)
			}
			cleanTarget := subscription.CleanNodeDisplayName(trimmedName)
			for runtimeName := range m.built.ProxyMeta {
				if strings.EqualFold(runtimeName, trimmedName) ||
					(cleanTarget != "" && strings.EqualFold(subscription.CleanNodeDisplayName(runtimeName), cleanTarget)) {
					appendCand(runtimeName)
				}
			}
		}
	}
	m.stateMu.RUnlock()

	if trimmedName != "" {
		appendCand(trimmedName)
	}

	m.coreMu.Lock()
	defer m.coreMu.Unlock()
	if !m.IsRunning() {
		return nil, "", false
	}
	proxies := tunnel.Proxies()
	if len(proxies) == 0 {
		return nil, "", false
	}

	for _, cand := range candidateNames {
		if p, ok := proxies[cand]; ok && p != nil {
			return p, cand, true
		}
	}

	if trimmedName != "" {
		cleanTarget := subscription.CleanNodeDisplayName(trimmedName)
		for runtimeName, p := range proxies {
			if p == nil {
				continue
			}
			if _, isPG := p.Adapter().(outboundgroup.ProxyGroup); isPG {
				continue
			}
			if strings.EqualFold(runtimeName, trimmedName) ||
				(cleanTarget != "" && strings.EqualFold(subscription.CleanNodeDisplayName(runtimeName), cleanTarget)) {
				return p, runtimeName, true
			}
		}
	}

	return nil, "", false
}

// MatchRoute evaluates Mihomo's live routing mode, rules, and proxy groups against host:port
// without establishing an outbound connection. IP resolution is performed lazily only when
// an IP/GEOIP rule without no-resolve requires it.
func (m *Manager) MatchRoute(ctx context.Context, host string, port uint16) model.RouteMatchInfo {
	cleanHost := strings.TrimSpace(host)
	cleanHost = strings.TrimPrefix(cleanHost, "[")
	cleanHost = strings.TrimSuffix(cleanHost, "]")
	cleanHost = strings.TrimSuffix(cleanHost, ".")
	if port == 0 {
		port = 443
	}

	if !m.IsRunning() {
		m.stateMu.RLock()
		mode := strings.ToLower(strings.TrimSpace(m.activeCfg.Mode))
		m.stateMu.RUnlock()
		if mode == "" {
			mode = "rule"
		}
		return model.RouteMatchInfo{
			Mode:        mode,
			RuleType:    "STOPPED",
			RuleDisplay: "内核未运行",
			TargetGroup: "DIRECT",
			Outbound:    "DIRECT",
			Chains:      []string{"DIRECT"},
			Action:      "direct",
		}
	}

	tm := tunnel.Mode()
	modeStr := strings.ToLower(strings.TrimSpace(tm.String()))
	if modeStr == "" {
		modeStr = "rule"
	}
	proxies := tunnel.Proxies()

	switch tm {
	case tunnel.Direct:
		return model.RouteMatchInfo{
			Mode:        "direct",
			RuleType:    "DIRECT",
			RuleDisplay: "直连模式",
			TargetGroup: "DIRECT",
			Outbound:    "DIRECT",
			Chains:      []string{"DIRECT"},
			Action:      "direct",
		}

	case tunnel.Global:
		leaf, chains, ok := resolveChainFromProxyMap(proxies, "GLOBAL")
		if !ok || leaf == "" {
			leaf = "DIRECT"
			chains = []string{"GLOBAL", "DIRECT"}
		}
		return model.RouteMatchInfo{
			Mode:        "global",
			RuleType:    "GLOBAL",
			RuleDisplay: "全局模式",
			TargetGroup: "GLOBAL",
			Outbound:    leaf,
			Chains:      chains,
			Action:      routeActionForOutbound(leaf),
		}
	}

	meta := &constant.Metadata{
		NetWork: constant.TCP,
		Type:    constant.INNER,
		DstPort: port,
	}
	if ip, err := netip.ParseAddr(cleanHost); err == nil {
		meta.DstIP = ip.Unmap()
	} else {
		meta.Host = strings.ToLower(cleanHost)
	}

	resolved := false
	if meta.Host != "" && !meta.Resolved() {
		if node, ok := resolver.DefaultHosts.Search(meta.Host, false); ok && node != nil {
			if ip, err := node.RandIP(); err == nil && ip.IsValid() {
				meta.DstIP = ip.Unmap()
				resolved = true
			}
		}
	}

	baseCtx := ctx
	if baseCtx == nil {
		baseCtx = context.Background()
	}

	helper := constant.RuleMatchHelper{
		ResolveIP: func() {
			if resolved || meta.Host == "" || meta.Resolved() {
				return
			}
			resolved = true
			defer func() { _ = recover() }()
			dnsCtx, cancel := context.WithTimeout(baseCtx, 2*time.Second)
			defer cancel()
			if ip, err := resolver.ResolveIP(dnsCtx, meta.Host); err == nil && ip.IsValid() {
				meta.DstIP = ip.Unmap()
			}
		},
		CheckPassRule: func(adapterName string) bool {
			ada, ok := proxies[adapterName]
			if !ok || ada == nil {
				return false
			}
			for a := ada; a != nil; a = a.Unwrap(meta, false) {
				if a.Type() == constant.PassRule {
					return true
				}
			}
			return false
		},
	}

	rules := tunnel.Rules()
	for _, rule := range rules {
		if rule == nil {
			continue
		}
		if rw, ok := rule.(constant.RuleWrapper); ok && rw.IsDisabled() {
			continue
		}
		matched, adapterName := safeRuleMatch(rule, meta, helper)
		if !matched {
			continue
		}
		ada, ok := proxies[adapterName]
		if !ok || ada == nil {
			continue
		}

		shouldPass := false
		for a := ada; a != nil; a = a.Unwrap(meta, false) {
			if a.Type() == constant.Pass {
				shouldPass = true
				break
			}
		}
		if shouldPass {
			continue
		}

		leaf, chains, okChain := resolveChainFromProxyMap(proxies, adapterName)
		if !okChain || leaf == "" {
			leaf = adapterName
			chains = []string{adapterName}
		}

		ruleType := formatRuleTypeUpper(rule.RuleType())
		rulePayload := strings.TrimSpace(rule.Payload())
		ruleDisplay := ruleType
		if rulePayload != "" {
			ruleDisplay = ruleType + "," + rulePayload
		}

		return model.RouteMatchInfo{
			Mode:        modeStr,
			RuleType:    ruleType,
			RulePayload: rulePayload,
			RuleDisplay: ruleDisplay,
			TargetGroup: adapterName,
			Outbound:    leaf,
			Chains:      chains,
			Action:      routeActionForOutbound(leaf),
		}
	}

	return model.RouteMatchInfo{
		Mode:        modeStr,
		RuleType:    "DEFAULT",
		RuleDisplay: "默认直连",
		TargetGroup: "DIRECT",
		Outbound:    "DIRECT",
		Chains:      []string{"DIRECT"},
		Action:      "direct",
	}
}

// LookupCountryCodeOffline resolves a normalized 2-letter ISO country code from the local
// verified Country.mmdb database. It safely verifies the file before accessing mmdb.IPInstance
// so a missing or corrupt database never triggers mihomo's log.Fatalln.
func (m *Manager) LookupCountryCodeOffline(ipStr string) (code string) {
	ip := net.ParseIP(strings.TrimSpace(ipStr))
	if ip == nil {
		return ""
	}
	mmdbPath := strings.TrimSpace(constant.Path.MMDB())
	if mmdbPath == "" || !mmdb.Verify(mmdbPath) {
		return ""
	}
	defer func() {
		if rec := recover(); rec != nil {
			code = ""
		}
	}()
	reader := mmdb.IPInstance()
	if reader.Reader == nil {
		return ""
	}
	for _, rawCode := range reader.LookupCode(ip) {
		if norm := model.NormalizeCountryCode(rawCode); norm != "" {
			return norm
		}
	}
	return ""
}

func safeRuleMatch(rule constant.Rule, meta *constant.Metadata, helper constant.RuleMatchHelper) (matched bool, adapterName string) {
	defer func() {
		if rec := recover(); rec != nil {
			matched = false
			adapterName = ""
		}
	}()
	return rule.Match(meta, helper)
}

func resolveChainFromProxyMap(proxies map[string]constant.Proxy, startName string) (leaf string, chains []string, exists bool) {
	curr := strings.TrimSpace(startName)
	if curr == "" || len(proxies) == 0 {
		return "", nil, false
	}
	if _, ok := proxies[curr]; !ok {
		return "", nil, false
	}
	visited := make(map[string]struct{}, 16)
	chains = make([]string, 0, 4)
	for depth := 0; depth < 16; depth++ {
		if _, dup := visited[curr]; dup {
			break
		}
		visited[curr] = struct{}{}
		chains = append(chains, curr)

		p, ok := proxies[curr]
		if !ok || p == nil {
			break
		}
		pg, isGroup := p.Adapter().(outboundgroup.ProxyGroup)
		if !isGroup {
			return curr, chains, true
		}
		next := strings.TrimSpace(pg.Now())
		if next == "" {
			return curr, chains, true
		}
		curr = next
	}
	if len(chains) == 0 {
		return "", nil, false
	}
	return chains[len(chains)-1], chains, true
}

func routeActionForOutbound(outbound string) string {
	switch strings.ToUpper(strings.TrimSpace(outbound)) {
	case "", "DIRECT":
		return "direct"
	case "REJECT", "REJECT-DROP":
		return "reject"
	default:
		return "proxy"
	}
}

func formatRuleTypeUpper(rt constant.RuleType) string {
	switch rt {
	case constant.Domain:
		return "DOMAIN"
	case constant.DomainSuffix:
		return "DOMAIN-SUFFIX"
	case constant.DomainKeyword:
		return "DOMAIN-KEYWORD"
	case constant.DomainRegex:
		return "DOMAIN-REGEX"
	case constant.DomainWildcard:
		return "DOMAIN-WILDCARD"
	case constant.GEOSITE:
		return "GEOSITE"
	case constant.GEOIP:
		return "GEOIP"
	case constant.SrcGEOIP:
		return "SRC-GEOIP"
	case constant.IPASN:
		return "IP-ASN"
	case constant.SrcIPASN:
		return "SRC-IP-ASN"
	case constant.IPCIDR:
		return "IP-CIDR"
	case constant.SrcIPCIDR:
		return "SRC-IP-CIDR"
	case constant.IPSuffix:
		return "IP-SUFFIX"
	case constant.SrcIPSuffix:
		return "SRC-IP-SUFFIX"
	case constant.SrcPort:
		return "SRC-PORT"
	case constant.DstPort:
		return "DST-PORT"
	case constant.InPort:
		return "IN-PORT"
	case constant.InUser:
		return "IN-USER"
	case constant.InName:
		return "IN-NAME"
	case constant.InType:
		return "IN-TYPE"
	case constant.ProcessName:
		return "PROCESS-NAME"
	case constant.ProcessPath:
		return "PROCESS-PATH"
	case constant.RuleSet:
		return "RULE-SET"
	case constant.Network:
		return "NETWORK"
	case constant.DSCP:
		return "DSCP"
	case constant.Uid:
		return "UID"
	case constant.SubRules:
		return "SUB-RULE"
	case constant.MATCH:
		return "MATCH"
	case constant.AND:
		return "AND"
	case constant.OR:
		return "OR"
	case constant.NOT:
		return "NOT"
	default:
		return strings.ToUpper(strings.TrimSpace(rt.String()))
	}
}
