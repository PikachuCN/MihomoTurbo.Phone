package vpn

import (
	"bytes"
	"errors"
	"fmt"
	"net/netip"
	"net/url"
	"path"
	"path/filepath"
	"sort"
	"strings"

	"github.com/metacubex/mihomo/adapter"
	"github.com/metacubex/mihomo/component/easytier"
	_ "github.com/metacubex/mihomo/config"
	"gopkg.in/yaml.v3"

	"mihomoturbo-phone/core/model"
)

// MaskedSecretPlaceholder is used in YAML previews when secret reveal is disabled.
const MaskedSecretPlaceholder = "***已加密保存***"

// RoutingBundle holds tiered top-priority Mihomo rules, DNS nameserver-policy, and Fake-IP filter entries for one VPN profile.
type RoutingBundle struct {
	SpecificRules    []string
	PrivateRules     []string
	GlobalRules      []string
	Rules            []string
	NameserverPolicy map[string][]string
	FakeIPFilter     []string
}

// EffectiveBypassFakeIP reports whether intranet/protocol domains for rec should bypass Fake-IP.
func EffectiveBypassFakeIP(rec model.VPNProfileRecord) bool {
	return rec.Routing.EffectiveBypassFakeIP()
}

// EffectiveAcceptPushedRoutes reports whether OpenVPN server-pushed routes should be merged automatically.
func EffectiveAcceptPushedRoutes(rec model.VPNProfileRecord) bool {
	return model.NormalizeVPNProtocol(rec.Protocol) == model.VPNProtocolOpenVPN && rec.Routing.EffectiveAcceptPushedRoutes()
}

// EffectiveAcceptPushedDNS reports whether OpenVPN server-pushed DNS servers should be merged automatically.
func EffectiveAcceptPushedDNS(rec model.VPNProfileRecord) bool {
	return model.NormalizeVPNProtocol(rec.Protocol) == model.VPNProtocolOpenVPN && rec.Routing.EffectiveAcceptPushedDNS()
}

// GlobalSafetyDirectRules returns mandatory loopback, link-local, and multicast DIRECT guardrails
// inserted before any global VPN catch-all NETWORK rules to prevent routing loops.
func GlobalSafetyDirectRules() []string {
	return []string{
		"DOMAIN,localhost,DIRECT",
		"IP-CIDR,127.0.0.0/8,DIRECT,no-resolve",
		"IP-CIDR6,::1/128,DIRECT,no-resolve",
		"IP-CIDR,169.254.0.0/16,DIRECT,no-resolve",
		"IP-CIDR6,fe80::/10,DIRECT,no-resolve",
		"IP-CIDR,224.0.0.0/4,DIRECT,no-resolve",
		"IP-CIDR6,ff00::/8,DIRECT,no-resolve",
	}
}

// HasStateDir reports whether protocol persists overlay state under Mihomo's HomeDir.
func HasStateDir(protocol model.VPNProtocol) bool {
	switch model.NormalizeVPNProtocol(protocol) {
	case model.VPNProtocolTailscale, model.VPNProtocolEasyTier, model.VPNProtocolZeroTier:
		return true
	default:
		return false
	}
}

// StateSubdir returns a safe relative state-dir path (forward slashes) suitable for Mihomo's C.Path.IsSafePath.
// Returns "" for stateless protocols.
func StateSubdir(protocol model.VPNProtocol, profileID string, stateBaseDir string) string {
	proto := model.NormalizeVPNProtocol(protocol)
	if !HasStateDir(proto) {
		return ""
	}
	base := strings.TrimSpace(stateBaseDir)
	if base == "" || filepath.IsAbs(base) || strings.Contains(base, "..") {
		base = "vpn"
	}
	base = strings.Trim(path.Clean(strings.ReplaceAll(base, "\\", "/")), "/")
	if base == "" || base == "." || strings.HasPrefix(base, "..") {
		base = "vpn"
	}
	return path.Join(base, proto, SafeID(profileID))
}

// SanitizeRuntimeProxyName normalizes a VPN display name into a Mihomo-safe runtime proxy name.
func SanitizeRuntimeProxyName(protocol model.VPNProtocol, name string, fallbackID string) string {
	proto := model.NormalizeVPNProtocol(protocol)
	s := strings.TrimSpace(name)
	if s == "" {
		s = "vpn-" + SafeID(fallbackID)
	}
	isURLHostProto := proto == model.VPNProtocolTailscale || proto == model.VPNProtocolEasyTier

	var b strings.Builder
	b.Grow(len(s))
	lastDash := false
	for _, r := range s {
		if r < 0x20 || r == 0x7F {
			continue
		}
		if r == ',' || r == '&' || r == '=' || r == '#' {
			if !lastDash && b.Len() > 0 {
				b.WriteByte('-')
				lastDash = true
			}
			continue
		}
		if isURLHostProto && r < 0x80 && !isSafeURLHostASCII(byte(r)) {
			if !lastDash && b.Len() > 0 {
				b.WriteByte('-')
				lastDash = true
			}
			continue
		}
		b.WriteRune(r)
		lastDash = (r == '-')
	}
	out := strings.Trim(strings.TrimSpace(b.String()), "-")
	if out == "" {
		out = "vpn-" + SafeID(fallbackID)
	}
	return out
}

func isSafeURLHostASCII(c byte) bool {
	if (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') {
		return true
	}
	switch c {
	case '-', '_', '.', '~', '(', ')', '!', '$', '\'', '*', '+', ';':
		return true
	default:
		return false
	}
}

// PercentEncodeDNSURLHost encodes a sanitized Tailscale/EasyTier runtime proxy name for use in
// tailscale://<host> or easytier://<host>.
func PercentEncodeDNSURLHost(runtimeName string) string {
	const upperHex = "0123456789ABCDEF"
	safe := SanitizeRuntimeProxyName(model.VPNProtocolTailscale, runtimeName, "vpn")
	var b strings.Builder
	b.Grow(len(safe) * 2)
	for i := 0; i < len(safe); i++ {
		ch := safe[i]
		if ch < 0x80 {
			b.WriteByte(ch)
			continue
		}
		b.WriteByte('%')
		b.WriteByte(upperHex[ch>>4])
		b.WriteByte(upperHex[ch&0x0F])
	}
	return b.String()
}

// PercentEncodeProxyName encodes a Mihomo runtime proxy name for use in a DNS URL fragment.
func PercentEncodeProxyName(name string) string {
	const upperHex = "0123456789ABCDEF"
	var b strings.Builder
	b.Grow(len(name) * 2)
	for i := 0; i < len(name); i++ {
		ch := name[i]
		if (ch >= 'a' && ch <= 'z') ||
			(ch >= 'A' && ch <= 'Z') ||
			(ch >= '0' && ch <= '9') ||
			ch == '-' || ch == '_' || ch == '.' {
			b.WriteByte(ch)
			continue
		}
		b.WriteByte('%')
		b.WriteByte(upperHex[ch>>4])
		b.WriteByte(upperHex[ch&0x0F])
	}
	return b.String()
}

// BuildOutboundMap builds a Mihomo v1.19.34 outbound map for any of the 8 supported VPN protocols.
func BuildOutboundMap(
	profile model.VPNProfileRecord,
	secrets VPNSecretBundle,
	runtimeName string,
	stateBaseDir string,
) (map[string]any, error) {
	return buildOutboundMapInternal(profile, secrets, runtimeName, stateBaseDir, false)
}

