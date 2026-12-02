package vpn

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/netip"
	"os"
	"slices"
	"sort"
	"strings"
	"sync"
	"time"

	"mihomoturbo-phone/core/model"
)

// DefaultStorePath is the default non-sensitive VPN profile JSON store path.
const DefaultStorePath = "./data/vpn_profiles.json"

type storeFile struct {
	Version   int                      `json:"version"`
	Profiles  []model.VPNProfileRecord `json:"profiles"`
	UpdatedAt string                   `json:"updatedAt,omitempty"`
}

// Store provides thread-safe atomic JSON persistence for non-sensitive VPN profiles.
type Store struct {
	mu       sync.RWMutex
	path     string
	profiles []model.VPNProfileRecord
}

// NewStore opens or initializes a VPN profile Store at path.
func NewStore(path string) (*Store, error) {
	path = strings.TrimSpace(path)
	if path == "" {
		path = DefaultStorePath
	}
	s := &Store{
		path:     path,
		profiles: []model.VPNProfileRecord{},
	}
	if err := s.load(); err != nil {
		return nil, err
	}
	return s, nil
}

// Path returns the backing JSON file path.
func (s *Store) Path() string {
	return s.path
}

func (s *Store) load() error {
	raw, err := os.ReadFile(s.path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		return fmt.Errorf("读取 VPN 配置文件失败: %w", err)
	}
	if len(strings.TrimSpace(string(raw))) == 0 {
		return nil
	}

	var doc storeFile
	if err := json.Unmarshal(raw, &doc); err != nil {
		return fmt.Errorf("解析 VPN 配置文件失败: %w", err)
	}

	seen := make(map[string]struct{}, len(doc.Profiles))
	cleaned := make([]model.VPNProfileRecord, 0, len(doc.Profiles))
	for i := range doc.Profiles {
		rec := doc.Profiles[i]
		if err := NormalizeProfileRecord(&rec); err != nil {
			continue
		}
		if _, dup := seen[rec.ID]; dup {
			rec.ID = GenerateProfileID()
		}
		seen[rec.ID] = struct{}{}
		cleaned = append(cleaned, rec)
	}
	sortProfiles(cleaned)
	s.profiles = cleaned
	return nil
}

func (s *Store) persistLocked() error {
	sortProfiles(s.profiles)
	doc := storeFile{
		Version:   1,
		Profiles:  s.profiles,
		UpdatedAt: time.Now().Format(time.RFC3339),
	}
	data, err := json.MarshalIndent(doc, "", "  ")
	if err != nil {
		return fmt.Errorf("序列化 VPN 配置失败: %w", err)
	}
	data = append(data, '\n')
	if err := writeFileAtomic(s.path, data, 0o600); err != nil {
		return fmt.Errorf("保存 VPN 配置文件失败: %w", err)
	}
	return nil
}

// List returns a deep-cloned slice of all stored VPN profiles in deterministic display order.
func (s *Store) List() []model.VPNProfileRecord {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]model.VPNProfileRecord, len(s.profiles))
	for i, rec := range s.profiles {
		out[i] = cloneProfileRecord(rec)
	}
	return out
}

// ListEnabled returns a deep-cloned slice of all enabled VPN profiles in deterministic display order.
func (s *Store) ListEnabled() []model.VPNProfileRecord {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]model.VPNProfileRecord, 0, len(s.profiles))
	for _, rec := range s.profiles {
		if rec.Enabled {
			out = append(out, cloneProfileRecord(rec))
		}
	}
	return out
}

// Get returns a deep copy of the VPN profile with the given ID.
func (s *Store) Get(id string) (model.VPNProfileRecord, bool) {
	id = strings.TrimSpace(id)
	s.mu.RLock()
	defer s.mu.RUnlock()
	for _, rec := range s.profiles {
		if rec.ID == id {
			return cloneProfileRecord(rec), true
		}
	}
	return model.VPNProfileRecord{}, false
}

// Upsert creates or updates a VPN profile record and persists atomically.
func (s *Store) Upsert(rec model.VPNProfileRecord) (model.VPNProfileRecord, error) {
	rec = cloneProfileRecord(rec)
	if err := NormalizeProfileRecord(&rec); err != nil {
		return model.VPNProfileRecord{}, err
	}

	s.mu.Lock()
	defer s.mu.Unlock()

	now := time.Now().Format(time.RFC3339)
	idx := -1
	for i := range s.profiles {
		if s.profiles[i].ID == rec.ID {
			idx = i
			break
		}
	}

	if idx >= 0 {
		existing := s.profiles[idx]
		if existing.CreatedAt != "" {
			rec.CreatedAt = existing.CreatedAt
		} else {
			rec.CreatedAt = now
		}
		if rec.SortOrder == 0 && existing.SortOrder != 0 {
			rec.SortOrder = existing.SortOrder
		}
		if rec.CachedPush == nil && existing.CachedPush != nil && existing.Protocol == rec.Protocol {
			keepPush := true
			if rec.Protocol == model.VPNProtocolOpenVPN {
				if existing.OpenVPN == nil || rec.OpenVPN == nil ||
					existing.OpenVPN.Server != rec.OpenVPN.Server ||
					existing.OpenVPN.Port != rec.OpenVPN.Port {
					keepPush = false
				}
			}
			if keepPush {
				rec.CachedPush = clonePushedState(existing.CachedPush)
			}
		}
		rec.UpdatedAt = now
		s.profiles[idx] = rec
	} else {
		if rec.CreatedAt == "" {
			rec.CreatedAt = now
		}
		rec.UpdatedAt = now
		if rec.SortOrder == 0 {
			maxOrder := 0
			for _, p := range s.profiles {
				if p.SortOrder > maxOrder {
					maxOrder = p.SortOrder
				}
			}
			rec.SortOrder = maxOrder + 10
		}
		s.profiles = append(s.profiles, rec)
	}

	if err := s.persistLocked(); err != nil {
		return model.VPNProfileRecord{}, err
	}
	return cloneProfileRecord(rec), nil
}

