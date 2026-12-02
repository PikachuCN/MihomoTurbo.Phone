package vpn

import (
	"fmt"
	"net/netip"
	"regexp"
	"slices"
	"strings"
	"sync"
	"time"

	"mihomoturbo-phone/core/model"
)

const statusThrottleInterval = 350 * time.Millisecond

var (
	reLogPrefix       = regexp.MustCompile(`^\[(Tailscale|ZeroTier|EasyTier|WG|WireGuard|OpenVPN|Masque|MASQUE|TrustTunnel|SSH)\]\((.+?)\)\s*(.*)$`)
	reHTTPURL         = regexp.MustCompile(`https?://[^\s"'<>]+`)
	reZTNodeInitAuth  = regexp.MustCompile(`node\s+([0-9a-fA-F]{10})\s+initialized;\s*authorize this ID on network`)
	reZTNodeInitPlain = regexp.MustCompile(`node\s+([0-9a-fA-F]{10})\s+initialized`)
	reZTAuthURL       = regexp.MustCompile(`complete login at\s+(https?://[^\s"'<>]+)`)
	reZTJoinedNetwork = regexp.MustCompile(`^(?:joined|updated)\s+network\s+[0-9a-fA-F]{16}\b.*addresses=\[(.*?)\]\s+routes=\[(.*?)\]`)
	reCIDRToken       = regexp.MustCompile(`[0-9a-fA-F:.]+/\d{1,3}`)
	reETRunning       = regexp.MustCompile(`instance\s+(\S+)\s+running`)
	reETPeerEvent     = regexp.MustCompile(`^(peer_added|peer_removed):\s*(.+)$`)
)

// StatusTracker consumes Mihomo log events and probe results to track real-time VPN tunnel state,
// extracting Tailscale login URLs, ZeroTier 10-char Node IDs & SSO links, and EasyTier instance/peer updates.
type StatusTracker struct {
	mu            sync.RWMutex
	byID          map[string]model.VPNRuntimeInfo
	nameToID      map[string]string
	idToName      map[string]string
	lastEmit      map[string]time.Time
	onUpdate      func(model.VPNStatusUpdate)
	onOpenVPNPush func(profileID string, push model.VPNPushedState)
}

// NewStatusTracker creates a thread-safe StatusTracker with an optional throttled update callback.
func NewStatusTracker(onUpdate func(model.VPNStatusUpdate)) *StatusTracker {
	return &StatusTracker{
		byID:     make(map[string]model.VPNRuntimeInfo),
		nameToID: make(map[string]string),
		idToName: make(map[string]string),
		lastEmit: make(map[string]time.Time),
		onUpdate: onUpdate,
	}
}

// SetOnUpdate replaces the update notification callback.
func (t *StatusTracker) SetOnUpdate(fn func(model.VPNStatusUpdate)) {
	t.mu.Lock()
	t.onUpdate = fn
	t.mu.Unlock()
}

// SetOnOpenVPNPush registers a callback invoked whenever an OpenVPN handshake complete log yields PUSH_REPLY state.
func (t *StatusTracker) SetOnOpenVPNPush(fn func(profileID string, push model.VPNPushedState)) {
	t.mu.Lock()
	t.onOpenVPNPush = fn
	t.mu.Unlock()
}