func buildOutboundMapInternal(
	profile model.VPNProfileRecord,
	secrets VPNSecretBundle,
	runtimeName string,
	stateBaseDir string,
	allowMaskedPreview bool,
) (map[string]any, error) {
	rec := cloneProfileRecord(profile)
	if err := NormalizeProfileRecord(&rec); err != nil {
		return nil, err
	}
	secrets = normalizeSecretBundle(secrets)

	rawName := strings.TrimSpace(runtimeName)
	if rawName == "" {
		rawName = strings.TrimSpace(rec.Name)
	}
	name := SanitizeRuntimeProxyName(rec.Protocol, rawName, rec.ID)

	m := map[string]any{
		"name": name,
		"type": rec.Protocol,
	}

	if dp := strings.TrimSpace(rec.Routing.DialerProxy); dp != "" {
		m["dialer-proxy"] = dp
	}
	if ipv := strings.TrimSpace(rec.Routing.IPVersion); ipv != "" {
		m["ip-version"] = ipv
	}

	var err error
	switch rec.Protocol {
	case model.VPNProtocolWireGuard:
		err = fillWireGuardMap(m, rec, secrets, allowMaskedPreview)
	case model.VPNProtocolEasyTier:
		err = fillEasyTierMap(m, rec, secrets, stateBaseDir)
	case model.VPNProtocolTailscale:
		err = fillTailscaleMap(m, rec, secrets, stateBaseDir)
	case model.VPNProtocolSSH:
		err = fillSSHMap(m, rec, secrets, allowMaskedPreview)
	case model.VPNProtocolMasque:
		err = fillMasqueMap(m, rec, secrets, allowMaskedPreview)
	case model.VPNProtocolTrustTunnel:
		err = fillTrustTunnelMap(m, rec, secrets, allowMaskedPreview)
	case model.VPNProtocolZeroTier:
		err = fillZeroTierMap(m, rec, secrets, stateBaseDir)
	case model.VPNProtocolOpenVPN:
		err = fillOpenVPNMap(m, rec, secrets, allowMaskedPreview)
	default:
		return nil, fmt.Errorf("不支持的 VPN 协议: %q", rec.Protocol)
	}
	if err != nil {
		return nil, err
	}
	return m, nil
}

func fillWireGuardMap(m map[string]any, rec model.VPNProfileRecord, secrets VPNSecretBundle, allowPreview bool) error {
	cfg := rec.WireGuard
	if cfg == nil {
		return errors.New("缺少 WireGuard 配置参数")
	}
	if !allowPreview {
		if strings.TrimSpace(secrets.WireGuardPrivateKey) == "" {
			return errors.New("WireGuard 缺少本机私钥 (private-key)")
		}
		if cfg.IP == "" && cfg.IPv6 == "" {
			return errors.New("WireGuard 至少需要配置本机 IPv4 或 IPv6 地址")
		}
	}

	if secrets.WireGuardPrivateKey != "" {
		m["private-key"] = secrets.WireGuardPrivateKey
	}
	if cfg.IP != "" {
		m["ip"] = cfg.IP
	}
	if cfg.IPv6 != "" {
		m["ipv6"] = cfg.IPv6
	}
	m["udp"] = cfg.UDP

	if len(cfg.Peers) > 0 {
		peersOut := make([]map[string]any, 0, len(cfg.Peers))
		for idx, p := range cfg.Peers {
			if !allowPreview {
				if p.Server == "" || p.Port <= 0 || p.Port > 65535 {
					return fmt.Errorf("WireGuard 第 %d 个对端节点缺少有效的服务器地址或端口", idx+1)
				}
				if p.PublicKey == "" {
					return fmt.Errorf("WireGuard 第 %d 个对端节点缺少公钥 (public-key)", idx+1)
				}
			}
			pm := map[string]any{
				"server":     p.Server,
				"port":       p.Port,
				"public-key": p.PublicKey,
			}
			psk := ""
			if len(secrets.WireGuardPeerPreSharedKeys) > 0 {
				psk = strings.TrimSpace(secrets.WireGuardPeerPreSharedKeys[p.PublicKey])
			}
			if psk == "" && len(cfg.Peers) == 1 {
				psk = strings.TrimSpace(secrets.WireGuardPreSharedKey)
			}
			if psk != "" {
				pm["pre-shared-key"] = psk
			}
			if len(p.Reserved) > 0 {
				res, err := toWireGuardReserved(p.Reserved)
				if err != nil {
					return fmt.Errorf("WireGuard 第 %d 个对端节点 reserved 无效: %w", idx+1, err)
				}
				pm["reserved"] = res
			}
			allowed := p.AllowedIPs
			if len(allowed) == 0 {
				allowed = defaultWireGuardAllowedIPs(cfg.IP, cfg.IPv6)
			}
			pm["allowed-ips"] = allowed
			peersOut = append(peersOut, pm)
		}
		m["peers"] = peersOut
		if cfg.Server != "" && cfg.Port > 0 {
			m["server"] = cfg.Server
			m["port"] = cfg.Port
		} else if cfg.Peers[0].Server != "" && cfg.Peers[0].Port > 0 {
			m["server"] = cfg.Peers[0].Server
			m["port"] = cfg.Peers[0].Port
		}
	} else {
		if !allowPreview {
			if cfg.Server == "" {
				return errors.New("WireGuard 缺少服务器地址 (server)")
			}
			if cfg.Port <= 0 || cfg.Port > 65535 {
				return errors.New("WireGuard 端口必须在 1 到 65535 之间")
			}
			if cfg.PublicKey == "" {
				return errors.New("WireGuard 缺少对端公钥 (public-key)")
			}
		}
		if cfg.Server != "" {
			m["server"] = cfg.Server
		}
		if cfg.Port > 0 {
			m["port"] = cfg.Port
		}
		if cfg.PublicKey != "" {
			m["public-key"] = cfg.PublicKey
		}
		if secrets.WireGuardPreSharedKey != "" {
			m["pre-shared-key"] = secrets.WireGuardPreSharedKey
		}
		if len(cfg.Reserved) > 0 {
			res, err := toWireGuardReserved(cfg.Reserved)
			if err != nil {
				return fmt.Errorf("WireGuard reserved 无效: %w", err)
			}
			m["reserved"] = res
		}
		if len(cfg.AllowedIPs) > 0 {
			m["allowed-ips"] = cfg.AllowedIPs
		}
	}

	if cfg.MTU > 0 {
		m["mtu"] = cfg.MTU
	}
	if cfg.Workers > 0 {
		m["workers"] = cfg.Workers
	}
	if cfg.PersistentKeepalive > 0 {
		m["persistent-keepalive"] = cfg.PersistentKeepalive
	}
	if cfg.RefreshServerIPInterval > 0 {
		m["refresh-server-ip-interval"] = cfg.RefreshServerIPInterval
	}
	setIPStackMap(m, cfg.IPStackMode, cfg.CongestionController)

	if cfg.AmneziaWG != nil {
		if awg := buildAmneziaWGMap(cfg.AmneziaWG); len(awg) > 0 {
			m["amnezia-wg-option"] = awg
		}
	}

	applyRemoteDNS(m, cfg.RemoteDNSResolve, cfg.DNS, rec.Routing.IntranetDNS)
	return nil
}