// SetEnabled toggles a VPN profile's enabled flag and persists atomically.
func (s *Store) SetEnabled(id string, enabled bool) (model.VPNProfileRecord, error) {
	id = strings.TrimSpace(id)
	if id == "" {
		return model.VPNProfileRecord{}, errors.New("VPN 配置 ID 不能为空")
	}
	s.mu.Lock()
	defer s.mu.Unlock()

	for i := range s.profiles {
		if s.profiles[i].ID == id {
			s.profiles[i].Enabled = enabled
			s.profiles[i].UpdatedAt = time.Now().Format(time.RFC3339)
			if err := s.persistLocked(); err != nil {
				return model.VPNProfileRecord{}, err
			}
			return cloneProfileRecord(s.profiles[i]), nil
		}
	}
	return model.VPNProfileRecord{}, fmt.Errorf("未找到 ID 为 %q 的 VPN 配置", id)
}

// UpdateCachedPush atomically deduplicates and persists the latest server-pushed state (e.g. OpenVPN PUSH_REPLY).
// Returns changed=true when assigned IPs, pushed routes, pushed DNS, or redirectGateway changed relative to the stored cache.
func (s *Store) UpdateCachedPush(id string, push model.VPNPushedState) (bool, model.VPNProfileRecord, error) {
	id = strings.TrimSpace(id)
	if id == "" {
		return false, model.VPNProfileRecord{}, errors.New("VPN 配置 ID 不能为空")
	}

	norm := NormalizePushedState(push)
	var nextPtr *model.VPNPushedState
	if !isPushedStateEmpty(norm) {
		if norm.UpdatedAt == "" {
			norm.UpdatedAt = time.Now().Format(time.RFC3339)
		}
		cp := norm
		nextPtr = &cp
	}

	s.mu.Lock()
	defer s.mu.Unlock()

	for i := range s.profiles {
		if s.profiles[i].ID == id {
			if pushedStateContentEqual(s.profiles[i].CachedPush, nextPtr) {
				return false, cloneProfileRecord(s.profiles[i]), nil
			}
			s.profiles[i].CachedPush = clonePushedState(nextPtr)
			s.profiles[i].UpdatedAt = time.Now().Format(time.RFC3339)
			if err := s.persistLocked(); err != nil {
				return false, model.VPNProfileRecord{}, err
			}
			return true, cloneProfileRecord(s.profiles[i]), nil
		}
	}
	return false, model.VPNProfileRecord{}, fmt.Errorf("未找到 ID 为 %q 的 VPN 配置", id)
}

// Delete removes a VPN profile by ID and persists atomically. Returns true if a record was removed.
func (s *Store) Delete(id string) (bool, error) {
	id = strings.TrimSpace(id)
	s.mu.Lock()
	defer s.mu.Unlock()

	idx := -1
	for i := range s.profiles {
		if s.profiles[i].ID == id {
			idx = i
			break
		}
	}
	if idx < 0 {
		return false, nil
	}
	s.profiles = append(s.profiles[:idx], s.profiles[idx+1:]...)
	if err := s.persistLocked(); err != nil {
		return false, err
	}
	return true, nil
}

// GenerateProfileID generates a safe unique VPN profile ID.
func GenerateProfileID() string {
	b := make([]byte, 6)
	if _, err := rand.Read(b); err != nil {
		return fmt.Sprintf("vpn-%d", time.Now().UnixNano())
	}
	return "vpn-" + hex.EncodeToString(b)
}

// SafeID sanitizes a profile ID to path-safe ASCII characters [a-zA-Z0-9_-].
func SafeID(id string) string {
	id = strings.TrimSpace(id)
	if id == "" {
		return "default"
	}
	var b strings.Builder
	b.Grow(len(id))
	for _, r := range id {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') || r == '-' || r == '_' {
			b.WriteRune(r)
		}
		if b.Len() >= 64 {
			break
		}
	}
	out := strings.Trim(b.String(), "-_")
	if out == "" {
		return "default"
	}
	return out
}