// SyncProfiles aligns tracked profile IDs and active runtime proxy names after profile save or core reload.
func (t *StatusTracker) SyncProfiles(profiles []model.VPNProfileRecord, runtimeNames map[string]string, coreRunning bool) {
	now := time.Now().Format(time.RFC3339)
	t.mu.Lock()

	newNameToID := make(map[string]string, len(runtimeNames))
	newIDToName := make(map[string]string, len(runtimeNames))
	validIDs := make(map[string]struct{}, len(profiles))
	var pending []model.VPNStatusUpdate

	for _, p := range profiles {
		validIDs[p.ID] = struct{}{}
		cur := cloneRuntimeInfo(t.byID[p.ID])
		prev := cloneRuntimeInfo(cur)

		if !p.Enabled {
			cur.State = model.VPNStateDisabled
			cur.RuntimeProxyName = ""
			cur.AuthURL = ""
			cur.EasyTierInstanceID = ""
			cur.PeerSummary = ""
			cur.AssignedIPs = nil
			cur.PushedRoutes = nil
			cur.PushedDNS = nil
			cur.PushedRedirectGateway = false
			cur.LastMessage = ""
		} else if !coreRunning {
			cur.State = model.VPNStateIdle
			cur.RuntimeProxyName = ""
			cur.AuthURL = ""
			cur.AssignedIPs = nil
			cur.PushedRoutes = nil
			cur.PushedDNS = nil
			cur.PushedRedirectGateway = false
		} else {
			rName := strings.TrimSpace(runtimeNames[p.ID])
			if rName == "" {
				rName = strings.TrimSpace(p.Name)
			}
			newNameToID[rName] = p.ID
			newIDToName[p.ID] = rName
			nameChanged := cur.RuntimeProxyName != rName
			cur.RuntimeProxyName = rName
			if cur.State == "" || cur.State == model.VPNStateDisabled || nameChanged {
				cur.State = model.VPNStateIdle
				if nameChanged {
					cur.AuthURL = ""
				}
			}
		}

		if !runtimeInfoEqual(cur, prev) {
			cur.UpdatedAt = now
			t.byID[p.ID] = cur
			pending = append(pending, model.VPNStatusUpdate{
				ProfileID: p.ID,
				Runtime:   cloneRuntimeInfo(cur),
				Timestamp: now,
			})
		} else if _, exists := t.byID[p.ID]; !exists {
			cur.UpdatedAt = now
			t.byID[p.ID] = cur
		}
	}

	for id := range t.byID {
		if _, ok := validIDs[id]; !ok {
			delete(t.byID, id)
			delete(t.lastEmit, id)
		}
	}
	t.nameToID = newNameToID
	t.idToName = newIDToName
	cb := t.onUpdate
	t.mu.Unlock()

	if cb != nil {
		for _, upd := range pending {
			cb(upd)
		}
	}
}

// MarkStopped transitions all active/enabled VPN profiles to idle when the embedded Mihomo runtime stops.
func (t *StatusTracker) MarkStopped() {
	now := time.Now().Format(time.RFC3339)
	t.mu.Lock()
	t.nameToID = make(map[string]string)
	t.idToName = make(map[string]string)
	var pending []model.VPNStatusUpdate

	for id, raw := range t.byID {
		cur := cloneRuntimeInfo(raw)
		if cur.State == model.VPNStateDisabled {
			continue
		}
		prev := cloneRuntimeInfo(cur)
		cur.State = model.VPNStateIdle
		cur.RuntimeProxyName = ""
		cur.AuthURL = ""
		cur.EasyTierInstanceID = ""
		cur.AssignedIPs = nil
		cur.PushedRoutes = nil
		cur.PushedDNS = nil
		cur.PushedRedirectGateway = false
		if !runtimeInfoEqual(cur, prev) {
			cur.UpdatedAt = now
			t.byID[id] = cur
			pending = append(pending, model.VPNStatusUpdate{
				ProfileID: id,
				Runtime:   cloneRuntimeInfo(cur),
				Timestamp: now,
			})
		}
	}
	cb := t.onUpdate
	t.mu.Unlock()

	if cb != nil {
		for _, upd := range pending {
			cb(upd)
		}
	}
}