func fillEasyTierMap(m map[string]any, rec model.VPNProfileRecord, secrets VPNSecretBundle, stateBaseDir string) error {
	cfg := rec.EasyTier
	if cfg == nil {
		return errors.New("缺少 EasyTier 配置参数")
	}
	if cfg.NetworkName == "" {
		return errors.New("EasyTier 缺少网络名称 (network-name)")
	}
	m["network-name"] = cfg.NetworkName
	if secrets.EasyTierNetworkSecret != "" {
		m["network-secret"] = secrets.EasyTierNetworkSecret
	}
	if cfg.Hostname != "" {
		m["hostname"] = cfg.Hostname
	}
	if cfg.IPv4 != "" {
		m["ipv4"] = cfg.IPv4
	}
	if cfg.DHCP || cfg.IPv4 == "" {
		m["dhcp"] = true
	}
	if len(cfg.Peers) > 0 {
		m["peers"] = cfg.Peers
	}
	if len(cfg.Listeners) > 0 {
		m["listeners"] = cfg.Listeners
	}
	if cfg.NoListener != nil {
		m["no-listener"] = *cfg.NoListener
	}
	if len(cfg.MappedListeners) > 0 {
		m["mapped-listeners"] = cfg.MappedListeners
	}
	if len(cfg.ExitNodes) > 0 {
		m["exit-nodes"] = cfg.ExitNodes
	}
	if len(cfg.ProxyNetworks) > 0 {
		m["proxy-networks"] = cfg.ProxyNetworks
	}
	if cfg.InstanceName != "" {
		m["instance-name"] = cfg.InstanceName
	}
	m["state-dir"] = StateSubdir(rec.Protocol, rec.ID, stateBaseDir)
	m["udp"] = cfg.UDP
	if cfg.AcceptDNS != nil {
		m["accept-dns"] = *cfg.AcceptDNS
	}
	if cfg.EnableExitNode != nil {
		m["enable-exit-node"] = *cfg.EnableExitNode
	}
	if cfg.EnableEncryption != nil {
		m["enable-encryption"] = *cfg.EnableEncryption
	}
	if cfg.EncryptionAlgorithm != "" {
		m["encryption-algorithm"] = cfg.EncryptionAlgorithm
	}
	if cfg.PrivateMode != nil {
		m["private-mode"] = *cfg.PrivateMode
	}
	if cfg.LatencyFirst != nil {
		m["latency-first"] = *cfg.LatencyFirst
	}
	if cfg.DisableP2P != nil {
		m["disable-p2p"] = *cfg.DisableP2P
	}
	if cfg.EnableKCPProxy != nil {
		m["enable-kcp-proxy"] = *cfg.EnableKCPProxy
	}
	if cfg.DisableKCPInput != nil {
		m["disable-kcp-input"] = *cfg.DisableKCPInput
	}
	if cfg.EnableQUICProxy != nil {
		m["enable-quic-proxy"] = *cfg.EnableQUICProxy
	}
	if cfg.DisableQUICInput != nil {
		m["disable-quic-input"] = *cfg.DisableQUICInput
	}
	if cfg.MTU > 0 {
		m["mtu"] = cfg.MTU
	}
	if cfg.TLDDNSZone != "" {
		m["tld-dns-zone"] = cfg.TLDDNSZone
	}
	if cfg.SecureMode != nil {
		m["secure-mode"] = *cfg.SecureMode
	}
	if secrets.EasyTierLocalPrivateKey != "" {
		m["local-private-key"] = secrets.EasyTierLocalPrivateKey
	}
	if cfg.LocalPublicKey != "" {
		m["local-public-key"] = cfg.LocalPublicKey
	}
	return nil
}

func fillTailscaleMap(m map[string]any, rec model.VPNProfileRecord, secrets VPNSecretBundle, stateBaseDir string) error {
	cfg := rec.Tailscale
	if cfg == nil {
		return errors.New("缺少 Tailscale 配置参数")
	}
	if cfg.Hostname != "" {
		m["hostname"] = cfg.Hostname
	}
	if secrets.TailscaleAuthKey != "" {
		m["auth-key"] = secrets.TailscaleAuthKey
	}
	if cfg.ControlURL != "" {
		m["control-url"] = cfg.ControlURL
	}
	m["state-dir"] = StateSubdir(rec.Protocol, rec.ID, stateBaseDir)
	if cfg.Ephemeral {
		m["ephemeral"] = true
	}
	m["udp"] = cfg.UDP
	if cfg.AcceptRoutes != nil {
		m["accept-routes"] = *cfg.AcceptRoutes
	}
	if cfg.ExitNode != "" {
		m["exit-node"] = cfg.ExitNode
	}
	if cfg.ExitNodeAllowLANAccess != nil {
		m["exit-node-allow-lan-access"] = *cfg.ExitNodeAllowLANAccess
	}
	return nil
}

func fillSSHMap(m map[string]any, rec model.VPNProfileRecord, secrets VPNSecretBundle, allowPreview bool) error {
	cfg := rec.SSH
	if cfg == nil {
		return errors.New("缺少 SSH 配置参数")
	}
	if !allowPreview {
		if cfg.Server == "" {
			return errors.New("SSH 缺少服务器地址 (server)")
		}
		if cfg.Port <= 0 || cfg.Port > 65535 {
			return errors.New("SSH 端口必须在 1 到 65535 之间")
		}
		if cfg.Username == "" {
			return errors.New("SSH 缺少用户名 (username)")
		}
	}
	if cfg.Server != "" {
		m["server"] = cfg.Server
	}
	if cfg.Port > 0 {
		m["port"] = cfg.Port
	}
	if cfg.Username != "" {
		m["username"] = cfg.Username
	}

	if cfg.AuthType == "key" {
		if !allowPreview {
			if strings.TrimSpace(secrets.SSHPrivateKey) == "" {
				return errors.New("SSH 私钥认证模式缺少私钥内容 (private-key)")
			}
			if !strings.Contains(secrets.SSHPrivateKey, "PRIVATE KEY") {
				return errors.New("SSH 私钥必须为完整的 PEM 私钥内容（包含 BEGIN ... PRIVATE KEY）")
			}
		}
		if secrets.SSHPrivateKey != "" {
			m["private-key"] = secrets.SSHPrivateKey
		}
		if secrets.SSHPrivateKeyPassphrase != "" {
			m["private-key-passphrase"] = secrets.SSHPrivateKeyPassphrase
		}
	} else {
		if !allowPreview && secrets.SSHPassword == "" {
			return errors.New("SSH 密码认证模式缺少密码 (password)")
		}
		if secrets.SSHPassword != "" {
			m["password"] = secrets.SSHPassword
		}
	}

	if len(cfg.HostKey) > 0 {
		m["host-key"] = cfg.HostKey
	}
	if len(cfg.HostKeyAlgorithms) > 0 {
		m["host-key-algorithms"] = cfg.HostKeyAlgorithms
	}
	return nil
}

func fillMasqueMap(m map[string]any, rec model.VPNProfileRecord, secrets VPNSecretBundle, allowPreview bool) error {
	cfg := rec.Masque
	if cfg == nil {
		return errors.New("缺少 MASQUE 配置参数")
	}
	if !allowPreview {
		if cfg.Server == "" {
			return errors.New("MASQUE 缺少服务器地址 (server)")
		}
		if cfg.Port <= 0 || cfg.Port > 65535 {
			return errors.New("MASQUE 端口必须在 1 到 65535 之间")
		}
		if strings.TrimSpace(secrets.MasquePrivateKey) == "" {
			return errors.New("MASQUE 缺少客户端私钥 (private-key)")
		}
		if cfg.PublicKey == "" {
			return errors.New("MASQUE 缺少服务端公钥 (public-key)")
		}
		if cfg.Network != "h3-l4proxy" && cfg.IP == "" && cfg.IPv6 == "" {
			return errors.New("MASQUE 至少需要配置本机 IPv4 或 IPv6 地址")
		}
	}
	if cfg.Server != "" {
		m["server"] = cfg.Server
	}
	if cfg.Port > 0 {
		m["port"] = cfg.Port
	}
	if secrets.MasquePrivateKey != "" {
		m["private-key"] = secrets.MasquePrivateKey
	}
	if cfg.PublicKey != "" {
		m["public-key"] = cfg.PublicKey
	}
	if cfg.IP != "" {
		m["ip"] = cfg.IP
	}
	if cfg.IPv6 != "" {
		m["ipv6"] = cfg.IPv6
	}
	if cfg.URI != "" {
		m["uri"] = cfg.URI
	}
	if cfg.SNI != "" {
		m["sni"] = cfg.SNI
	}
	if cfg.Network != "" {
		m["network"] = cfg.Network
	}
	if cfg.MTU > 0 {
		m["mtu"] = cfg.MTU
	}
	m["udp"] = cfg.UDP
	if cfg.HandshakeTimeout > 0 {
		m["handshake-timeout"] = cfg.HandshakeTimeout
	}
	if cfg.SkipCertVerify {
		m["skip-cert-verify"] = true
	}
	if cfg.CongestionController != "" {
		m["congestion-controller"] = cfg.CongestionController
	}
	if cfg.CWND > 0 {
		m["cwnd"] = cfg.CWND
	}
	if cfg.BBRProfile != "" {
		m["bbr-profile"] = cfg.BBRProfile
	}
	setIPStackMap(m, cfg.IPStackMode, "")
	applyRemoteDNS(m, cfg.RemoteDNSResolve, cfg.DNS, rec.Routing.IntranetDNS)
	return nil
}