// NormalizeProfileRecord validates and normalizes fields of a VPNProfileRecord in place.
func NormalizeProfileRecord(rec *model.VPNProfileRecord) error {
	if rec == nil {
		return errors.New("VPN 配置不能为空")
	}

	proto := model.NormalizeVPNProtocol(rec.Protocol)
	if !model.IsValidVPNProtocol(proto) {
		return fmt.Errorf("不支持的 VPN 协议类型: %q", rec.Protocol)
	}
	rec.Protocol = proto

	rec.ID = strings.TrimSpace(rec.ID)
	if rec.ID == "" {
		rec.ID = GenerateProfileID()
	} else {
		rec.ID = SafeID(rec.ID)
	}

	rec.Name = strings.TrimSpace(rec.Name)
	if rec.Name == "" {
		rec.Name = model.VPNProtocolDisplayName(proto) + " VPN"
	}
	rec.Note = strings.TrimSpace(rec.Note)

	routeMode := strings.ToLower(strings.TrimSpace(rec.Routing.RouteMode))
	switch routeMode {
	case "", model.VPNRouteModeSplit:
		rec.Routing.RouteMode = model.VPNRouteModeSplit
	case model.VPNRouteModePrivate:
		rec.Routing.RouteMode = model.VPNRouteModePrivate
	case model.VPNRouteModeGlobal:
		rec.Routing.RouteMode = model.VPNRouteModeGlobal
	default:
		return fmt.Errorf("不支持的 VPN 接管模式: %q（仅支持 split、private 或 global）", rec.Routing.RouteMode)
	}

	ipVer := strings.ToLower(strings.TrimSpace(rec.Routing.IPVersion))
	switch ipVer {
	case "", "dual", "ipv4", "ipv6", "ipv4-prefer", "ipv6-prefer":
		rec.Routing.IPVersion = ipVer
	default:
		return fmt.Errorf("不支持的出站 IP 版本偏好: %q（仅支持 dual、ipv4、ipv6、ipv4-prefer 或 ipv6-prefer）", rec.Routing.IPVersion)
	}

	if err := normalizeRoutingStaticAndCIDRs(&rec.Routing); err != nil {
		return err
	}
	rec.Routing.IntranetDomains = normalizeDomainList(rec.Routing.IntranetDomains)
	rec.Routing.IntranetDNS = normalizeTrimmedUnique(rec.Routing.IntranetDNS)
	rec.Routing.DialerProxy = strings.TrimSpace(rec.Routing.DialerProxy)

	if rec.CachedPush != nil {
		cp := NormalizePushedState(*rec.CachedPush)
		if isPushedStateEmpty(cp) {
			rec.CachedPush = nil
		} else {
			rec.CachedPush = &cp
		}
	}

	rec.Probe.Mode = strings.ToLower(strings.TrimSpace(rec.Probe.Mode))
	switch rec.Probe.Mode {
	case "", "auto", "tcp", "http":
		if rec.Probe.Mode == "" {
			rec.Probe.Mode = "auto"
		}
	default:
		rec.Probe.Mode = "auto"
	}
	rec.Probe.Target = strings.TrimSpace(rec.Probe.Target)
	if rec.Probe.TimeoutMs <= 0 {
		rec.Probe.TimeoutMs = 8000
	} else if rec.Probe.TimeoutMs < 1000 {
		rec.Probe.TimeoutMs = 1000
	} else if rec.Probe.TimeoutMs > 60000 {
		rec.Probe.TimeoutMs = 60000
	}

	switch proto {
	case model.VPNProtocolWireGuard:
		if rec.WireGuard == nil {
			rec.WireGuard = &model.WireGuardVPNConfig{UDP: true}
		}
		normalizeWireGuardConfig(rec.WireGuard)
		rec.EasyTier, rec.Tailscale, rec.SSH, rec.Masque, rec.TrustTunnel, rec.ZeroTier, rec.OpenVPN = nil, nil, nil, nil, nil, nil, nil

	case model.VPNProtocolEasyTier:
		if rec.EasyTier == nil {
			rec.EasyTier = &model.EasyTierVPNConfig{UDP: true, DHCP: true}
		}
		normalizeEasyTierConfig(rec.EasyTier)
		rec.WireGuard, rec.Tailscale, rec.SSH, rec.Masque, rec.TrustTunnel, rec.ZeroTier, rec.OpenVPN = nil, nil, nil, nil, nil, nil, nil

	case model.VPNProtocolTailscale:
		if rec.Tailscale == nil {
			rec.Tailscale = &model.TailscaleVPNConfig{UDP: true}
		}
		normalizeTailscaleConfig(rec.Tailscale)
		rec.WireGuard, rec.EasyTier, rec.SSH, rec.Masque, rec.TrustTunnel, rec.ZeroTier, rec.OpenVPN = nil, nil, nil, nil, nil, nil, nil

	case model.VPNProtocolSSH:
		if rec.SSH == nil {
			rec.SSH = &model.SSHVPNConfig{Port: 22, AuthType: "password"}
		}
		normalizeSSHConfig(rec.SSH)
		rec.WireGuard, rec.EasyTier, rec.Tailscale, rec.Masque, rec.TrustTunnel, rec.ZeroTier, rec.OpenVPN = nil, nil, nil, nil, nil, nil, nil

	case model.VPNProtocolMasque:
		if rec.Masque == nil {
			rec.Masque = &model.MasqueVPNConfig{Port: 443, UDP: true}
		}
		normalizeMasqueConfig(rec.Masque)
		rec.WireGuard, rec.EasyTier, rec.Tailscale, rec.SSH, rec.TrustTunnel, rec.ZeroTier, rec.OpenVPN = nil, nil, nil, nil, nil, nil, nil

	case model.VPNProtocolTrustTunnel:
		if rec.TrustTunnel == nil {
			rec.TrustTunnel = &model.TrustTunnelVPNConfig{Port: 443, UDP: true}
		}
		normalizeTrustTunnelConfig(rec.TrustTunnel)
		rec.WireGuard, rec.EasyTier, rec.Tailscale, rec.SSH, rec.Masque, rec.ZeroTier, rec.OpenVPN = nil, nil, nil, nil, nil, nil, nil

	case model.VPNProtocolZeroTier:
		if rec.ZeroTier == nil {
			rec.ZeroTier = &model.ZeroTierVPNConfig{UDP: true}
		}
		normalizeZeroTierConfig(rec.ZeroTier)
		rec.WireGuard, rec.EasyTier, rec.Tailscale, rec.SSH, rec.Masque, rec.TrustTunnel, rec.OpenVPN = nil, nil, nil, nil, nil, nil, nil

	case model.VPNProtocolOpenVPN:
		if rec.OpenVPN == nil {
			rec.OpenVPN = &model.OpenVPNConfig{Port: 1194, Proto: "udp", Dev: "tun", UDP: true}
		}
		normalizeOpenVPNConfig(rec.OpenVPN)
		rec.WireGuard, rec.EasyTier, rec.Tailscale, rec.SSH, rec.Masque, rec.TrustTunnel, rec.ZeroTier = nil, nil, nil, nil, nil, nil, nil
	}

	return nil
}