// ResetProfile clears auth URL, ZeroTier node ID, EasyTier instance metadata, and error status after state reset.
func (t *StatusTracker) ResetProfile(profileID string) {
	profileID = strings.TrimSpace(profileID)
	if profileID == "" {
		return
	}
	now := time.Now().Format(time.RFC3339)
	t.mu.Lock()
	cur := cloneRuntimeInfo(t.byID[profileID])
	if cur.State != model.VPNStateDisabled {
		cur.State = model.VPNStateIdle
	}
	cur.AuthURL = ""
	cur.ZeroTierNodeID = ""
	cur.EasyTierInstanceID = ""
	cur.PeerSummary = ""
	cur.AssignedIPs = nil
	cur.PushedRoutes = nil
	cur.PushedDNS = nil
	cur.PushedRedirectGateway = false
	cur.LastProbeOK = false
	cur.LastProbeMode = ""
	cur.LastProbeRTTMs = 0
	cur.LastProbeTarget = ""
	cur.LastProbeError = ""
	cur.LastProbeAt = ""
	cur.LastMessage = "状态目录已重置，请重新连接并完成授权"
	cur.UpdatedAt = now
	t.byID[profileID] = cur
	cb := t.onUpdate
	t.mu.Unlock()

	if cb != nil {
		cb(model.VPNStatusUpdate{
			ProfileID: profileID,
			Runtime:   cloneRuntimeInfo(cur),
			Timestamp: now,
		})
	}
}

// RecordOpenVPNPush updates live runtime push fields after an explicit sync_vpn_pushed_routes handshake.
func (t *StatusTracker) RecordOpenVPNPush(profileID string, push model.VPNPushedState) {
	profileID = strings.TrimSpace(profileID)
	if profileID == "" {
		return
	}
	norm := NormalizePushedState(push)
	now := time.Now().Format(time.RFC3339)

	t.mu.Lock()
	cur := cloneRuntimeInfo(t.byID[profileID])
	cur.AssignedIPs = append([]string(nil), norm.AssignedIPs...)
	cur.PushedRoutes = append([]string(nil), norm.Routes...)
	cur.PushedDNS = append([]string(nil), norm.DNS...)
	cur.PushedRedirectGateway = norm.RedirectGateway
	cur.LastMessage = formatOpenVPNHandshakeSummary(norm)
	cur.UpdatedAt = now
	t.byID[profileID] = cur
	cb := t.onUpdate
	t.mu.Unlock()

	if cb != nil {
		cb(model.VPNStatusUpdate{
			ProfileID: profileID,
			Runtime:   cloneRuntimeInfo(cur),
			Timestamp: now,
		})
	}
}

// RecordProbe stores the latest probe measurement for profileID and broadcasts an update.
func (t *StatusTracker) RecordProbe(profileID string, res model.VPNProbeResult) {
	profileID = strings.TrimSpace(profileID)
	if profileID == "" {
		return
	}
	now := time.Now().Format(time.RFC3339)
	testedAt := res.TestedAt
	if testedAt == "" {
		testedAt = now
	}

	t.mu.Lock()
	cur := cloneRuntimeInfo(t.byID[profileID])
	cur.LastProbeOK = res.OK
	cur.LastProbeMode = res.Mode
	cur.LastProbeRTTMs = res.RTTMs
	cur.LastProbeTarget = res.Target
	cur.LastProbeAt = testedAt
	if res.Mode == "wake" && !res.OK && cur.State == model.VPNStateAuthRequired {
		cur.LastProbeError = ""
	} else {
		cur.LastProbeError = res.Error
	}
	if res.OK {
		if cur.State == "" || cur.State == model.VPNStateIdle || cur.State == model.VPNStateConnecting || cur.State == model.VPNStateError {
			if res.Mode != "wake" || strings.Contains(res.Message, "已就绪") {
				cur.State = model.VPNStateConnected
			}
		}
		if res.Message != "" {
			cur.LastMessage = res.Message
		}
	} else if res.Error != "" && cur.State != model.VPNStateAuthRequired {
		cur.LastMessage = res.Error
	}
	cur.UpdatedAt = now
	t.byID[profileID] = cur
	cb := t.onUpdate
	t.mu.Unlock()

	if cb != nil {
		cb(model.VPNStatusUpdate{
			ProfileID: profileID,
			Runtime:   cloneRuntimeInfo(cur),
			Timestamp: now,
		})
	}
}

