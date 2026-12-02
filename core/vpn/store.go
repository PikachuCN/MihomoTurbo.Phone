package vpn

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/netip"
	"os"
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

	cidrs, err := normalizeCIDRList(rec.Routing.IntranetCIDRs)
	if err != nil {
		return err
	}
	rec.Routing.IntranetCIDRs = cidrs
	rec.Routing.IntranetDomains = normalizeDomainList(rec.Routing.IntranetDomains)
	rec.Routing.IntranetDNS = normalizeTrimmedUnique(rec.Routing.IntranetDNS)
	rec.Routing.DialerProxy = strings.TrimSpace(rec.Routing.DialerProxy)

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