func fillTrustTunnelMap(m map[string]any, rec model.VPNProfileRecord, secrets VPNSecretBundle, allowPreview bool) error {
	cfg := rec.TrustTunnel
	if cfg == nil {
		return errors.New("缺少 TrustTunnel 配置参数")
	}
	if !allowPreview {
		if cfg.Server == "" {
			return errors.New("TrustTunnel 缺少服务器地址 (server)")
		}
		if cfg.Port <= 0 || cfg.Port > 65535 {
			return errors.New("TrustTunnel 端口必须在 1 到 65535 之间")
		}
	}
	if cfg.Server != "" {
		m["server"] = cfg.Server
	}
	if cfg.Port > 0 {
		m["port"] = cfg.Port
	}
	if cfg.Username != "" {
		m["username"] = cfg.Username
	}
	if secrets.TrustTunnelPassword != "" {
		m["password"] = secrets.TrustTunnelPassword
	}
	if cfg.SNI != "" {
		m["sni"] = cfg.SNI
	}
	if len(cfg.ALPN) > 0 {
		m["alpn"] = cfg.ALPN
	}
	if cfg.ClientFingerprint != "" {
		m["client-fingerprint"] = cfg.ClientFingerprint
	}
	if cfg.SkipCertVerify {
		m["skip-cert-verify"] = true
	}
	if cfg.NameCertVerify != "" {
		m["name-cert-verify"] = cfg.NameCertVerify
	}
	if cfg.Fingerprint != "" {
		m["fingerprint"] = cfg.Fingerprint
	}
	if secrets.TrustTunnelCertificate != "" {
		m["certificate"] = secrets.TrustTunnelCertificate
	}
	if secrets.TrustTunnelPrivateKey != "" {
		m["private-key"] = secrets.TrustTunnelPrivateKey
	}
	m["udp"] = cfg.UDP
	if cfg.HealthCheck {
		m["health-check"] = true
	}
	if cfg.Quic {
		m["quic"] = true
	}
	if cfg.CongestionController != "" {
		m["congestion-controller"] = cfg.CongestionController
	}
	if cfg.CWND > 0 {
		m["cwnd"] = cfg.CWND
	}
	if cfg.BBRProfile != "" {
		m["bbr-profile"] = cfg.BBRProfile
	}
	if cfg.MaxConnections > 0 {
		m["max-connections"] = cfg.MaxConnections
	}
	if cfg.MinStreams > 0 {
		m["min-streams"] = cfg.MinStreams
	}
	if cfg.MaxStreams > 0 {
		m["max-streams"] = cfg.MaxStreams
	}
	return nil
}

func fillZeroTierMap(m map[string]any, rec model.VPNProfileRecord, secrets VPNSecretBundle, stateBaseDir string) error {
	cfg := rec.ZeroTier
	if cfg == nil {
		return errors.New("缺少 ZeroTier 配置参数")
	}
	if cfg.Network == "" {
		return errors.New("ZeroTier 缺少 16 位网络 ID (network)")
	}
	m["network"] = cfg.Network
	m["state-dir"] = StateSubdir(rec.Protocol, rec.ID, stateBaseDir)
	if secrets.ZeroTierIdentitySecret != "" {
		m["identity-secret"] = secrets.ZeroTierIdentitySecret
	}
	if cfg.Planet != "" {
		m["planet"] = cfg.Planet
	}
	if cfg.MTU > 0 {
		m["mtu"] = cfg.MTU
	}
	if cfg.PhysicalMTU > 0 {
		m["physical-mtu"] = cfg.PhysicalMTU
	}
	m["udp"] = cfg.UDP
	if cfg.LowBandwidth {
		m["low-bandwidth"] = true
	}
	if cfg.EncryptedHello {
		m["encrypted-hello"] = true
	}
	if cfg.PrimaryPort > 0 {
		m["primary-port"] = cfg.PrimaryPort
	}
	if cfg.SecondaryPort > 0 {
		m["secondary-port"] = cfg.SecondaryPort
	}
	if cfg.TCPFallbackMode != "" {
		m["tcp-fallback-mode"] = cfg.TCPFallbackMode
	}
	if cfg.TCPFallbackRelay != "" {
		m["tcp-fallback-relay"] = cfg.TCPFallbackRelay
	}
	if len(cfg.Orbit) > 0 {
		orbits := make([]map[string]any, 0, len(cfg.Orbit))
		for _, o := range cfg.Orbit {
			orbits = append(orbits, map[string]any{
				"world": o.World,
				"seed":  o.Seed,
			})
		}
		m["orbit"] = orbits
	}
	setIPStackMap(m, cfg.IPStackMode, cfg.CongestionController)
	if cfg.RemoteTraceTarget != "" {
		m["remote-trace-target"] = cfg.RemoteTraceTarget
	}
	if cfg.RemoteTraceLevel > 0 {
		m["remote-trace-level"] = cfg.RemoteTraceLevel
	}
	applyRemoteDNS(m, cfg.RemoteDNSResolve, cfg.DNS, rec.Routing.IntranetDNS)
	return nil
}

func fillOpenVPNMap(m map[string]any, rec model.VPNProfileRecord, secrets VPNSecretBundle, allowPreview bool) error {
	cfg := rec.OpenVPN
	if cfg == nil {
		return errors.New("缺少 OpenVPN 配置参数")
	}
	if !allowPreview {
		if cfg.Server == "" {
			return errors.New("OpenVPN 缺少服务器地址 (server)")
		}
		if cfg.Port <= 0 || cfg.Port > 65535 {
			return errors.New("OpenVPN 端口必须在 1 到 65535 之间")
		}
		if strings.TrimSpace(cfg.CA) == "" {
			return errors.New("OpenVPN 缺少 CA 证书内容 (ca)")
		}
	}
	if cfg.Server != "" {
		m["server"] = cfg.Server
	}
	if cfg.Port > 0 {
		m["port"] = cfg.Port
	}
	if cfg.Proto != "" {
		m["proto"] = cfg.Proto
	}
	if cfg.Dev != "" {
		m["dev"] = cfg.Dev
	}
	if cfg.Cipher != "" {
		m["cipher"] = cfg.Cipher
	}
	if len(cfg.DataCiphers) > 0 {
		m["data-ciphers"] = cfg.DataCiphers
	}
	if cfg.DataCipherFallback != "" {
		m["data-ciphers-fallback"] = cfg.DataCipherFallback
	}
	if cfg.Auth != "" {
		m["auth"] = cfg.Auth
	}
	if cfg.CompLZO != "" {
		m["comp-lzo"] = cfg.CompLZO
	}
	if cfg.CA != "" {
		m["ca"] = cfg.CA
	}
	if cfg.Cert != "" {
		m["cert"] = cfg.Cert
	}
	if secrets.OpenVPNKey != "" {
		m["key"] = secrets.OpenVPNKey
	}
	if secrets.OpenVPNTLSAuth != "" {
		m["tls-auth"] = secrets.OpenVPNTLSAuth
	}
	if cfg.KeyDirection != "" {
		m["key-direction"] = cfg.KeyDirection
	}
	if secrets.OpenVPNTLSCrypt != "" {
		m["tls-crypt"] = secrets.OpenVPNTLSCrypt
	}
	if secrets.OpenVPNTLSCryptV2 != "" {
		m["tls-crypt-v2"] = secrets.OpenVPNTLSCryptV2
	}
	if cfg.Username != "" {
		m["username"] = cfg.Username
	}
	if secrets.OpenVPNPassword != "" {
		m["password"] = secrets.OpenVPNPassword
	}
	if len(cfg.PeerInfo) > 0 {
		m["peer-info"] = cfg.PeerInfo
	}
	if cfg.Ping > 0 {
		m["ping"] = cfg.Ping
	}
	if cfg.PingRestart > 0 {
		m["ping-restart"] = cfg.PingRestart
	}
	if cfg.TranWindow != nil {
		m["tran-window"] = *cfg.TranWindow
	}
	if cfg.HandshakeTimeout > 0 {
		m["handshake-timeout"] = cfg.HandshakeTimeout
	}
	if cfg.MTU > 0 {
		m["mtu"] = cfg.MTU
	}
	m["udp"] = cfg.UDP
	setIPStackMap(m, cfg.IPStackMode, cfg.CongestionController)
	applyRemoteDNS(m, cfg.RemoteDNSResolve, cfg.DNS, effectiveIntranetDNS(rec))
	return nil
}

func effectiveIntranetDNS(rec model.VPNProfileRecord) []string {
	out := make([]string, 0, len(rec.Routing.IntranetDNS)+2)
	out = append(out, rec.Routing.IntranetDNS...)
	if EffectiveAcceptPushedDNS(rec) && rec.CachedPush != nil && len(rec.CachedPush.DNS) > 0 {
		out = append(out, rec.CachedPush.DNS...)
	}
	return normalizeTrimmedUnique(out)
}