// Get returns the current VPNRuntimeInfo snapshot for profileID.
func (t *StatusTracker) Get(profileID string) model.VPNRuntimeInfo {
	t.mu.RLock()
	defer t.mu.RUnlock()
	info, ok := t.byID[strings.TrimSpace(profileID)]
	if !ok {
		return model.VPNRuntimeInfo{State: model.VPNStateIdle}
	}
	return cloneRuntimeInfo(info)
}

// Snapshot returns a copy of all tracked VPN runtime states keyed by profile ID.
func (t *StatusTracker) Snapshot() map[string]model.VPNRuntimeInfo {
	t.mu.RLock()
	defer t.mu.RUnlock()
	out := make(map[string]model.VPNRuntimeInfo, len(t.byID))
	for k, v := range t.byID {
		out[k] = cloneRuntimeInfo(v)
	}
	return out
}

// ConsumeLog inspects one Mihomo core log line and updates the matching VPN profile's runtime state.
func (t *StatusTracker) ConsumeLog(level, payload string) {
	payload = strings.TrimSpace(payload)
	if payload == "" || !strings.HasPrefix(payload, "[") {
		return
	}
	levelLower := strings.ToLower(strings.TrimSpace(level))

	t.mu.Lock()
	tag, proxyName, body, profileID := t.matchLogTargetLocked(payload)
	if profileID == "" {
		t.mu.Unlock()
		return
	}

	cur := cloneRuntimeInfo(t.byID[profileID])
	if cur.RuntimeProxyName == "" && proxyName != "" {
		cur.RuntimeProxyName = proxyName
	}
	prev := cloneRuntimeInfo(cur)

	important, ovpnPush := applyProtocolLog(&cur, tag, levelLower, body)
	changed := !runtimeInfoEqual(cur, prev)
	if !changed && ovpnPush == nil {
		t.mu.Unlock()
		return
	}

	nowTime := time.Now()
	now := nowTime.Format(time.RFC3339)
	if changed {
		cur.UpdatedAt = now
		t.byID[profileID] = cur
	}

	var cb func(model.VPNStatusUpdate)
	if changed {
		shouldEmit := important || cur.State != prev.State || cur.AuthURL != prev.AuthURL || cur.ZeroTierNodeID != prev.ZeroTierNodeID
		if !shouldEmit {
			if last, ok := t.lastEmit[profileID]; !ok || nowTime.Sub(last) >= statusThrottleInterval {
				shouldEmit = true
			}
		}
		if shouldEmit {
			t.lastEmit[profileID] = nowTime
			cb = t.onUpdate
		}
	}
	var pushCb func(string, model.VPNPushedState)
	if ovpnPush != nil {
		pushCb = t.onOpenVPNPush
	}
	emitRuntime := cloneRuntimeInfo(cur)
	t.mu.Unlock()

	if cb != nil {
		cb(model.VPNStatusUpdate{
			ProfileID: profileID,
			Runtime:   emitRuntime,
			Timestamp: now,
		})
	}
	if pushCb != nil && ovpnPush != nil {
		pushCb(profileID, *ovpnPush)
	}
}

func (t *StatusTracker) matchLogTargetLocked(payload string) (tag, proxyName, body, profileID string) {
	closeBracket := strings.IndexByte(payload, ']')
	if closeBracket > 1 && closeBracket+2 < len(payload) && payload[closeBracket+1] == '(' {
		candTag := payload[1:closeBracket]
		rest := payload[closeBracket+2:]
		for rName, id := range t.nameToID {
			if strings.HasPrefix(rest, rName+")") {
				after := strings.TrimSpace(rest[len(rName)+1:])
				return candTag, rName, after, id
			}
		}
	}

	m := reLogPrefix.FindStringSubmatch(payload)
	if len(m) == 4 {
		candTag := m[1]
		candName := m[2]
		candBody := strings.TrimSpace(m[3])
		if id, ok := t.nameToID[candName]; ok {
			return candTag, candName, candBody, id
		}
	}
	return "", "", "", ""
}