func normalizeWireGuardConfig(c *model.WireGuardVPNConfig) {
	c.Server = strings.TrimSpace(c.Server)
	c.IP = strings.TrimSpace(c.IP)
	c.IPv6 = strings.TrimSpace(c.IPv6)
	c.PublicKey = strings.TrimSpace(c.PublicKey)
	c.AllowedIPs = normalizeTrimmedUnique(c.AllowedIPs)
	c.DNS = normalizeTrimmedUnique(c.DNS)
	c.IPStackMode = strings.ToLower(strings.TrimSpace(c.IPStackMode))
	c.CongestionController = strings.ToLower(strings.TrimSpace(c.CongestionController))
	for i := range c.Peers {
		c.Peers[i].Server = strings.TrimSpace(c.Peers[i].Server)
		c.Peers[i].PublicKey = strings.TrimSpace(c.Peers[i].PublicKey)
		c.Peers[i].AllowedIPs = normalizeTrimmedUnique(c.Peers[i].AllowedIPs)
	}
}

func normalizeEasyTierConfig(c *model.EasyTierVPNConfig) {
	c.NetworkName = strings.TrimSpace(c.NetworkName)
	c.Hostname = strings.TrimSpace(c.Hostname)
	c.IPv4 = strings.TrimSpace(c.IPv4)
	c.Peers = normalizeTrimmedUnique(c.Peers)
	c.Listeners = normalizeTrimmedUnique(c.Listeners)
	c.MappedListeners = normalizeTrimmedUnique(c.MappedListeners)
	c.ExitNodes = normalizeTrimmedUnique(c.ExitNodes)
	c.ProxyNetworks = normalizeTrimmedUnique(c.ProxyNetworks)
	c.InstanceName = strings.TrimSpace(c.InstanceName)
	c.TLDDNSZone = strings.TrimSpace(c.TLDDNSZone)
	c.EncryptionAlgorithm = strings.TrimSpace(c.EncryptionAlgorithm)
	c.LocalPublicKey = strings.TrimSpace(c.LocalPublicKey)
}

func normalizeTailscaleConfig(c *model.TailscaleVPNConfig) {
	c.Hostname = strings.TrimSpace(c.Hostname)
	c.ControlURL = strings.TrimSpace(c.ControlURL)
	c.ExitNode = strings.TrimSpace(c.ExitNode)
}

func normalizeSSHConfig(c *model.SSHVPNConfig) {
	c.Server = strings.TrimSpace(c.Server)
	if c.Port <= 0 {
		c.Port = 22
	}
	c.Username = strings.TrimSpace(c.Username)
	authType := strings.ToLower(strings.TrimSpace(c.AuthType))
	if authType == "private_key" || authType == "privatekey" {
		authType = "key"
	}
	if authType != "key" {
		authType = "password"
	}
	c.AuthType = authType
	c.HostKey = normalizeTrimmedUnique(c.HostKey)
	c.HostKeyAlgorithms = normalizeTrimmedUnique(c.HostKeyAlgorithms)
}

func normalizeMasqueConfig(c *model.MasqueVPNConfig) {
	c.Server = strings.TrimSpace(c.Server)
	if c.Port <= 0 {
		c.Port = 443
	}
	c.PublicKey = strings.TrimSpace(c.PublicKey)
	c.IP = strings.TrimSpace(c.IP)
	c.IPv6 = strings.TrimSpace(c.IPv6)
	c.URI = strings.TrimSpace(c.URI)
	c.SNI = strings.TrimSpace(c.SNI)
	c.Network = strings.ToLower(strings.TrimSpace(c.Network))
	c.CongestionController = strings.ToLower(strings.TrimSpace(c.CongestionController))
	c.BBRProfile = strings.TrimSpace(c.BBRProfile)
	c.IPStackMode = strings.ToLower(strings.TrimSpace(c.IPStackMode))
	c.DNS = normalizeTrimmedUnique(c.DNS)
}

func normalizeTrustTunnelConfig(c *model.TrustTunnelVPNConfig) {
	c.Server = strings.TrimSpace(c.Server)
	if c.Port <= 0 {
		c.Port = 443
	}
	c.Username = strings.TrimSpace(c.Username)
	c.SNI = strings.TrimSpace(c.SNI)
	c.ALPN = normalizeTrimmedUnique(c.ALPN)
	c.ClientFingerprint = strings.TrimSpace(c.ClientFingerprint)
	c.NameCertVerify = strings.TrimSpace(c.NameCertVerify)
	c.Fingerprint = strings.TrimSpace(c.Fingerprint)
	c.CongestionController = strings.ToLower(strings.TrimSpace(c.CongestionController))
	c.BBRProfile = strings.TrimSpace(c.BBRProfile)
}

func normalizeZeroTierConfig(c *model.ZeroTierVPNConfig) {
	c.Network = strings.ToLower(strings.TrimSpace(c.Network))
	c.Planet = strings.TrimSpace(c.Planet)
	c.DNS = normalizeTrimmedUnique(c.DNS)
	c.TCPFallbackMode = strings.ToLower(strings.TrimSpace(c.TCPFallbackMode))
	c.TCPFallbackRelay = strings.TrimSpace(c.TCPFallbackRelay)
	c.IPStackMode = strings.ToLower(strings.TrimSpace(c.IPStackMode))
	c.CongestionController = strings.ToLower(strings.TrimSpace(c.CongestionController))
	c.RemoteTraceTarget = strings.ToLower(strings.TrimSpace(c.RemoteTraceTarget))
	if len(c.Orbit) > 0 {
		orbits := make([]model.ZeroTierOrbitConfig, 0, len(c.Orbit))
		for _, o := range c.Orbit {
			w := strings.ToLower(strings.TrimSpace(o.World))
			seed := strings.ToLower(strings.TrimSpace(o.Seed))
			if w == "" && seed == "" {
				continue
			}
			orbits = append(orbits, model.ZeroTierOrbitConfig{World: w, Seed: seed})
		}
		c.Orbit = orbits
	}
}