func applyRemoteDNS(m map[string]any, explicitRemote bool, explicitDNS []string, intranetDNS []string) {
	merged := normalizeTrimmedUnique(append(append([]string(nil), explicitDNS...), intranetDNS...))
	if len(merged) > 0 {
		m["remote-dns-resolve"] = true
		m["dns"] = merged
		return
	}
	if explicitRemote {
		m["remote-dns-resolve"] = true
	}
}

func setIPStackMap(m map[string]any, mode, cc string) {
	mode = strings.ToLower(strings.TrimSpace(mode))
	cc = strings.ToLower(strings.TrimSpace(cc))
	if mode == "" && cc == "" {
		return
	}
	stack := map[string]any{}
	if mode != "" {
		stack["mode"] = mode
	}
	if cc != "" {
		stack["congestion-controller"] = cc
	}
	m["ip-stack"] = stack
}

func toWireGuardReserved(in []int) ([]uint8, error) {
	if len(in) != 3 {
		return nil, fmt.Errorf("长度必须为 3 字节，当前为 %d", len(in))
	}
	out := make([]uint8, 3)
	for i, v := range in {
		if v < 0 || v > 255 {
			return nil, fmt.Errorf("字节值 %d 超出 0..255 范围", v)
		}
		out[i] = uint8(v)
	}
	return out, nil
}

func defaultWireGuardAllowedIPs(ip, ipv6 string) []string {
	out := make([]string, 0, 2)
	if strings.TrimSpace(ip) != "" {
		out = append(out, "0.0.0.0/0")
	}
	if strings.TrimSpace(ipv6) != "" {
		out = append(out, "::/0")
	}
	if len(out) == 0 {
		out = append(out, "0.0.0.0/0")
	}
	return out
}

func buildAmneziaWGMap(a *model.AmneziaWGConfig) map[string]any {
	if a == nil {
		return nil
	}
	m := map[string]any{}
	if a.Version > 0 {
		m["version"] = a.Version
	}
	if a.JC != 0 {
		m["jc"] = a.JC
	}
	if a.JMin != 0 {
		m["jmin"] = a.JMin
	}
	if a.JMax != 0 {
		m["jmax"] = a.JMax
	}
	if a.S1 != 0 {
		m["s1"] = a.S1
	}
	if a.S2 != 0 {
		m["s2"] = a.S2
	}
	if a.S3 != 0 {
		m["s3"] = a.S3
	}
	if a.S4 != 0 {
		m["s4"] = a.S4
	}
	if a.H1 != "" {
		m["h1"] = a.H1
	}
	if a.H2 != "" {
		m["h2"] = a.H2
	}
	if a.H3 != "" {
		m["h3"] = a.H3
	}
	if a.H4 != "" {
		m["h4"] = a.H4
	}
	if a.I1 != "" {
		m["i1"] = a.I1
	}
	if a.I2 != "" {
		m["i2"] = a.I2
	}
	if a.I3 != "" {
		m["i3"] = a.I3
	}
	if a.I4 != "" {
		m["i4"] = a.I4
	}
	if a.I5 != "" {
		m["i5"] = a.I5
	}
	if a.J1 != "" {
		m["j1"] = a.J1
	}
	if a.J2 != "" {
		m["j2"] = a.J2
	}
	if a.J3 != "" {
		m["j3"] = a.J3
	}
	if a.Itime != 0 {
		m["itime"] = a.Itime
	}
	if a.HeaderProtectionKey != "" {
		m["header-protection-key"] = a.HeaderProtectionKey
	}
	if a.ContentPaddingAddition != "" {
		m["content-padding-addition"] = a.ContentPaddingAddition
	}
	if a.RekeyAfterTime != "" {
		m["rekey-after-time"] = a.RekeyAfterTime
	}
	if a.RekeyTimeout != "" {
		m["rekey-timeout"] = a.RekeyTimeout
	}
	if a.RejectAfterTime != "" {
		m["reject-after-time"] = a.RejectAfterTime
	}
	if a.KeepaliveTimeout != "" {
		m["keepalive-timeout"] = a.KeepaliveTimeout
	}
	if a.MaxHandshakeAttempts != "" {
		m["max-handshake-attempts"] = a.MaxHandshakeAttempts
	}
	if a.RandomTrailers {
		m["random-trailers"] = true
	}
	if a.DisableCookies {
		m["disable-cookies"] = true
	}
	return m
}

// ValidateProfile builds the real Mihomo outbound map and validates it through embedded Mihomo's
// adapter.ParseProxy, immediately closing the adapter so no background tasks persist.
func ValidateProfile(profile model.VPNProfileRecord, secrets VPNSecretBundle) error {
	m, err := BuildOutboundMap(profile, secrets, profile.Name, "")
	if err != nil {
		return err
	}
	p, parseErr := adapter.ParseProxy(m)
	if parseErr != nil {
		return translateMihomoError(profile.Protocol, parseErr)
	}
	if p != nil {
		_ = p.Close()
	}
	return nil
}

func translateMihomoError(proto model.VPNProtocol, err error) error {
	if err == nil {
		return nil
	}
	raw := err.Error()
	lower := strings.ToLower(raw)
	label := model.VPNProtocolDisplayName(proto)

	switch {
	case strings.Contains(lower, "with_gvisor"):
		return fmt.Errorf("%s 需要启用 with_gvisor 编译标签 (%s)", label, raw)
	case strings.Contains(lower, "decode private key") || strings.Contains(lower, "parse private key"):
		return fmt.Errorf("%s 私钥格式无效，请检查密钥编码 (%s)", label, raw)
	case strings.Contains(lower, "decode peer public key") || strings.Contains(lower, "decode public key") || strings.Contains(lower, "parse public key"):
		return fmt.Errorf("%s 公钥格式无效，请核对服务端或对端公钥 (%s)", label, raw)
	case strings.Contains(lower, "decode pre shared key"):
		return fmt.Errorf("%s 预共享密钥 (PreSharedKey) 格式无效 (%s)", label, raw)
	case strings.Contains(lower, "missing local address") || strings.Contains(lower, "ip address parse error"):
		return fmt.Errorf("%s 本机内网 IP 地址格式无效，示例: 10.0.0.2/32 (%s)", label, raw)
	case strings.Contains(lower, "peers is required"):
		return fmt.Errorf("EasyTier 至少需要配置一个引导节点 (peers)，例如 tcp://public.easytier.top:11010 (%s)", raw)
	case strings.Contains(lower, "network-name is required"):
		return fmt.Errorf("EasyTier 缺少网络名称 (network-name) (%s)", raw)
	case strings.Contains(lower, "local-public-key requires local-private-key"):
		return fmt.Errorf("EasyTier 配置本地公钥时必须同时提供本地私钥 (%s)", raw)
	case strings.Contains(lower, "not a pem") || strings.Contains(lower, "is not pem"):
		return fmt.Errorf("OpenVPN 证书或私钥不是有效的 PEM 格式（需包含 BEGIN/END 头部） (%s)", raw)
	case strings.Contains(lower, "requires either cert+key or username"):
		return fmt.Errorf("OpenVPN 必须配置客户端证书+私钥，或填写用户名/密码认证 (%s)", raw)
	case strings.Contains(lower, "cert and key must both be set"):
		return fmt.Errorf("OpenVPN 使用证书认证时，客户端证书 (cert) 和私钥 (key) 必须同时填写 (%s)", raw)
	case strings.Contains(lower, "mutually exclusive"):
		return fmt.Errorf("OpenVPN 的 tls-auth、tls-crypt 与 tls-crypt-v2 互斥，只能同时启用一种 (%s)", raw)
	case strings.Contains(lower, "parse tls-auth") || strings.Contains(lower, "parse tls-crypt"):
		return fmt.Errorf("OpenVPN TLS 静态密钥内容格式无效 (%s)", raw)
	case strings.Contains(lower, "network id") || strings.Contains(lower, "zerotier"):
		if strings.Contains(lower, "identity-secret") {
			return fmt.Errorf("ZeroTier Identity Secret 格式无效 (%s)", raw)
		}
		if strings.Contains(lower, "network") {
			return fmt.Errorf("ZeroTier 网络 ID 必须为 16 位十六进制字符串，例如 8056c2e21c000001 (%s)", raw)
		}
		return fmt.Errorf("ZeroTier 配置校验失败: %s", raw)
	case strings.Contains(lower, "ssh:") || (proto == model.VPNProtocolSSH && strings.Contains(lower, "key")):
		return fmt.Errorf("SSH 私钥或口令解析失败，请核对 PEM 私钥格式与密码短语 (%s)", raw)
	default:
		return fmt.Errorf("%s 配置内核校验失败: %s", label, raw)
	}
}