func applyProtocolLog(cur *model.VPNRuntimeInfo, tag, level, body string) (important bool, ovpnPush *model.VPNPushedState) {
	lowerBody := strings.ToLower(body)

	switch strings.ToLower(tag) {
	case "openvpn":
		if push, ok := ParseOpenVPNHandshakeLog(body); ok {
			cur.State = model.VPNStateConnected
			cur.AssignedIPs = append([]string(nil), push.AssignedIPs...)
			cur.PushedRoutes = append([]string(nil), push.Routes...)
			cur.PushedDNS = append([]string(nil), push.DNS...)
			cur.PushedRedirectGateway = push.RedirectGateway
			cur.LastMessage = formatOpenVPNHandshakeSummary(push)
			return true, &push
		}
		if strings.Contains(lowerBody, "handshake complete") {
			cur.State = model.VPNStateConnected
			cur.LastMessage = "OpenVPN 隧道握手已完成"
			return true, nil
		}
		if strings.Contains(lowerBody, "ping-restart timeout") || strings.Contains(lowerBody, "link closed") {
			cur.State = model.VPNStateConnecting
			cur.LastMessage = body
			return true, nil
		}
		if level == "error" || strings.Contains(lowerBody, "auth_failed") {
			cur.State = model.VPNStateError
			cur.LastMessage = body
			return true, nil
		}
		if level == "warning" || level == "warn" {
			cur.LastMessage = body
			return false, nil
		}

	case "tailscale":
		if u := extractCleanURL(body); u != "" {
			if strings.Contains(lowerBody, "auth") ||
				strings.Contains(lowerBody, "login") ||
				strings.Contains(lowerBody, "visit") ||
				strings.Contains(lowerBody, "register") ||
				strings.Contains(strings.ToLower(u), "login.tailscale.com") {
				cur.State = model.VPNStateAuthRequired
				cur.AuthURL = u
				cur.LastMessage = "请在浏览器打开登录链接完成 Tailscale 设备授权"
				return true, nil
			}
		}
		if strings.Contains(lowerBody, "startup complete") ||
			strings.Contains(lowerBody, "state is running") ||
			strings.Contains(lowerBody, "backendstate: running") ||
			strings.Contains(lowerBody, "tailscale up") ||
			strings.Contains(lowerBody, "listening on") {
			cur.State = model.VPNStateConnected
			cur.AuthURL = ""
			cur.LastMessage = "Tailscale 已连接就绪"
			return true, nil
		}
		if strings.Contains(lowerBody, "starting") || strings.Contains(lowerBody, "connecting") {
			if cur.State != model.VPNStateConnected && cur.State != model.VPNStateAuthRequired {
				cur.State = model.VPNStateConnecting
			}
			cur.LastMessage = body
			return false, nil
		}
		if level == "error" || strings.Contains(lowerBody, "failed") || strings.Contains(lowerBody, "expired") {
			if level == "error" {
				cur.State = model.VPNStateError
			}
			cur.LastMessage = body
			return level == "error", nil
		}

	case "zerotier":
		if m := reZTNodeInitAuth.FindStringSubmatch(body); len(m) == 2 {
			cur.ZeroTierNodeID = strings.ToLower(m[1])
			if cur.State != model.VPNStateConnected {
				cur.State = model.VPNStateAuthRequired
			}
			cur.LastMessage = "节点已初始化，请复制 10 位节点 ID 前往 ZeroTier 控制台勾选授权"
			return true, nil
		}
		if m := reZTNodeInitPlain.FindStringSubmatch(body); len(m) == 2 {
			cur.ZeroTierNodeID = strings.ToLower(m[1])
			cur.LastMessage = "ZeroTier 节点已初始化"
			return true, nil
		}
		if m := reZTAuthURL.FindStringSubmatch(body); len(m) == 2 {
			cur.AuthURL = trimTrailingURLPunct(m[1])
			cur.State = model.VPNStateAuthRequired
			cur.LastMessage = "ZeroTier 网络要求 SSO 登录，请在浏览器打开链接完成认证"
			return true, nil
		}
		if assignedIPs, routes, ok := parseZeroTierJoinedLog(body); ok {
			cur.State = model.VPNStateConnected
			cur.AuthURL = ""
			cur.LastProbeError = ""
			cur.AssignedIPs = assignedIPs
			cur.PushedRoutes = routes
			cur.LastMessage = formatZeroTierJoinedSummary(assignedIPs, routes)
			return true, nil
		}
		if strings.Contains(lowerBody, "controller configuration accepted") ||
			strings.Contains(lowerBody, "ad-hoc configuration created") {
			cur.State = model.VPNStateConnected
			cur.AuthURL = ""
			cur.LastProbeError = ""
			cur.LastMessage = "ZeroTier 网络配置已授权生效"
			return true, nil
		}
		if strings.Contains(lowerBody, "is online via") {
			if cur.State != model.VPNStateAuthRequired {
				cur.State = model.VPNStateConnected
			}
			cur.LastMessage = body
			return true, nil
		}
		if strings.Contains(lowerBody, "access denied") {
			cur.State = model.VPNStateError
			cur.LastMessage = "ZeroTier 网络拒绝访问，请确认节点 ID 已在控制台授权"
			return true, nil
		}
		if strings.Contains(lowerBody, "not found") || strings.Contains(lowerBody, "was left") || strings.Contains(lowerBody, "apply network configuration") {
			cur.State = model.VPNStateError
			cur.LastMessage = body
			return true, nil
		}
		if strings.Contains(lowerBody, "is offline") {
			cur.State = model.VPNStateConnecting
			cur.LastMessage = "ZeroTier 节点暂时离线，正在重连"
			return true, nil
		}

	case "easytier":
		if m := reETRunning.FindStringSubmatch(body); len(m) == 2 {
			cur.EasyTierInstanceID = m[1]
			cur.State = model.VPNStateConnected
			cur.LastMessage = "EasyTier 组网实例运行中"
			return true, nil
		}
		if m := reETPeerEvent.FindStringSubmatch(body); len(m) == 3 {
			kind := m[1]
			detail := strings.TrimSpace(m[2])
			if kind == "peer_added" {
				cur.PeerSummary = "已接入节点: " + detail
				if cur.State != model.VPNStateConnected {
					cur.State = model.VPNStateConnected
				}
			} else {
				cur.PeerSummary = "节点断开: " + detail
			}
			cur.LastMessage = body
			return false, nil
		}
		if strings.Contains(lowerBody, "start failed") {
			cur.State = model.VPNStateError
			cur.LastMessage = body
			return true, nil
		}
		if strings.Contains(lowerBody, "restarting") || strings.Contains(lowerBody, "instance stopped") {
			cur.State = model.VPNStateConnecting
			cur.LastMessage = body
			return true, nil
		}

	default:
		if strings.Contains(lowerBody, "handshake complete") {
			cur.State = model.VPNStateConnected
			cur.LastMessage = "隧道握手已完成"
			return true, nil
		}
		if level == "error" {
			cur.State = model.VPNStateError
			cur.LastMessage = body
			return true, nil
		}
		if level == "warning" || level == "warn" {
			cur.LastMessage = body
			return false, nil
		}
	}

	return false, nil
}

