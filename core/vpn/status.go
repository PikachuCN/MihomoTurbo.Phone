package vpn

import (
	"regexp"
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
	reETRunning       = regexp.MustCompile(`instance\s+(\S+)\s+running`)
	reETPeerEvent     = regexp.MustCompile(`^(peer_added|peer_removed):\s*(.+)$`)
)

// StatusTracker consumes Mihomo log events and probe results to track real-time VPN tunnel state,
// extracting Tailscale login URLs, ZeroTier 10-char Node IDs & SSO links, and EasyTier instance/peer updates.
type StatusTracker struct {
	mu       sync.RWMutex
	byID     map[string]model.VPNRuntimeInfo
	nameToID map[string]string
	idToName map[string]string
	lastEmit map[string]time.Time
	onUpdate func(model.VPNStatusUpdate)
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
		cur := t.byID[p.ID]
		prev := cur

		if !p.Enabled {
			cur.State = model.VPNStateDisabled
			cur.RuntimeProxyName = ""
			cur.AuthURL = ""
			cur.EasyTierInstanceID = ""
			cur.PeerSummary = ""
			cur.LastMessage = ""
		} else if !coreRunning {
			cur.State = model.VPNStateIdle
			cur.RuntimeProxyName = ""
			cur.AuthURL = ""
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

		if cur != prev {
			cur.UpdatedAt = now
			t.byID[p.ID] = cur
			pending = append(pending, model.VPNStatusUpdate{
				ProfileID: p.ID,
				Runtime:   cur,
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

	for id, cur := range t.byID {
		if cur.State == model.VPNStateDisabled {
			continue
		}
		prev := cur
		cur.State = model.VPNStateIdle
		cur.RuntimeProxyName = ""
		cur.AuthURL = ""
		cur.EasyTierInstanceID = ""
		if cur != prev {
			cur.UpdatedAt = now
			t.byID[id] = cur
			pending = append(pending, model.VPNStatusUpdate{
				ProfileID: id,
				Runtime:   cur,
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
	cur := t.byID[profileID]
	if cur.State != model.VPNStateDisabled {
		cur.State = model.VPNStateIdle
	}
	cur.AuthURL = ""
	cur.ZeroTierNodeID = ""
	cur.EasyTierInstanceID = ""
	cur.PeerSummary = ""
	cur.LastMessage = "状态目录已重置，请重新连接并完成授权"
	cur.UpdatedAt = now
	t.byID[profileID] = cur
	cb := t.onUpdate
	t.mu.Unlock()

	if cb != nil {
		cb(model.VPNStatusUpdate{
			ProfileID: profileID,
			Runtime:   cur,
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
	cur := t.byID[profileID]
	cur.LastProbeOK = res.OK
	cur.LastProbeRTTMs = res.RTTMs
	cur.LastProbeTarget = res.Target
	cur.LastProbeError = res.Error
	cur.LastProbeAt = testedAt
	if res.OK {
		if cur.State == "" || cur.State == model.VPNStateIdle || cur.State == model.VPNStateConnecting || cur.State == model.VPNStateError {
			if res.Mode != "wake" {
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
			Runtime:   cur,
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
	return info
}

// Snapshot returns a copy of all tracked VPN runtime states keyed by profile ID.
func (t *StatusTracker) Snapshot() map[string]model.VPNRuntimeInfo {
	t.mu.RLock()
	defer t.mu.RUnlock()
	out := make(map[string]model.VPNRuntimeInfo, len(t.byID))
	for k, v := range t.byID {
		out[k] = v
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

	cur := t.byID[profileID]
	if cur.RuntimeProxyName == "" && proxyName != "" {
		cur.RuntimeProxyName = proxyName
	}
	prev := cur

	important := applyProtocolLog(&cur, tag, levelLower, body)
	if cur == prev {
		t.mu.Unlock()
		return
	}

	nowTime := time.Now()
	now := nowTime.Format(time.RFC3339)
	cur.UpdatedAt = now
	t.byID[profileID] = cur

	shouldEmit := important || cur.State != prev.State || cur.AuthURL != prev.AuthURL || cur.ZeroTierNodeID != prev.ZeroTierNodeID
	if !shouldEmit {
		if last, ok := t.lastEmit[profileID]; !ok || nowTime.Sub(last) >= statusThrottleInterval {
			shouldEmit = true
		}
	}
	var cb func(model.VPNStatusUpdate)
	if shouldEmit {
		t.lastEmit[profileID] = nowTime
		cb = t.onUpdate
	}
	t.mu.Unlock()

	if cb != nil {
		cb(model.VPNStatusUpdate{
			ProfileID: profileID,
			Runtime:   cur,
			Timestamp: now,
		})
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

func applyProtocolLog(cur *model.VPNRuntimeInfo, tag, level, body string) (important bool) {
	lowerBody := strings.ToLower(body)

	switch strings.ToLower(tag) {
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
				return true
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
			return true
		}
		if strings.Contains(lowerBody, "starting") || strings.Contains(lowerBody, "connecting") {
			if cur.State != model.VPNStateConnected && cur.State != model.VPNStateAuthRequired {
				cur.State = model.VPNStateConnecting
			}
			cur.LastMessage = body
			return false
		}
		if level == "error" || strings.Contains(lowerBody, "failed") || strings.Contains(lowerBody, "expired") {
			if level == "error" {
				cur.State = model.VPNStateError
			}
			cur.LastMessage = body
			return level == "error"
		}

	case "zerotier":
		if m := reZTNodeInitAuth.FindStringSubmatch(body); len(m) == 2 {
			cur.ZeroTierNodeID = strings.ToLower(m[1])
			if cur.State != model.VPNStateConnected {
				cur.State = model.VPNStateAuthRequired
			}
			cur.LastMessage = "节点已初始化，请复制 10 位节点 ID 前往 ZeroTier 控制台勾选授权"
			return true
		}
		if m := reZTNodeInitPlain.FindStringSubmatch(body); len(m) == 2 {
			cur.ZeroTierNodeID = strings.ToLower(m[1])
			cur.LastMessage = "ZeroTier 节点已初始化"
			return true
		}
		if m := reZTAuthURL.FindStringSubmatch(body); len(m) == 2 {
			cur.AuthURL = trimTrailingURLPunct(m[1])
			cur.State = model.VPNStateAuthRequired
			cur.LastMessage = "ZeroTier 网络要求 SSO 登录，请在浏览器打开链接完成认证"
			return true
		}
		if strings.Contains(lowerBody, "controller configuration accepted") ||
			strings.Contains(lowerBody, "ad-hoc configuration created") {
			cur.State = model.VPNStateConnected
			cur.AuthURL = ""
			cur.LastMessage = "ZeroTier 网络配置已授权生效"
			return true
		}
		if strings.Contains(lowerBody, "is online via") {
			if cur.State != model.VPNStateAuthRequired {
				cur.State = model.VPNStateConnected
			}
			cur.LastMessage = body
			return true
		}
		if strings.Contains(lowerBody, "access denied") {
			cur.State = model.VPNStateError
			cur.LastMessage = "ZeroTier 网络拒绝访问，请确认节点 ID 已在控制台授权"
			return true
		}
		if strings.Contains(lowerBody, "not found") || strings.Contains(lowerBody, "was left") || strings.Contains(lowerBody, "apply network configuration") {
			cur.State = model.VPNStateError
			cur.LastMessage = body
			return true
		}
		if strings.Contains(lowerBody, "is offline") {
			cur.State = model.VPNStateConnecting
			cur.LastMessage = "ZeroTier 节点暂时离线，正在重连"
			return true
		}

	case "easytier":
		if m := reETRunning.FindStringSubmatch(body); len(m) == 2 {
			cur.EasyTierInstanceID = m[1]
			cur.State = model.VPNStateConnected
			cur.LastMessage = "EasyTier 组网实例运行中"
			return true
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
			return false
		}
		if strings.Contains(lowerBody, "start failed") {
			cur.State = model.VPNStateError
			cur.LastMessage = body
			return true
		}
		if strings.Contains(lowerBody, "restarting") || strings.Contains(lowerBody, "instance stopped") {
			cur.State = model.VPNStateConnecting
			cur.LastMessage = body
			return true
		}

	default:
		if strings.Contains(lowerBody, "handshake complete") {
			cur.State = model.VPNStateConnected
			cur.LastMessage = "隧道握手已完成"
			return true
		}
		if level == "error" {
			cur.State = model.VPNStateError
			cur.LastMessage = body
			return true
		}
		if level == "warning" || level == "warn" {
			cur.LastMessage = body
			return false
		}
	}

	return false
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