func normalizeOpenVPNConfig(c *model.OpenVPNConfig) {
	c.Server = strings.TrimSpace(c.Server)
	if c.Port <= 0 {
		c.Port = 1194
	}
	proto := strings.ToLower(strings.TrimSpace(c.Proto))
	switch proto {
	case "", "udp", "udp4", "udp6":
		c.Proto = "udp"
	case "tcp", "tcp-client", "tcp4", "tcp4-client", "tcp6", "tcp6-client":
		c.Proto = "tcp"
	default:
		c.Proto = proto
	}
	dev := strings.ToLower(strings.TrimSpace(c.Dev))
	if dev == "" || strings.HasPrefix(dev, "tun") {
		c.Dev = "tun"
	} else {
		c.Dev = dev
	}
	c.Cipher = strings.ToUpper(strings.TrimSpace(c.Cipher))
	if len(c.DataCiphers) > 0 {
		out := make([]string, 0, len(c.DataCiphers))
		seen := make(map[string]struct{}, len(c.DataCiphers))
		for _, dc := range c.DataCiphers {
			dc = strings.ToUpper(strings.TrimSpace(dc))
			if dc == "" {
				continue
			}
			if _, ok := seen[dc]; !ok {
				seen[dc] = struct{}{}
				out = append(out, dc)
			}
		}
		c.DataCiphers = out
	}
	c.DataCipherFallback = strings.ToUpper(strings.TrimSpace(c.DataCipherFallback))
	c.Auth = strings.ToUpper(strings.TrimSpace(c.Auth))
	c.CompLZO = strings.ToLower(strings.TrimSpace(c.CompLZO))
	c.KeyDirection = strings.TrimSpace(c.KeyDirection)
	c.Username = strings.TrimSpace(c.Username)
	c.DNS = normalizeTrimmedUnique(c.DNS)
	c.IPStackMode = strings.ToLower(strings.TrimSpace(c.IPStackMode))
	c.CongestionController = strings.ToLower(strings.TrimSpace(c.CongestionController))
	c.CA = normalizeLF(c.CA)
	c.Cert = normalizeLF(c.Cert)
}

// ParseStaticRouteEntry parses a single static route entry supporting:
//   - standard CIDR (e.g. "10.20.0.0/16", "fd00::/48")
//   - IPv4 dotted netmask separated by whitespace or slash (e.g. "192.168.50.0 255.255.255.0", "192.168.50.0/255.255.255.0")
//   - OpenVPN directives ("route 172.20.0.0 255.255.0.0", `push "route 10.20.0.0 255.255.0.0"`, "route-ipv6 fd00::/48")
//   - single IPv4/IPv6 host addresses auto-completed to /32 or /128
//   - leading "!" exclusion prefix (sets Action="direct")
//   - trailing "#" or ";" remarks (populated into Note)
func ParseStaticRouteEntry(raw string) (model.VPNStaticRoute, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return model.VPNStaticRoute{}, errors.New("静态路由条目不能为空")
	}
	if strings.HasPrefix(trimmed, "#") || strings.HasPrefix(trimmed, ";") {
		return model.VPNStaticRoute{}, errors.New("静态路由条目不能仅包含注释")
	}

	expr, note := splitRouteComment(trimmed)
	expr = strings.TrimSpace(expr)
	if expr == "" {
		return model.VPNStaticRoute{}, errors.New("静态路由条目不能为空")
	}

	action := model.VPNRouteActionVPN
	if strings.HasPrefix(expr, "!") {
		action = model.VPNRouteActionDirect
		expr = strings.TrimSpace(strings.TrimPrefix(expr, "!"))
	}

	// Unwrap optional OpenVPN `push "..."` wrapper.
	if len(expr) >= 5 && strings.EqualFold(expr[:4], "push") && (expr[4] == ' ' || expr[4] == '\t') {
		rest := strings.TrimSpace(expr[4:])
		if len(rest) >= 2 && ((rest[0] == '"' && rest[len(rest)-1] == '"') || (rest[0] == '\'' && rest[len(rest)-1] == '\'')) {
			rest = strings.TrimSpace(rest[1 : len(rest)-1])
		}
		expr = rest
		if strings.HasPrefix(expr, "!") {
			action = model.VPNRouteActionDirect
			expr = strings.TrimSpace(strings.TrimPrefix(expr, "!"))
		}
	}

	tokens := splitOpenVPNArgs(expr)
	if len(tokens) == 0 {
		return model.VPNStaticRoute{}, fmt.Errorf("无效的静态路由条目: %q", raw)
	}

	isDirective := false
	if strings.EqualFold(tokens[0], "route") || strings.EqualFold(tokens[0], "route-ipv6") {
		isDirective = true
		tokens = tokens[1:]
		if len(tokens) == 0 {
			return model.VPNStaticRoute{}, fmt.Errorf("route 指令缺少目标网段: %q", raw)
		}
	}

	first := strings.TrimSpace(tokens[0])
	if strings.HasPrefix(first, "!") {
		action = model.VPNRouteActionDirect
		first = strings.TrimSpace(strings.TrimPrefix(first, "!"))
		tokens[0] = first
	}
	if first == "" || strings.EqualFold(first, "net_gateway") || strings.EqualFold(first, "vpn_gateway") || strings.EqualFold(first, "remote_host") {
		return model.VPNStaticRoute{}, fmt.Errorf("不支持的路由目标关键字: %q", raw)
	}

	// Detect OpenVPN net_gateway flag in trailing gateway token (e.g. `route 192.168.1.0 255.255.255.0 net_gateway`).
	for _, tok := range tokens[1:] {
		if strings.EqualFold(strings.TrimSpace(tok), "net_gateway") {
			action = model.VPNRouteActionDirect
		}
	}

	pfx, err := parseRoutePrefixTokens(tokens, isDirective, raw)
	if err != nil {
		return model.VPNStaticRoute{}, err
	}

	return model.VPNStaticRoute{
		CIDR:    pfx.Masked().String(),
		Action:  action,
		Enabled: true,
		Note:    strings.TrimSpace(note),
	}, nil
}