func parseZeroTierJoinedLog(body string) (assignedIPs []string, routes []string, ok bool) {
	m := reZTJoinedNetwork.FindStringSubmatch(body)
	if len(m) != 3 {
		return nil, nil, false
	}

	seenAssigned := make(map[string]struct{})
	seenRoutes := make(map[string]struct{})
	addRoute := func(p netip.Prefix) {
		if !p.IsValid() || p.Bits() == 0 {
			return
		}
		masked := p.Masked().String()
		if _, exists := seenRoutes[masked]; exists {
			return
		}
		seenRoutes[masked] = struct{}{}
		routes = append(routes, masked)
	}

	for _, tok := range reCIDRToken.FindAllString(m[1], -1) {
		p, err := netip.ParsePrefix(tok)
		if err != nil || !p.IsValid() {
			continue
		}
		s := p.String()
		if _, exists := seenAssigned[s]; !exists {
			seenAssigned[s] = struct{}{}
			assignedIPs = append(assignedIPs, s)
		}
		if p.Bits() > 0 && p.Bits() < p.Addr().BitLen() {
			addRoute(p)
		}
	}

	for _, tok := range reCIDRToken.FindAllString(m[2], -1) {
		p, err := netip.ParsePrefix(tok)
		if err != nil || !p.IsValid() {
			continue
		}
		addRoute(p)
	}

	return assignedIPs, routes, true
}