type effectiveCIDREntry struct {
	cidr   string
	prefix netip.Prefix
	action string // "vpn" or "direct"
}

func collectEffectiveCIDRs(rec model.VPNProfileRecord) []effectiveCIDREntry {
	byCIDR := make(map[string]effectiveCIDREntry, len(rec.Routing.StaticRoutes)+4)

	for _, r := range rec.Routing.StaticRoutes {
		if !r.Enabled {
			continue
		}
		pfx, err := netip.ParsePrefix(r.CIDR)
		if err != nil {
			continue
		}
		addr := pfx.Addr().Unmap()
		bits := pfx.Bits()
		if pfx.Addr().Is4In6() && bits >= 96 {
			bits -= 96
		}
		pfx = netip.PrefixFrom(addr, bits).Masked()
		norm := pfx.String()
		action := model.VPNRouteActionVPN
		if r.Action == model.VPNRouteActionDirect {
			action = model.VPNRouteActionDirect
		}
		if prev, exists := byCIDR[norm]; exists {
			if prev.action == model.VPNRouteActionDirect {
				continue
			}
		}
		byCIDR[norm] = effectiveCIDREntry{cidr: norm, prefix: pfx, action: action}
	}

	if EffectiveAcceptPushedRoutes(rec) && rec.CachedPush != nil {
		for _, rawCIDR := range rec.CachedPush.Routes {
			pfx, err := netip.ParsePrefix(rawCIDR)
			if err != nil {
				continue
			}
			addr := pfx.Addr().Unmap()
			bits := pfx.Bits()
			if pfx.Addr().Is4In6() && bits >= 96 {
				bits -= 96
			}
			pfx = netip.PrefixFrom(addr, bits).Masked()
			if pfx.Bits() == 0 {
				continue
			}
			norm := pfx.String()
			// Manual static route (especially explicit exclude) takes precedence over server-pushed route.
			if _, exists := byCIDR[norm]; exists {
				continue
			}
			byCIDR[norm] = effectiveCIDREntry{cidr: norm, prefix: pfx, action: model.VPNRouteActionVPN}
		}
	}

	entries := make([]effectiveCIDREntry, 0, len(byCIDR))
	for _, e := range byCIDR {
		entries = append(entries, e)
	}
	// Longest Prefix Match (LPM): longer prefix bits first (/128 -> /32 -> /24 -> /16 -> /8 -> /0).
	// On equal prefix length, explicit "direct" exclude rules take priority over "vpn" rules.
	sort.Slice(entries, func(i, j int) bool {
		if entries[i].prefix.Bits() != entries[j].prefix.Bits() {
			return entries[i].prefix.Bits() > entries[j].prefix.Bits()
		}
		if entries[i].action != entries[j].action {
			return entries[i].action == model.VPNRouteActionDirect
		}
		return entries[i].cidr < entries[j].cidr
	})
	return entries
}

// BuildRoutingRulesAndDNS generates tiered top-priority Mihomo routing rules, DNS nameserver-policy,
// and Fake-IP filter entries for a VPN profile using its exact runtime outbound proxy name.
func BuildRoutingRulesAndDNS(profile model.VPNProfileRecord, runtimeName string) RoutingBundle {
	rec := cloneProfileRecord(profile)
	_ = NormalizeProfileRecord(&rec)

	rawName := strings.TrimSpace(runtimeName)
	if rawName == "" {
		rawName = strings.TrimSpace(rec.Name)
	}
	name := SanitizeRuntimeProxyName(rec.Protocol, rawName, rec.ID)

	bundle := RoutingBundle{
		SpecificRules:    make([]string, 0, len(rec.Routing.IntranetDomains)+len(rec.Routing.StaticRoutes)),
		NameserverPolicy: map[string][]string{},
	}

	addFakeIP := func(pattern string) {
		pattern = strings.TrimSpace(pattern)
		if pattern == "" {
			return
		}
		for _, existing := range bundle.FakeIPFilter {
			if existing == pattern {
				return
			}
		}
		bundle.FakeIPFilter = append(bundle.FakeIPFilter, pattern)
	}
	bypassFakeIP := EffectiveBypassFakeIP(rec)

	// 1. Tier 1 domain rules (placed before IP-CIDR so domain rules match without unnecessary DNS resolution).
	policyKeys := make([]string, 0, len(rec.Routing.IntranetDomains)+1)
	for _, dom := range rec.Routing.IntranetDomains {
		if strings.HasPrefix(dom, "full:") {
			exact := strings.TrimPrefix(dom, "full:")
			if exact == "" {
				continue
			}
			bundle.SpecificRules = append(bundle.SpecificRules, fmt.Sprintf("DOMAIN,%s,%s", exact, name))
			policyKeys = append(policyKeys, exact)
			if bypassFakeIP {
				addFakeIP(exact)
			}
		} else {
			bundle.SpecificRules = append(bundle.SpecificRules, fmt.Sprintf("DOMAIN-SUFFIX,%s,%s", dom, name))
			policyKeys = append(policyKeys, "+."+dom)
			if bypassFakeIP {
				addFakeIP("+." + dom)
			}
		}
	}

	// 2. Tier 1 LPM-sorted static / pushed / exclude CIDR rules.
	noResolveSuffix := ",no-resolve"
	if rec.Routing.ResolveRoutes {
		noResolveSuffix = ""
	}
	cidrEntries := collectEffectiveCIDRs(rec)
	for _, entry := range cidrEntries {
		target := name
		if entry.action == model.VPNRouteActionDirect {
			target = "DIRECT"
		}
		if entry.prefix.Addr().Unmap().Is4() {
			bundle.SpecificRules = append(bundle.SpecificRules, fmt.Sprintf("IP-CIDR,%s,%s%s", entry.cidr, target, noResolveSuffix))
		} else {
			bundle.SpecificRules = append(bundle.SpecificRules, fmt.Sprintf("IP-CIDR6,%s,%s%s", entry.cidr, target, noResolveSuffix))
		}
	}

	// 3. Tier 2 private takeover (RFC1918) or Tier 3 global takeover (NETWORK TCP/UDP).
	switch rec.Routing.EffectiveRouteMode() {
	case model.VPNRouteModePrivate:
		for _, rfc1918 := range []string{"10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"} {
			bundle.PrivateRules = append(bundle.PrivateRules, fmt.Sprintf("IP-CIDR,%s,%s%s", rfc1918, name, noResolveSuffix))
		}
	case model.VPNRouteModeGlobal:
		bundle.GlobalRules = []string{
			fmt.Sprintf("NETWORK,TCP,%s", name),
			fmt.Sprintf("NETWORK,UDP,%s", name),
		}
	}

	// 4. Merged single-profile view in Rules (Specific -> Private -> SafetyDirect + Global).
	merged := make([]string, 0, len(bundle.SpecificRules)+len(bundle.PrivateRules)+len(bundle.GlobalRules)+8)
	seenMerged := make(map[string]struct{}, len(bundle.SpecificRules)+16)
	appendMerged := func(rules []string) {
		for _, r := range rules {
			if _, dup := seenMerged[r]; dup {
				continue
			}
			seenMerged[r] = struct{}{}
			merged = append(merged, r)
		}
	}
	appendMerged(bundle.SpecificRules)
	appendMerged(bundle.PrivateRules)
	if len(bundle.GlobalRules) > 0 {
		appendMerged(GlobalSafetyDirectRules())
		appendMerged(bundle.GlobalRules)
	}
	bundle.Rules = merged

	// 5. DNS nameserver-policy & auto protocol DNS Fake-IP bypass.
	encodedHost := PercentEncodeDNSURLHost(name)
	encodedFrag := PercentEncodeProxyName(name)
	addPolicy := func(key string, server string) {
		if key == "" || server == "" {
			return
		}
		existing := bundle.NameserverPolicy[key]
		for _, s := range existing {
			if s == server {
				return
			}
		}
		bundle.NameserverPolicy[key] = append(existing, server)
	}

	if rec.Routing.AutoProtocolDNS {
		switch rec.Protocol {
		case model.VPNProtocolTailscale:
			tsDNS := "tailscale://" + encodedHost
			addPolicy("+.ts.net", tsDNS)
			if bypassFakeIP {
				addFakeIP("+.ts.net")
			}
			for _, key := range policyKeys {
				addPolicy(key, tsDNS)
			}
		case model.VPNProtocolEasyTier:
			zone := "et.net"
			if rec.EasyTier != nil && strings.TrimSpace(rec.EasyTier.TLDDNSZone) != "" {
				zone = easytier.NormalizeZone(rec.EasyTier.TLDDNSZone)
			}
			etDNS := "easytier://" + encodedHost
			addPolicy("+."+zone, etDNS)
			if bypassFakeIP {
				addFakeIP("+." + zone)
			}
			for _, key := range policyKeys {
				addPolicy(key, etDNS)
			}
		}
	}

	effectiveDNS := effectiveIntranetDNS(rec)
	if len(effectiveDNS) > 0 && len(policyKeys) > 0 {
		for _, rawDNS := range effectiveDNS {
			formatted := formatIntranetDNSServer(rawDNS, encodedFrag)
			if formatted == "" {
				continue
			}
			for _, key := range policyKeys {
				addPolicy(key, formatted)
			}
		}
	}

	return bundle
}