// ParseStaticRoutesBatch parses multi-line (or comma-separated single-line) static routes, skipping blank and
// pure comment lines, deduplicating by canonical CIDR, and collecting Chinese warnings and line-numbered errors.
func ParseStaticRoutesBatch(raw string) (routes []model.VPNStaticRoute, warnings []string, errs []string) {
	cleaned := strings.ReplaceAll(strings.ReplaceAll(raw, "\r\n", "\n"), "\r", "\n")
	lines := strings.Split(cleaned, "\n")

	seen := make(map[string]int)
	warnedDefault := false

	for lineIdx, rawLine := range lines {
		lineNum := lineIdx + 1
		trimmed := strings.TrimSpace(rawLine)
		if trimmed == "" || strings.HasPrefix(trimmed, "#") || strings.HasPrefix(trimmed, ";") {
			continue
		}

		// Allow simple comma-separated entries on a line when no quotes/comments/directives are present.
		items := []string{trimmed}
		lower := strings.ToLower(trimmed)
		if strings.Contains(trimmed, ",") &&
			!strings.ContainsAny(trimmed, "#;\"'") &&
			!strings.HasPrefix(lower, "route ") &&
			!strings.HasPrefix(lower, "route-ipv6 ") &&
			!strings.HasPrefix(lower, "push ") {
			parts := strings.Split(trimmed, ",")
			items = items[:0]
			for _, p := range parts {
				if p = strings.TrimSpace(p); p != "" {
					items = append(items, p)
				}
			}
		}

		for _, item := range items {
			entry, err := ParseStaticRouteEntry(item)
			if err != nil {
				errs = append(errs, fmt.Sprintf("第 %d 行解析失败: %v", lineNum, err))
				continue
			}
			if (entry.CIDR == "0.0.0.0/0" || entry.CIDR == "::/0") && !warnedDefault {
				warnedDefault = true
				warnings = append(warnings, "检测到全流量默认网段 (0.0.0.0/0 或 ::/0)，建议改用「全局接管」模式以兼容 Fake-IP 并自动保护回环地址")
			}
			if existingIdx, dup := seen[entry.CIDR]; dup {
				if routes[existingIdx].Action != entry.Action {
					warnings = append(warnings, fmt.Sprintf("第 %d 行网段 %s 与前文动作冲突，已按后出现的条目更新", lineNum, entry.CIDR))
					routes[existingIdx] = entry
				} else {
					warnings = append(warnings, fmt.Sprintf("第 %d 行网段 %s 重复，已自动去重", lineNum, entry.CIDR))
					if routes[existingIdx].Note == "" && entry.Note != "" {
						routes[existingIdx].Note = entry.Note
					}
				}
				continue
			}
			seen[entry.CIDR] = len(routes)
			routes = append(routes, entry)
		}
	}
	return routes, warnings, errs
}

func splitRouteComment(line string) (expr, note string) {
	var quote rune
	escaped := false
	for i, r := range line {
		if escaped {
			escaped = false
			continue
		}
		if quote != 0 {
			if r == '\\' && quote == '"' {
				escaped = true
				continue
			}
			if r == quote {
				quote = 0
			}
			continue
		}
		switch r {
		case '"', '\'':
			quote = r
		case '#', ';':
			return strings.TrimSpace(line[:i]), strings.TrimSpace(line[i+1:])
		}
	}
	return strings.TrimSpace(line), ""
}

func parseRoutePrefixTokens(tokens []string, isDirective bool, raw string) (netip.Prefix, error) {
	first := strings.TrimSpace(tokens[0])
	if strings.Contains(first, "/") {
		if pfx, err := netip.ParsePrefix(first); err == nil {
			addr := pfx.Addr().Unmap()
			bits := pfx.Bits()
			if pfx.Addr().Is4In6() && bits >= 96 {
				bits -= 96
			}
			return netip.PrefixFrom(addr, bits).Masked(), nil
		}
		// Support dotted IPv4 netmask after slash: 192.168.50.0/255.255.255.0
		slash := strings.IndexByte(first, '/')
		ipPart := strings.TrimSpace(first[:slash])
		maskPart := strings.TrimSpace(first[slash+1:])
		if addr, err := netip.ParseAddr(ipPart); err == nil && addr.Unmap().Is4() {
			if maskAddr, mErr := netip.ParseAddr(maskPart); mErr == nil && maskAddr.Unmap().Is4() {
				if ones, ok := ipv4MaskOnes(maskAddr.Unmap()); ok {
					return netip.PrefixFrom(addr.Unmap(), ones).Masked(), nil
				}
				return netip.Prefix{}, fmt.Errorf("子网掩码不连续或无效: %q", maskPart)
			}
		}
		return netip.Prefix{}, fmt.Errorf("无效的 CIDR 或网段掩码: %q（示例: 10.20.0.0/16 或 192.168.50.0 255.255.255.0）", raw)
	}

	addr, err := netip.ParseAddr(first)
	if err != nil {
		return netip.Prefix{}, fmt.Errorf("无效的内网 CIDR 网段或 IP 地址: %q（示例: 10.0.0.0/8 或 192.168.50.0 255.255.255.0）", raw)
	}
	addr = addr.Unmap()

	if len(tokens) >= 2 {
		second := strings.TrimSpace(tokens[1])
		if addr.Is4() {
			if maskAddr, mErr := netip.ParseAddr(second); mErr == nil && maskAddr.Unmap().Is4() {
				ones, ok := ipv4MaskOnes(maskAddr.Unmap())
				if !ok {
					return netip.Prefix{}, fmt.Errorf("子网掩码不连续或无效: %q", second)
				}
				return netip.PrefixFrom(addr, ones).Masked(), nil
			}
		}
		if isDirective && isOpenVPNGatewayKeyword(second) {
			return netip.PrefixFrom(addr, addr.BitLen()), nil
		}
		return netip.Prefix{}, fmt.Errorf("无效的子网掩码或附加参数: %q（示例: 192.168.50.0 255.255.255.0）", raw)
	}

	return netip.PrefixFrom(addr, addr.BitLen()), nil
}