func formatZeroTierJoinedSummary(assignedIPs, routes []string) string {
	parts := make([]string, 0, 2)
	if len(assignedIPs) > 0 {
		parts = append(parts, "分配 IP "+assignedIPs[0])
	}
	if len(routes) > 0 {
		parts = append(parts, fmt.Sprintf("托管 %d 条网段", len(routes)))
	}
	if len(parts) == 0 {
		return "ZeroTier 已连接就绪"
	}
	return "ZeroTier 已连接（" + strings.Join(parts, "，") + "）"
}

func formatOpenVPNHandshakeSummary(push model.VPNPushedState) string {
	parts := make([]string, 0, 4)
	if len(push.AssignedIPs) > 0 {
		parts = append(parts, "分配 IP "+push.AssignedIPs[0])
	}
	if len(push.Routes) > 0 {
		parts = append(parts, fmt.Sprintf("推送 %d 条路由", len(push.Routes)))
	}
	if len(push.DNS) > 0 {
		parts = append(parts, fmt.Sprintf("%d 个 DNS", len(push.DNS)))
	}
	if push.RedirectGateway {
		parts = append(parts, "服务端建议全局接管")
	}
	if len(parts) == 0 {
		return "OpenVPN 已连接就绪"
	}
	return "OpenVPN 已连接（" + strings.Join(parts, "，") + "）"
}

func cloneRuntimeInfo(in model.VPNRuntimeInfo) model.VPNRuntimeInfo {
	out := in
	if in.AssignedIPs != nil {
		out.AssignedIPs = append([]string(nil), in.AssignedIPs...)
	}
	if in.PushedRoutes != nil {
		out.PushedRoutes = append([]string(nil), in.PushedRoutes...)
	}
	if in.PushedDNS != nil {
		out.PushedDNS = append([]string(nil), in.PushedDNS...)
	}
	return out
}

func runtimeInfoEqual(a, b model.VPNRuntimeInfo) bool {
	return a.State == b.State &&
		a.RuntimeProxyName == b.RuntimeProxyName &&
		a.AuthURL == b.AuthURL &&
		a.ZeroTierNodeID == b.ZeroTierNodeID &&
		a.EasyTierInstanceID == b.EasyTierInstanceID &&
		a.PeerSummary == b.PeerSummary &&
		a.PushedRedirectGateway == b.PushedRedirectGateway &&
		a.LastMessage == b.LastMessage &&
		a.LastProbeOK == b.LastProbeOK &&
		a.LastProbeMode == b.LastProbeMode &&
		a.LastProbeRTTMs == b.LastProbeRTTMs &&
		a.LastProbeTarget == b.LastProbeTarget &&
		a.LastProbeError == b.LastProbeError &&
		a.LastProbeAt == b.LastProbeAt &&
		a.UpdatedAt == b.UpdatedAt &&
		slices.Equal(a.AssignedIPs, b.AssignedIPs) &&
		slices.Equal(a.PushedRoutes, b.PushedRoutes) &&
		slices.Equal(a.PushedDNS, b.PushedDNS)
}

func extractCleanURL(s string) string {
	m := reHTTPURL.FindString(s)
	if m == "" {
		return ""
	}
	return trimTrailingURLPunct(m)
}

func trimTrailingURLPunct(u string) string {
	return strings.TrimRight(u, ".,;)]}>")
}