// DetectRoutingConflicts inspects all enabled VPN profiles (in their rule compilation priority order)
// and returns Chinese conflict hints keyed by profile ID:
//   - multiple enabled tunnels set to "global" takeover mode
//   - multiple enabled tunnels set to "private" takeover mode
//   - duplicate static/pushed CIDRs across tunnels
//   - a lower-priority tunnel's VPN CIDR shadowed by a higher-priority tunnel's "direct" exclude rule
func DetectRoutingConflicts(profiles []model.VPNProfileRecord) map[string][]string {
	type activeProfile struct {
		rec   model.VPNProfileRecord
		cidrs []effectiveCIDREntry
		mode  string
	}

	active := make([]activeProfile, 0, len(profiles))
	for _, p := range profiles {
		if !p.Enabled {
			continue
		}
		cp := cloneProfileRecord(p)
		if err := NormalizeProfileRecord(&cp); err != nil {
			continue
		}
		active = append(active, activeProfile{
			rec:   cp,
			cidrs: collectEffectiveCIDRs(cp),
			mode:  cp.Routing.EffectiveRouteMode(),
		})
	}

	conflicts := make(map[string][]string)
	addConflict := func(id, msg string) {
		if id == "" || msg == "" {
			return
		}
		for _, existing := range conflicts[id] {
			if existing == msg {
				return
			}
		}
		conflicts[id] = append(conflicts[id], msg)
	}

	// 1. Multiple global / private takeover tunnels.
	var globals []activeProfile
	var privates []activeProfile
	for _, ap := range active {
		switch ap.mode {
		case model.VPNRouteModeGlobal:
			globals = append(globals, ap)
		case model.VPNRouteModePrivate:
			privates = append(privates, ap)
		}
	}
	if len(globals) > 1 {
		first := globals[0]
		others := make([]string, 0, len(globals)-1)
		for _, g := range globals[1:] {
			others = append(others, "「"+g.rec.Name+"」")
			addConflict(g.rec.ID, fmt.Sprintf("与「%s」同时开启了「全局接管」模式，本隧道的全局兜底规则将被「%s」遮蔽，建议仅保留一条全局接管隧道", first.rec.Name, first.rec.Name))
		}
		addConflict(first.rec.ID, fmt.Sprintf("同时启用了多条「全局接管」隧道（含 %s），当前由本隧道优先承接全局流量，其余全局隧道将无法命中兜底规则", strings.Join(others, "、")))
	}
	if len(privates) > 1 {
		first := privates[0]
		for _, pr := range privates[1:] {
			addConflict(pr.rec.ID, fmt.Sprintf("与「%s」同时开启了「接管全部私网」模式，RFC1918 私网兜底规则将优先命中「%s」", first.rec.Name, first.rec.Name))
		}
	}

	// 2. Cross-tunnel CIDR duplicates and higher-priority exclude shadowing.
	for i := 0; i < len(active); i++ {
		early := active[i]
		for j := i + 1; j < len(active); j++ {
			late := active[j]
			for _, eEntry := range early.cidrs {
				for _, lEntry := range late.cidrs {
					if eEntry.cidr == lEntry.cidr {
						switch {
						case eEntry.action == model.VPNRouteActionDirect && lEntry.action == model.VPNRouteActionVPN:
							addConflict(late.rec.ID, fmt.Sprintf("路由 %s 被高优先级隧道「%s」的排除直连规则遮蔽，流量将走直连而非本隧道", lEntry.cidr, early.rec.Name))
						case eEntry.action == model.VPNRouteActionVPN && lEntry.action == model.VPNRouteActionVPN:
							addConflict(late.rec.ID, fmt.Sprintf("静态路由 %s 与高优先级隧道「%s」重复，流量将优先命中「%s」", lEntry.cidr, early.rec.Name, early.rec.Name))
							addConflict(early.rec.ID, fmt.Sprintf("静态路由 %s 与隧道「%s」存在重复配置，当前由本隧道优先命中", eEntry.cidr, late.rec.Name))
						case eEntry.action == model.VPNRouteActionVPN && lEntry.action == model.VPNRouteActionDirect:
							addConflict(late.rec.ID, fmt.Sprintf("排除直连规则 %s 位于高优先级隧道「%s」的同名网段之后，不会生效", lEntry.cidr, early.rec.Name))
						}
						continue
					}
					// Higher-priority exclude rule covers a narrower lower-priority VPN route.
					if eEntry.action == model.VPNRouteActionDirect &&
						lEntry.action == model.VPNRouteActionVPN &&
						eEntry.prefix.Addr().Is4() == lEntry.prefix.Addr().Is4() &&
						eEntry.prefix.Bits() < lEntry.prefix.Bits() &&
						eEntry.prefix.Contains(lEntry.prefix.Addr()) {
						addConflict(late.rec.ID, fmt.Sprintf("路由 %s 被高优先级隧道「%s」的排除直连规则 %s 遮蔽，流量将优先直连", lEntry.cidr, early.rec.Name, eEntry.cidr))
					}
				}
			}
		}
	}

	return conflicts
}

func formatIntranetDNSServer(rawDNS string, encodedProxyName string) string {
	s := strings.TrimSpace(rawDNS)
	if s == "" {
		return ""
	}
	if idx := strings.IndexByte(s, '#'); idx >= 0 {
		s = strings.TrimSpace(s[:idx])
	}
	if s == "" {
		return ""
	}
	lower := strings.ToLower(s)
	if lower == "system" || strings.HasPrefix(lower, "dhcp://") || strings.HasPrefix(lower, "tailscale://") || strings.HasPrefix(lower, "easytier://") {
		return s
	}

	if strings.Contains(s, "://") {
		return s + "#" + encodedProxyName
	}

	if ip, err := netip.ParseAddr(s); err == nil {
		if ip.Is6() {
			return fmt.Sprintf("udp://[%s]#%s", ip.String(), encodedProxyName)
		}
		return fmt.Sprintf("udp://%s#%s", ip.String(), encodedProxyName)
	}
	return fmt.Sprintf("udp://%s#%s", s, encodedProxyName)
}