func isOpenVPNGatewayKeyword(tok string) bool {
	switch strings.ToLower(strings.TrimSpace(tok)) {
	case "vpn_gateway", "net_gateway", "remote_host":
		return true
	default:
		return false
	}
}

func ipv4MaskOnes(mask netip.Addr) (int, bool) {
	if !mask.Is4() {
		return 0, false
	}
	b := mask.As4()
	ones := 0
	seenZero := false
	for _, oct := range b {
		for bit := 7; bit >= 0; bit-- {
			if oct&(1<<bit) == 0 {
				seenZero = true
				continue
			}
			if seenZero {
				return 0, false
			}
			ones++
		}
	}
	return ones, true
}

func normalizeRoutingStaticAndCIDRs(r *model.VPNRoutingConfig) error {
	if r == nil {
		return nil
	}
	if len(r.StaticRoutes) == 0 && len(r.IntranetCIDRs) > 0 {
		migrated := make([]model.VPNStaticRoute, 0, len(r.IntranetCIDRs))
		seen := make(map[string]int, len(r.IntranetCIDRs))
		for _, raw := range r.IntranetCIDRs {
			if strings.TrimSpace(raw) == "" {
				continue
			}
			entry, err := ParseStaticRouteEntry(raw)
			if err != nil {
				return err
			}
			if idx, dup := seen[entry.CIDR]; dup {
				migrated[idx] = entry
				continue
			}
			seen[entry.CIDR] = len(migrated)
			migrated = append(migrated, entry)
		}
		r.StaticRoutes = migrated
	}

	if len(r.StaticRoutes) == 0 {
		r.StaticRoutes = nil
		r.IntranetCIDRs = []string{}
		return nil
	}

	cleaned := make([]model.VPNStaticRoute, 0, len(r.StaticRoutes))
	seen := make(map[string]int, len(r.StaticRoutes))
	for _, item := range r.StaticRoutes {
		if strings.TrimSpace(item.CIDR) == "" {
			continue
		}
		parsed, err := ParseStaticRouteEntry(item.CIDR)
		if err != nil {
			return err
		}
		action := parsed.Action
		if action != model.VPNRouteActionDirect {
			switch strings.ToLower(strings.TrimSpace(item.Action)) {
			case "", model.VPNRouteActionVPN:
				action = model.VPNRouteActionVPN
			case model.VPNRouteActionDirect, "exclude", "bypass":
				action = model.VPNRouteActionDirect
			default:
				return fmt.Errorf("不支持的静态路由动作: %q（仅支持 vpn 或 direct）", item.Action)
			}
		}
		note := strings.TrimSpace(item.Note)
		if note == "" {
			note = parsed.Note
		}
		normItem := model.VPNStaticRoute{
			CIDR:    parsed.CIDR,
			Action:  action,
			Enabled: item.Enabled,
			Note:    note,
		}
		if idx, dup := seen[normItem.CIDR]; dup {
			cleaned[idx] = normItem
			continue
		}
		seen[normItem.CIDR] = len(cleaned)
		cleaned = append(cleaned, normItem)
	}

	r.StaticRoutes = cleaned
	mirrored := make([]string, 0, len(cleaned))
	for _, item := range cleaned {
		if item.Enabled && item.Action == model.VPNRouteActionVPN {
			mirrored = append(mirrored, item.CIDR)
		}
	}
	r.IntranetCIDRs = mirrored
	return nil
}

// NormalizePushedState canonicalizes server-pushed IPs, routes, and DNS, stripping 0.0.0.0/0 and ::/0 into RedirectGateway.
func NormalizePushedState(in model.VPNPushedState) model.VPNPushedState {
	out := model.VPNPushedState{
		RedirectGateway: in.RedirectGateway,
		UpdatedAt:       strings.TrimSpace(in.UpdatedAt),
	}

	if len(in.AssignedIPs) > 0 {
		seenIP := make(map[string]struct{}, len(in.AssignedIPs))
		for _, raw := range in.AssignedIPs {
			s := strings.TrimSpace(raw)
			if s == "" {
				continue
			}
			var norm string
			if pfx, err := netip.ParsePrefix(s); err == nil {
				addr := pfx.Addr().Unmap()
				bits := pfx.Bits()
				if pfx.Addr().Is4In6() && bits >= 96 {
					bits -= 96
				}
				norm = netip.PrefixFrom(addr, bits).String()
			} else if addr, err := netip.ParseAddr(s); err == nil {
				norm = addr.Unmap().String()
			} else {
				continue
			}
			if _, dup := seenIP[norm]; !dup {
				seenIP[norm] = struct{}{}
				out.AssignedIPs = append(out.AssignedIPs, norm)
			}
		}
	}

	if len(in.Routes) > 0 {
		seenRoute := make(map[string]struct{}, len(in.Routes))
		for _, raw := range in.Routes {
			s := strings.TrimSpace(raw)
			if s == "" {
				continue
			}
			var pfx netip.Prefix
			if p, err := netip.ParsePrefix(s); err == nil {
				addr := p.Addr().Unmap()
				bits := p.Bits()
				if p.Addr().Is4In6() && bits >= 96 {
					bits -= 96
				}
				pfx = netip.PrefixFrom(addr, bits).Masked()
			} else if addr, err := netip.ParseAddr(s); err == nil {
				addr = addr.Unmap()
				pfx = netip.PrefixFrom(addr, addr.BitLen())
			} else {
				continue
			}
			if pfx.Bits() == 0 {
				out.RedirectGateway = true
				continue
			}
			norm := pfx.String()
			if _, dup := seenRoute[norm]; !dup {
				seenRoute[norm] = struct{}{}
				out.Routes = append(out.Routes, norm)
			}
		}
		sort.Strings(out.Routes)
	}

	if len(in.DNS) > 0 {
		seenDNS := make(map[string]struct{}, len(in.DNS))
		for _, raw := range in.DNS {
			s := strings.TrimSpace(raw)
			if s == "" {
				continue
			}
			if addr, err := netip.ParseAddr(s); err == nil {
				s = addr.Unmap().String()
			}
			if _, dup := seenDNS[s]; !dup {
				seenDNS[s] = struct{}{}
				out.DNS = append(out.DNS, s)
			}
		}
	}

	return out
}

// PushedRoutingDiffers reports whether effective server-pushed routes (when acceptRoutes is true) or
// pushed DNS (when acceptDNS is true) changed between prev and next. Ephemeral AssignedIPs changes
// intentionally return false so dynamic DHCP re-assignment never triggers a hot-reload loop.
func PushedRoutingDiffers(prev *model.VPNPushedState, next model.VPNPushedState, acceptRoutes, acceptDNS bool) bool {
	if !acceptRoutes && !acceptDNS {
		return false
	}
	var prevNorm model.VPNPushedState
	if prev != nil {
		prevNorm = NormalizePushedState(*prev)
	}
	nextNorm := NormalizePushedState(next)
	if acceptRoutes && !slices.Equal(prevNorm.Routes, nextNorm.Routes) {
		return true
	}
	if acceptDNS && !slices.Equal(prevNorm.DNS, nextNorm.DNS) {
		return true
	}
	return false
}

func isPushedStateEmpty(s model.VPNPushedState) bool {
	return len(s.AssignedIPs) == 0 && len(s.Routes) == 0 && len(s.DNS) == 0 && !s.RedirectGateway
}

func pushedStateContentEqual(a, b *model.VPNPushedState) bool {
	if a == nil && b == nil {
		return true
	}
	if a == nil || b == nil {
		return false
	}
	na := NormalizePushedState(*a)
	nb := NormalizePushedState(*b)
	return na.RedirectGateway == nb.RedirectGateway &&
		slices.Equal(na.AssignedIPs, nb.AssignedIPs) &&
		slices.Equal(na.Routes, nb.Routes) &&
		slices.Equal(na.DNS, nb.DNS)
}

func clonePushedState(in *model.VPNPushedState) *model.VPNPushedState {
	if in == nil {
		return nil
	}
	cp := *in
	if in.AssignedIPs != nil {
		cp.AssignedIPs = append([]string(nil), in.AssignedIPs...)
	}
	if in.Routes != nil {
		cp.Routes = append([]string(nil), in.Routes...)
	}
	if in.DNS != nil {
		cp.DNS = append([]string(nil), in.DNS...)
	}
	return &cp
}

func normalizeCIDRList(in []string) ([]string, error) {
	out := make([]string, 0, len(in))
	seen := make(map[string]struct{}, len(in))
	for _, raw := range in {
		raw = strings.TrimSpace(raw)
		if raw == "" {
			continue
		}
		var normalized string
		if pfx, err := netip.ParsePrefix(raw); err == nil {
			normalized = pfx.Masked().String()
		} else if addr, addrErr := netip.ParseAddr(raw); addrErr == nil {
			addr = addr.Unmap()
			normalized = netip.PrefixFrom(addr, addr.BitLen()).String()
		} else {
			return nil, fmt.Errorf("无效的内网 CIDR 网段或 IP 地址: %q（示例: 10.0.0.0/8 或 192.168.1.10/32）", raw)
		}
		if _, ok := seen[normalized]; !ok {
			seen[normalized] = struct{}{}
			out = append(out, normalized)
		}
	}
	return out, nil
}

func normalizeDomainList(in []string) []string {
	out := make([]string, 0, len(in))
	seen := make(map[string]struct{}, len(in))
	for _, raw := range in {
		s := strings.ToLower(strings.TrimSpace(raw))
		if s == "" {
			continue
		}
		exact := false
		if strings.HasPrefix(s, "full:") {
			exact = true
			s = strings.TrimPrefix(s, "full:")
		} else if strings.HasPrefix(s, "=") {
			exact = true
			s = strings.TrimPrefix(s, "=")
		} else {
			s = strings.TrimPrefix(s, "*.")
			s = strings.TrimPrefix(s, "+.")
			s = strings.TrimPrefix(s, ".")
		}
		s = strings.TrimSuffix(strings.TrimSpace(s), ".")
		if s == "" {
			continue
		}
		if exact {
			s = "full:" + s
		}
		if _, ok := seen[s]; !ok {
			seen[s] = struct{}{}
			out = append(out, s)
		}
	}
	return out
}

func normalizeTrimmedUnique(in []string) []string {
	out := make([]string, 0, len(in))
	seen := make(map[string]struct{}, len(in))
	for _, item := range in {
		item = strings.TrimSpace(item)
		if item == "" {
			continue
		}
		if _, ok := seen[item]; !ok {
			seen[item] = struct{}{}
			out = append(out, item)
		}
	}
	return out
}

func sortProfiles(list []model.VPNProfileRecord) {
	sort.SliceStable(list, func(i, j int) bool {
		if list[i].SortOrder != list[j].SortOrder {
			return list[i].SortOrder < list[j].SortOrder
		}
		if list[i].CreatedAt != list[j].CreatedAt {
			return list[i].CreatedAt < list[j].CreatedAt
		}
		return list[i].Name < list[j].Name
	})
}

func cloneProfileRecord(in model.VPNProfileRecord) model.VPNProfileRecord {
	raw, err := json.Marshal(in)
	if err != nil {
		return in
	}
	var out model.VPNProfileRecord
	if err := json.Unmarshal(raw, &out); err != nil {
		return in
	}
	if out.Routing.IntranetCIDRs == nil {
		out.Routing.IntranetCIDRs = []string{}
	}
	if out.Routing.IntranetDomains == nil {
		out.Routing.IntranetDomains = []string{}
	}
	if out.Routing.IntranetDNS == nil {
		out.Routing.IntranetDNS = []string{}
	}
	return out
}