// RenderYAMLPreview renders a 2-space indented Mihomo proxy YAML snippet together with top-priority
// intranet rules, DNS policies, and real Mihomo kernel validation results.
func RenderYAMLPreview(
	profile model.VPNProfileRecord,
	secrets VPNSecretBundle,
	revealSecrets bool,
) model.VPNYAMLPreview {
	preview := model.VPNYAMLPreview{
		Rules:           []string{},
		DNSNameservers:  map[string]string{},
		Warnings:        []string{},
		SecretsRevealed: revealSecrets,
	}

	rec := cloneProfileRecord(profile)
	if err := NormalizeProfileRecord(&rec); err != nil {
		preview.Valid = false
		preview.ValidationError = err.Error()
		return preview
	}

	if err := ValidateProfile(rec, secrets); err != nil {
		preview.Valid = false
		preview.ValidationError = err.Error()
	} else {
		preview.Valid = true
	}

	displaySecrets := secrets
	if !revealSecrets {
		displaySecrets = maskSecretBundle(secrets)
	}

	outMap, err := buildOutboundMapInternal(rec, displaySecrets, rec.Name, "", true)
	if err != nil {
		if preview.ValidationError == "" {
			preview.Valid = false
			preview.ValidationError = err.Error()
		}
		return preview
	}

	doc := map[string]any{
		"proxies": []map[string]any{outMap},
	}
	var buf bytes.Buffer
	enc := yaml.NewEncoder(&buf)
	enc.SetIndent(2)
	if encErr := enc.Encode(doc); encErr == nil {
		_ = enc.Close()
		preview.ProxyYAML = strings.TrimSpace(buf.String())
	} else {
		preview.Warnings = append(preview.Warnings, fmt.Sprintf("YAML 渲染失败: %v", encErr))
	}

	routing := BuildRoutingRulesAndDNS(rec, rec.Name)
	preview.Rules = routing.Rules
	if len(routing.FakeIPFilter) > 0 {
		preview.FakeIPFilter = routing.FakeIPFilter
	}
	if len(routing.NameserverPolicy) > 0 {
		keys := make([]string, 0, len(routing.NameserverPolicy))
		for k := range routing.NameserverPolicy {
			keys = append(keys, k)
		}
		sort.Strings(keys)
		for _, k := range keys {
			preview.DNSNameservers[k] = strings.Join(routing.NameserverPolicy[k], ", ")
		}
	}

	for _, sr := range rec.Routing.StaticRoutes {
		if sr.Enabled && (sr.CIDR == "0.0.0.0/0" || sr.CIDR == "::/0") {
			preview.Warnings = append(preview.Warnings, "静态路由包含全网段 0.0.0.0/0 或 ::/0，建议改用「全局接管」模式以兼容 Fake-IP 并自动保护回环地址")
			break
		}
	}

	if rec.Routing.EffectiveRouteMode() == model.VPNRouteModeSplit && len(routing.Rules) == 0 && !rec.Routing.IncludeInVPNGroup {
		preview.Warnings = append(preview.Warnings, "未配置内网分流规则且未加入「VPN 出口」策略组，流量不会自动经过此隧道")
	}

	return preview
}

func maskSecretBundle(in VPNSecretBundle) VPNSecretBundle {
	out := cloneVPNSecretBundle(in)
	mask := func(s string) string {
		if strings.TrimSpace(s) != "" {
			return MaskedSecretPlaceholder
		}
		return ""
	}
	out.WireGuardPrivateKey = mask(out.WireGuardPrivateKey)
	out.WireGuardPreSharedKey = mask(out.WireGuardPreSharedKey)
	if len(out.WireGuardPeerPreSharedKeys) > 0 {
		masked := make(map[string]string, len(out.WireGuardPeerPreSharedKeys))
		for k, v := range out.WireGuardPeerPreSharedKeys {
			masked[k] = mask(v)
		}
		out.WireGuardPeerPreSharedKeys = masked
	}
	out.EasyTierNetworkSecret = mask(out.EasyTierNetworkSecret)
	out.EasyTierLocalPrivateKey = mask(out.EasyTierLocalPrivateKey)
	out.TailscaleAuthKey = mask(out.TailscaleAuthKey)
	out.SSHPassword = mask(out.SSHPassword)
	out.SSHPrivateKey = mask(out.SSHPrivateKey)
	out.SSHPrivateKeyPassphrase = mask(out.SSHPrivateKeyPassphrase)
	out.MasquePrivateKey = mask(out.MasquePrivateKey)
	out.TrustTunnelPassword = mask(out.TrustTunnelPassword)
	out.TrustTunnelPrivateKey = mask(out.TrustTunnelPrivateKey)
	out.TrustTunnelCertificate = mask(out.TrustTunnelCertificate)
	out.ZeroTierIdentitySecret = mask(out.ZeroTierIdentitySecret)
	out.OpenVPNKey = mask(out.OpenVPNKey)
	out.OpenVPNTLSAuth = mask(out.OpenVPNTLSAuth)
	out.OpenVPNTLSCrypt = mask(out.OpenVPNTLSCrypt)
	out.OpenVPNTLSCryptV2 = mask(out.OpenVPNTLSCryptV2)
	out.OpenVPNPassword = mask(out.OpenVPNPassword)
	return out
}

// EndpointSummary formats a concise, zero-emoji endpoint description for UI card display.
func EndpointSummary(profile model.VPNProfileRecord) string {
	switch model.NormalizeVPNProtocol(profile.Protocol) {
	case model.VPNProtocolWireGuard:
		if profile.WireGuard == nil {
			return ""
		}
		if len(profile.WireGuard.Peers) > 0 {
			first := profile.WireGuard.Peers[0]
			base := formatHostPort(first.Server, first.Port)
			if len(profile.WireGuard.Peers) > 1 {
				return fmt.Sprintf("%s (+%d 对端)", base, len(profile.WireGuard.Peers)-1)
			}
			return base
		}
		return formatHostPort(profile.WireGuard.Server, profile.WireGuard.Port)

	case model.VPNProtocolEasyTier:
		if profile.EasyTier == nil {
			return ""
		}
		if profile.EasyTier.NetworkName != "" {
			if len(profile.EasyTier.Peers) > 0 {
				return fmt.Sprintf("%s / %d 引导节点", profile.EasyTier.NetworkName, len(profile.EasyTier.Peers))
			}
			return profile.EasyTier.NetworkName
		}
		return "EasyTier 组网"

	case model.VPNProtocolTailscale:
		if profile.Tailscale == nil {
			return "Tailscale 控制面"
		}
		if profile.Tailscale.ControlURL != "" {
			if u, err := url.Parse(profile.Tailscale.ControlURL); err == nil && u.Host != "" {
				return u.Host
			}
			return profile.Tailscale.ControlURL
		}
		if profile.Tailscale.Hostname != "" {
			return "Tailscale · " + profile.Tailscale.Hostname
		}
		return "Tailscale 控制面"

	case model.VPNProtocolZeroTier:
		if profile.ZeroTier == nil {
			return ""
		}
		return profile.ZeroTier.Network

	case model.VPNProtocolSSH:
		if profile.SSH == nil {
			return ""
		}
		addr := formatHostPort(profile.SSH.Server, profile.SSH.Port)
		if profile.SSH.Username != "" && addr != "" {
			return profile.SSH.Username + "@" + addr
		}
		return addr

	case model.VPNProtocolMasque:
		if profile.Masque == nil {
			return ""
		}
		return formatHostPort(profile.Masque.Server, profile.Masque.Port)

	case model.VPNProtocolTrustTunnel:
		if profile.TrustTunnel == nil {
			return ""
		}
		addr := formatHostPort(profile.TrustTunnel.Server, profile.TrustTunnel.Port)
		if profile.TrustTunnel.Quic {
			return addr + " (QUIC)"
		}
		return addr

	case model.VPNProtocolOpenVPN:
		if profile.OpenVPN == nil {
			return ""
		}
		addr := formatHostPort(profile.OpenVPN.Server, profile.OpenVPN.Port)
		proto := strings.ToUpper(strings.TrimSpace(profile.OpenVPN.Proto))
		if proto == "" {
			proto = "UDP"
		}
		if addr != "" {
			return fmt.Sprintf("%s (%s)", addr, proto)
		}
		return proto

	default:
		return ""
	}
}

func formatHostPort(host string, port int) string {
	host = strings.TrimSpace(host)
	if host == "" {
		return ""
	}
	if port <= 0 {
		return host
	}
	if strings.Contains(host, ":") && !strings.HasPrefix(host, "[") {
		return fmt.Sprintf("[%s]:%d", host, port)
	}
	return fmt.Sprintf("%s:%d", host, port)
}
