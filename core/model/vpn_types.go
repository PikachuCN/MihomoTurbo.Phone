package model

import "strings"

// VPNProtocol identifies one of the 8 embedded Mihomo VPN outbound protocols supported by MihomoTurbo.
type VPNProtocol = string

const (
	VPNProtocolWireGuard   VPNProtocol = "wireguard"
	VPNProtocolEasyTier    VPNProtocol = "easytier"
	VPNProtocolTailscale   VPNProtocol = "tailscale"
	VPNProtocolSSH         VPNProtocol = "ssh"
	VPNProtocolMasque      VPNProtocol = "masque"
	VPNProtocolTrustTunnel VPNProtocol = "trusttunnel"
	VPNProtocolZeroTier    VPNProtocol = "zerotier"
	VPNProtocolOpenVPN     VPNProtocol = "openvpn"
)

// VPN runtime connection state constants.
const (
	VPNStateDisabled     = "disabled"
	VPNStateIdle         = "idle"
	VPNStateConnecting   = "connecting"
	VPNStateConnected    = "connected"
	VPNStateAuthRequired = "auth_required"
	VPNStateError        = "error"
)

// AllVPNProtocols returns the ordered list of all 8 supported VPN protocols.
func AllVPNProtocols() []VPNProtocol {
	return []VPNProtocol{
		VPNProtocolTailscale,
		VPNProtocolEasyTier,
		VPNProtocolZeroTier,
		VPNProtocolWireGuard,
		VPNProtocolOpenVPN,
		VPNProtocolSSH,
		VPNProtocolMasque,
		VPNProtocolTrustTunnel,
	}
}

// NormalizeVPNProtocol normalizes a raw protocol string (including aliases like "wg") to its canonical value.
func NormalizeVPNProtocol(raw string) VPNProtocol {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "wg", "wireguard":
		return VPNProtocolWireGuard
	case "easytier", "et":
		return VPNProtocolEasyTier
	case "tailscale", "ts":
		return VPNProtocolTailscale
	case "ssh":
		return VPNProtocolSSH
	case "masque":
		return VPNProtocolMasque
	case "trusttunnel":
		return VPNProtocolTrustTunnel
	case "zerotier", "zt":
		return VPNProtocolZeroTier
	case "openvpn", "ovpn":
		return VPNProtocolOpenVPN
	default:
		return strings.ToLower(strings.TrimSpace(raw))
	}
}

// IsValidVPNProtocol reports whether protocol is one of the 8 supported VPN protocols.
func IsValidVPNProtocol(protocol string) bool {
	switch NormalizeVPNProtocol(protocol) {
	case VPNProtocolWireGuard,
		VPNProtocolEasyTier,
		VPNProtocolTailscale,
		VPNProtocolSSH,
		VPNProtocolMasque,
		VPNProtocolTrustTunnel,
		VPNProtocolZeroTier,
		VPNProtocolOpenVPN:
		return true
	default:
		return false
	}
}

// VPNProtocolDisplayName returns the clean zero-emoji display name for a VPN protocol.
func VPNProtocolDisplayName(protocol string) string {
	switch NormalizeVPNProtocol(protocol) {
	case VPNProtocolWireGuard:
		return "WireGuard"
	case VPNProtocolEasyTier:
		return "EasyTier"
	case VPNProtocolTailscale:
		return "Tailscale"
	case VPNProtocolSSH:
		return "SSH"
	case VPNProtocolMasque:
		return "MASQUE"
	case VPNProtocolTrustTunnel:
		return "TrustTunnel"
	case VPNProtocolZeroTier:
		return "ZeroTier"
	case VPNProtocolOpenVPN:
		return "OpenVPN"
	default:
		return strings.TrimSpace(protocol)
	}
}

// VPN routing mode constants.
const (
	VPNRouteModeSplit   = "split"
	VPNRouteModePrivate = "private"
	VPNRouteModeGlobal  = "global"
)

// VPN static route action constants.
const (
	VPNRouteActionVPN    = "vpn"
	VPNRouteActionDirect = "direct"
)

// BoolPtr returns a pointer to v.
func BoolPtr(v bool) *bool {
	return &v
}

// VPNStaticRoute represents one structured static route bound to a VPN profile.
type VPNStaticRoute struct {
	CIDR    string `json:"cidr"`
	Action  string `json:"action"`         // "vpn" (default) | "direct" (exclude/bypass)
	Enabled bool   `json:"enabled"`        // whether this route takes effect
	Note    string `json:"note,omitempty"` // optional Chinese/ASCII remark
}

// VPNPushedState persists the latest server-pushed routes/DNS observed from OpenVPN PUSH_REPLY
// so pushed routes survive restarts and prevent redundant hot-reload loops.
type VPNPushedState struct {
	AssignedIPs     []string `json:"assignedIps,omitempty"`
	Routes          []string `json:"routes,omitempty"`
	DNS             []string `json:"dns,omitempty"`
	RedirectGateway bool     `json:"redirectGateway,omitempty"`
	UpdatedAt       string   `json:"updatedAt,omitempty"`
}

// VPNRoutingConfig defines static routing, split/private/global takeover, DNS/Fake-IP policy, and dialer chaining.
type VPNRoutingConfig struct {
	IntranetCIDRs      []string         `json:"intranetCidrs"`
	StaticRoutes       []VPNStaticRoute `json:"staticRoutes,omitempty"`
	IntranetDomains    []string         `json:"intranetDomains"`
	IntranetDNS        []string         `json:"intranetDns"`
	RouteMode          string           `json:"routeMode,omitempty"`          // "split" (default), "private", "global"
	ResolveRoutes      bool             `json:"resolveRoutes,omitempty"`      // false => emit no-resolve; true => allow DNS resolution before IP-CIDR match
	BypassFakeIP       *bool            `json:"bypassFakeIp,omitempty"`       // nil/true => append IntranetDomains to dns.fake-ip-filter
	AcceptPushedRoutes *bool            `json:"acceptPushedRoutes,omitempty"` // OpenVPN: nil/true => auto merge PUSH_REPLY routes
	AcceptPushedDNS    *bool            `json:"acceptPushedDns,omitempty"`    // OpenVPN: nil/true => auto merge PUSH_REPLY DNS
	AutoProtocolDNS    bool             `json:"autoProtocolDns"`
	IncludeInVPNGroup  bool             `json:"includeInVpnGroup"`
	DialerProxy        string           `json:"dialerProxy,omitempty"`
	IPVersion          string           `json:"ipVersion,omitempty"` // "", "dual", "ipv4", "ipv6", "ipv4-prefer", "ipv6-prefer"
}

// EffectiveRouteMode returns the canonical route mode ("split", "private", or "global").
func (c VPNRoutingConfig) EffectiveRouteMode() string {
	switch strings.ToLower(strings.TrimSpace(c.RouteMode)) {
	case VPNRouteModePrivate:
		return VPNRouteModePrivate
	case VPNRouteModeGlobal:
		return VPNRouteModeGlobal
	default:
		return VPNRouteModeSplit
	}
}

// EffectiveBypassFakeIP reports whether intranet/protocol domains should be appended to dns.fake-ip-filter.
func (c VPNRoutingConfig) EffectiveBypassFakeIP() bool {
	return c.BypassFakeIP == nil || *c.BypassFakeIP
}

// EffectiveAcceptPushedRoutes reports whether server-pushed OpenVPN routes should be merged automatically.
func (c VPNRoutingConfig) EffectiveAcceptPushedRoutes() bool {
	return c.AcceptPushedRoutes == nil || *c.AcceptPushedRoutes
}

// EffectiveAcceptPushedDNS reports whether server-pushed OpenVPN DNS servers should be merged automatically.
func (c VPNRoutingConfig) EffectiveAcceptPushedDNS() bool {
	return c.AcceptPushedDNS == nil || *c.AcceptPushedDNS
}

// DefaultVPNRoutingConfig returns sensible default intranet routing settings for a given VPN protocol.
func DefaultVPNRoutingConfig(protocol VPNProtocol) VPNRoutingConfig {
	cfg := VPNRoutingConfig{
		IntranetCIDRs:      []string{},
		IntranetDomains:    []string{},
		IntranetDNS:        []string{},
		RouteMode:          VPNRouteModeSplit,
		BypassFakeIP:       BoolPtr(true),
		AcceptPushedRoutes: BoolPtr(true),
		AcceptPushedDNS:    BoolPtr(true),
		AutoProtocolDNS:    false,
		IncludeInVPNGroup:  true,
	}
	switch NormalizeVPNProtocol(protocol) {
	case VPNProtocolTailscale:
		cfg.IntranetCIDRs = []string{"100.64.0.0/10"}
		cfg.StaticRoutes = []VPNStaticRoute{
			{CIDR: "100.64.0.0/10", Action: VPNRouteActionVPN, Enabled: true},
		}
		cfg.IntranetDomains = []string{"ts.net"}
		cfg.AutoProtocolDNS = true
	case VPNProtocolEasyTier:
		cfg.IntranetDomains = []string{"et.net"}
		cfg.AutoProtocolDNS = true
	}
	return cfg
}

// VPNProbeConfig configures how a VPN profile's intranet or tunnel connectivity is probed.
type VPNProbeConfig struct {
	Mode      string `json:"mode"`                // "auto", "tcp", "http"
	Target    string `json:"target,omitempty"`    // e.g. "10.0.0.1:22" or "http://192.168.10.1:8080"
	TimeoutMs int    `json:"timeoutMs,omitempty"` // default 8000
}

// DefaultVPNProbeConfig returns default connectivity probe parameters.
func DefaultVPNProbeConfig() VPNProbeConfig {
	return VPNProbeConfig{
		Mode:      "auto",
		TimeoutMs: 8000,
	}
}

// AmneziaWGConfig defines optional AmneziaWG obfuscation parameters for WireGuard outbounds.
type AmneziaWGConfig struct {
	Version                int    `json:"version,omitempty"`
	JC                     int    `json:"jc,omitempty"`
	JMin                   int    `json:"jmin,omitempty"`
	JMax                   int    `json:"jmax,omitempty"`
	S1                     int    `json:"s1,omitempty"`
	S2                     int    `json:"s2,omitempty"`
	S3                     int    `json:"s3,omitempty"`
	S4                     int    `json:"s4,omitempty"`
	H1                     string `json:"h1,omitempty"`
	H2                     string `json:"h2,omitempty"`
	H3                     string `json:"h3,omitempty"`
	H4                     string `json:"h4,omitempty"`
	I1                     string `json:"i1,omitempty"`
	I2                     string `json:"i2,omitempty"`
	I3                     string `json:"i3,omitempty"`
	I4                     string `json:"i4,omitempty"`
	I5                     string `json:"i5,omitempty"`
	J1                     string `json:"j1,omitempty"`
	J2                     string `json:"j2,omitempty"`
	J3                     string `json:"j3,omitempty"`
	Itime                  int64  `json:"itime,omitempty"`
	HeaderProtectionKey    string `json:"headerProtectionKey,omitempty"`
	ContentPaddingAddition string `json:"contentPaddingAddition,omitempty"`
	RekeyAfterTime         string `json:"rekeyAfterTime,omitempty"`
	RekeyTimeout           string `json:"rekeyTimeout,omitempty"`
	RejectAfterTime        string `json:"rejectAfterTime,omitempty"`
	KeepaliveTimeout       string `json:"keepaliveTimeout,omitempty"`
	MaxHandshakeAttempts   string `json:"maxHandshakeAttempts,omitempty"`
	RandomTrailers         bool   `json:"randomTrailers,omitempty"`
	DisableCookies         bool   `json:"disableCookies,omitempty"`
}

// WireGuardPeerConfig describes one peer in a multi-peer WireGuard outbound (non-sensitive fields only).
type WireGuardPeerConfig struct {
	Server     string   `json:"server"`
	Port       int      `json:"port"`
	PublicKey  string   `json:"publicKey"`
	AllowedIPs []string `json:"allowedIps,omitempty"`
	Reserved   []int    `json:"reserved,omitempty"`
}

// WireGuardVPNConfig holds non-sensitive WireGuard outbound settings (privateKey/preSharedKey live in SecretVault).
type WireGuardVPNConfig struct {
	Server                  string                `json:"server,omitempty"`
	Port                    int                   `json:"port,omitempty"`
	IP                      string                `json:"ip,omitempty"`
	IPv6                    string                `json:"ipv6,omitempty"`
	PublicKey               string                `json:"publicKey,omitempty"`
	AllowedIPs              []string              `json:"allowedIps,omitempty"`
	Reserved                []int                 `json:"reserved,omitempty"`
	MTU                     int                   `json:"mtu,omitempty"`
	Workers                 int                   `json:"workers,omitempty"`
	PersistentKeepalive     int                   `json:"persistentKeepalive,omitempty"`
	UDP                     bool                  `json:"udp"`
	RemoteDNSResolve        bool                  `json:"remoteDnsResolve,omitempty"`
	DNS                     []string              `json:"dns,omitempty"`
	IPStackMode             string                `json:"ipStackMode,omitempty"`          // "auto", "mips", "gvisor"
	CongestionController    string                `json:"congestionController,omitempty"` // "cubic", "reno", "bbr", "bbr3"
	RefreshServerIPInterval int                   `json:"refreshServerIpInterval,omitempty"`
	Peers                   []WireGuardPeerConfig `json:"peers,omitempty"`
	AmneziaWG               *AmneziaWGConfig      `json:"amneziaWg,omitempty"`
}

// EasyTierVPNConfig holds non-sensitive EasyTier overlay mesh settings (networkSecret/localPrivateKey live in SecretVault).
type EasyTierVPNConfig struct {
	NetworkName         string   `json:"networkName"`
	Hostname            string   `json:"hostname,omitempty"`
	IPv4                string   `json:"ipv4,omitempty"`
	DHCP                bool     `json:"dhcp,omitempty"`
	Peers               []string `json:"peers,omitempty"`
	Listeners           []string `json:"listeners,omitempty"`
	NoListener          *bool    `json:"noListener,omitempty"`
	MappedListeners     []string `json:"mappedListeners,omitempty"`
	ExitNodes           []string `json:"exitNodes,omitempty"`
	ProxyNetworks       []string `json:"proxyNetworks,omitempty"`
	InstanceName        string   `json:"instanceName,omitempty"`
	TLDDNSZone          string   `json:"tldDnsZone,omitempty"`
	UDP                 bool     `json:"udp"`
	AcceptDNS           *bool    `json:"acceptDns,omitempty"`
	EnableExitNode      *bool    `json:"enableExitNode,omitempty"`
	EnableEncryption    *bool    `json:"enableEncryption,omitempty"`
	EncryptionAlgorithm string   `json:"encryptionAlgorithm,omitempty"`
	PrivateMode         *bool    `json:"privateMode,omitempty"`
	LatencyFirst        *bool    `json:"latencyFirst,omitempty"`
	DisableP2P          *bool    `json:"disableP2p,omitempty"`
	EnableKCPProxy      *bool    `json:"enableKcpProxy,omitempty"`
	DisableKCPInput     *bool    `json:"disableKcpInput,omitempty"`
	EnableQUICProxy     *bool    `json:"enableQuicProxy,omitempty"`
	DisableQUICInput    *bool    `json:"disableQuicInput,omitempty"`
	MTU                 int      `json:"mtu,omitempty"`
	SecureMode          *bool    `json:"secureMode,omitempty"`
	LocalPublicKey      string   `json:"localPublicKey,omitempty"`
}

// TailscaleVPNConfig holds non-sensitive Tailscale / Headscale outbound settings (authKey lives in SecretVault).
type TailscaleVPNConfig struct {
	Hostname               string `json:"hostname,omitempty"`
	ControlURL             string `json:"controlUrl,omitempty"`
	Ephemeral              bool   `json:"ephemeral,omitempty"`
	UDP                    bool   `json:"udp"`
	AcceptRoutes           *bool  `json:"acceptRoutes,omitempty"`
	ExitNode               string `json:"exitNode,omitempty"`
	ExitNodeAllowLANAccess *bool  `json:"exitNodeAllowLanAccess,omitempty"`
}

// SSHVPNConfig holds non-sensitive SSH tunnel outbound settings (password/privateKey/passphrase live in SecretVault).
type SSHVPNConfig struct {
	Server            string   `json:"server"`
	Port              int      `json:"port"`
	Username          string   `json:"username"`
	AuthType          string   `json:"authType"` // "password" or "key"
	HostKey           []string `json:"hostKey,omitempty"`
	HostKeyAlgorithms []string `json:"hostKeyAlgorithms,omitempty"`
}

// MasqueVPNConfig holds non-sensitive MASQUE (HTTP/3 or HTTP/2 IP tunnel) settings (privateKey lives in SecretVault).
type MasqueVPNConfig struct {
	Server               string   `json:"server"`
	Port                 int      `json:"port"`
	PublicKey            string   `json:"publicKey"`
	IP                   string   `json:"ip,omitempty"`
	IPv6                 string   `json:"ipv6,omitempty"`
	URI                  string   `json:"uri,omitempty"`
	SNI                  string   `json:"sni,omitempty"`
	Network              string   `json:"network,omitempty"` // "", "h3", "h2", "h3-l4proxy"
	MTU                  int      `json:"mtu,omitempty"`
	UDP                  bool     `json:"udp"`
	HandshakeTimeout     int      `json:"handshakeTimeout,omitempty"`
	SkipCertVerify       bool     `json:"skipCertVerify,omitempty"`
	CongestionController string   `json:"congestionController,omitempty"`
	CWND                 int      `json:"cwnd,omitempty"`
	BBRProfile           string   `json:"bbrProfile,omitempty"`
	IPStackMode          string   `json:"ipStackMode,omitempty"` // "auto", "mips", "gvisor"
	RemoteDNSResolve     bool     `json:"remoteDnsResolve,omitempty"`
	DNS                  []string `json:"dns,omitempty"`
}

// TrustTunnelVPNConfig holds non-sensitive TrustTunnel outbound settings (password/privateKey/certificate live in SecretVault).
type TrustTunnelVPNConfig struct {
	Server               string   `json:"server"`
	Port                 int      `json:"port"`
	Username             string   `json:"username,omitempty"`
	SNI                  string   `json:"sni,omitempty"`
	ALPN                 []string `json:"alpn,omitempty"`
	ClientFingerprint    string   `json:"clientFingerprint,omitempty"`
	SkipCertVerify       bool     `json:"skipCertVerify,omitempty"`
	NameCertVerify       string   `json:"nameCertVerify,omitempty"`
	Fingerprint          string   `json:"fingerprint,omitempty"`
	UDP                  bool     `json:"udp"`
	HealthCheck          bool     `json:"healthCheck,omitempty"`
	Quic                 bool     `json:"quic,omitempty"`
	CongestionController string   `json:"congestionController,omitempty"`
	CWND                 int      `json:"cwnd,omitempty"`
	BBRProfile           string   `json:"bbrProfile,omitempty"`
	MaxConnections       int      `json:"maxConnections,omitempty"`
	MinStreams           int      `json:"minStreams,omitempty"`
	MaxStreams           int      `json:"maxStreams,omitempty"`
}

// ZeroTierOrbitConfig defines one custom Moon orbit entry for ZeroTier.
type ZeroTierOrbitConfig struct {
	World string `json:"world"`
	Seed  string `json:"seed"`
}

// ZeroTierVPNConfig holds non-sensitive ZeroTier overlay settings (identitySecret lives in SecretVault).
type ZeroTierVPNConfig struct {
	Network              string                `json:"network"`
	Planet               string                `json:"planet,omitempty"`
	MTU                  int                   `json:"mtu,omitempty"`
	PhysicalMTU          int                   `json:"physicalMtu,omitempty"`
	UDP                  bool                  `json:"udp"`
	RemoteDNSResolve     bool                  `json:"remoteDnsResolve,omitempty"`
	DNS                  []string              `json:"dns,omitempty"`
	LowBandwidth         bool                  `json:"lowBandwidth,omitempty"`
	EncryptedHello       bool                  `json:"encryptedHello,omitempty"`
	PrimaryPort          int                   `json:"primaryPort,omitempty"`
	SecondaryPort        int                   `json:"secondaryPort,omitempty"`
	TCPFallbackMode      string                `json:"tcpFallbackMode,omitempty"`
	TCPFallbackRelay     string                `json:"tcpFallbackRelay,omitempty"`
	Orbit                []ZeroTierOrbitConfig `json:"orbit,omitempty"`
	IPStackMode          string                `json:"ipStackMode,omitempty"`
	CongestionController string                `json:"congestionController,omitempty"`
	RemoteTraceTarget    string                `json:"remoteTraceTarget,omitempty"`
	RemoteTraceLevel     uint64                `json:"remoteTraceLevel,omitempty"`
}

// OpenVPNConfig holds non-sensitive OpenVPN outbound settings (key/tlsAuth/tlsCrypt/tlsCryptV2/password live in SecretVault).
type OpenVPNConfig struct {
	Server               string            `json:"server"`
	Port                 int               `json:"port"`
	Proto                string            `json:"proto,omitempty"` // "udp", "tcp"
	Dev                  string            `json:"dev,omitempty"`   // "tun"
	Cipher               string            `json:"cipher,omitempty"`
	DataCiphers          []string          `json:"dataCiphers,omitempty"`
	DataCipherFallback   string            `json:"dataCipherFallback,omitempty"`
	Auth                 string            `json:"auth,omitempty"`
	CompLZO              string            `json:"compLzo,omitempty"`
	KeyDirection         string            `json:"keyDirection,omitempty"`
	Username             string            `json:"username,omitempty"`
	Ping                 int               `json:"ping,omitempty"`
	PingRestart          int               `json:"pingRestart,omitempty"`
	TranWindow           *int              `json:"tranWindow,omitempty"`
	HandshakeTimeout     int               `json:"handshakeTimeout,omitempty"`
	MTU                  int               `json:"mtu,omitempty"`
	UDP                  bool              `json:"udp"`
	RemoteDNSResolve     bool              `json:"remoteDnsResolve,omitempty"`
	DNS                  []string          `json:"dns,omitempty"`
	IPStackMode          string            `json:"ipStackMode,omitempty"`
	CongestionController string            `json:"congestionController,omitempty"`
	PeerInfo             map[string]string `json:"peerInfo,omitempty"`
	CA                   string            `json:"ca"`
	Cert                 string            `json:"cert,omitempty"`
}

// VPNSecretsInput carries write-only sensitive VPN credentials submitted by the user or an importer.
// Empty string fields preserve existing vaulted credentials during edits unless the corresponding Clear* flag is set.
type VPNSecretsInput struct {
	// WireGuard
	WireGuardPrivateKey        string            `json:"wireguardPrivateKey,omitempty"`
	WireGuardPreSharedKey      string            `json:"wireguardPreSharedKey,omitempty"`
	WireGuardPeerPreSharedKeys map[string]string `json:"wireguardPeerPreSharedKeys,omitempty"`
	ClearWireGuardPreSharedKey bool              `json:"clearWireguardPreSharedKey,omitempty"`

	// EasyTier
	EasyTierNetworkSecret        string `json:"easytierNetworkSecret,omitempty"`
	EasyTierLocalPrivateKey      string `json:"easytierLocalPrivateKey,omitempty"`
	ClearEasyTierNetworkSecret   bool   `json:"clearEasytierNetworkSecret,omitempty"`
	ClearEasyTierLocalPrivateKey bool   `json:"clearEasytierLocalPrivateKey,omitempty"`

	// Tailscale
	TailscaleAuthKey      string `json:"tailscaleAuthKey,omitempty"`
	ClearTailscaleAuthKey bool   `json:"clearTailscaleAuthKey,omitempty"`

	// SSH
	SSHPassword             string `json:"sshPassword,omitempty"`
	SSHPrivateKey           string `json:"sshPrivateKey,omitempty"`
	SSHPrivateKeyPassphrase string `json:"sshPrivateKeyPassphrase,omitempty"`
	ClearSSHPassword        bool   `json:"clearSshPassword,omitempty"`
	ClearSSHPrivateKey      bool   `json:"clearSshPrivateKey,omitempty"`
	ClearSSHPassphrase      bool   `json:"clearSshPassphrase,omitempty"`

	// MASQUE
	MasquePrivateKey string `json:"masquePrivateKey,omitempty"`

	// TrustTunnel
	TrustTunnelPassword         string `json:"trusttunnelPassword,omitempty"`
	TrustTunnelPrivateKey       string `json:"trusttunnelPrivateKey,omitempty"`
	TrustTunnelCertificate      string `json:"trusttunnelCertificate,omitempty"`
	ClearTrustTunnelPassword    bool   `json:"clearTrusttunnelPassword,omitempty"`
	ClearTrustTunnelPrivateKey  bool   `json:"clearTrusttunnelPrivateKey,omitempty"`
	ClearTrustTunnelCertificate bool   `json:"clearTrusttunnelCertificate,omitempty"`

	// ZeroTier
	ZeroTierIdentitySecret      string `json:"zerotierIdentitySecret,omitempty"`
	ClearZeroTierIdentitySecret bool   `json:"clearZerotierIdentitySecret,omitempty"`

	// OpenVPN
	OpenVPNKey             string `json:"openvpnKey,omitempty"`
	OpenVPNTLSAuth         string `json:"openvpnTlsAuth,omitempty"`
	OpenVPNTLSCrypt        string `json:"openvpnTlsCrypt,omitempty"`
	OpenVPNTLSCryptV2      string `json:"openvpnTlsCryptV2,omitempty"`
	OpenVPNPassword        string `json:"openvpnPassword,omitempty"`
	ClearOpenVPNKey        bool   `json:"clearOpenvpnKey,omitempty"`
	ClearOpenVPNTLSAuth    bool   `json:"clearOpenvpnTlsAuth,omitempty"`
	ClearOpenVPNTLSCrypt   bool   `json:"clearOpenvpnTlsCrypt,omitempty"`
	ClearOpenVPNTLSCryptV2 bool   `json:"clearOpenvpnTlsCryptV2,omitempty"`
	ClearOpenVPNPassword   bool   `json:"clearOpenvpnPassword,omitempty"`
}

// VPNSecretMask exposes boolean presence flags for stored credentials without ever leaking secret values.
type VPNSecretMask struct {
	HasWireGuardPrivateKey   bool `json:"hasWireguardPrivateKey"`
	HasWireGuardPreSharedKey bool `json:"hasWireguardPreSharedKey"`
	HasEasyTierNetworkSecret bool `json:"hasEasytierNetworkSecret"`
	HasEasyTierLocalPrivKey  bool `json:"hasEasytierLocalPrivateKey"`
	HasTailscaleAuthKey      bool `json:"hasTailscaleAuthKey"`
	HasSSHPassword           bool `json:"hasSshPassword"`
	HasSSHPrivateKey         bool `json:"hasSshPrivateKey"`
	HasSSHPassphrase         bool `json:"hasSshPassphrase"`
	HasMasquePrivateKey      bool `json:"hasMasquePrivateKey"`
	HasTrustTunnelPassword   bool `json:"hasTrusttunnelPassword"`
	HasTrustTunnelPrivateKey bool `json:"hasTrusttunnelPrivateKey"`
	HasTrustTunnelCert       bool `json:"hasTrusttunnelCertificate"`
	HasZeroTierIdentity      bool `json:"hasZerotierIdentitySecret"`
	HasOpenVPNKey            bool `json:"hasOpenvpnKey"`
	HasOpenVPNTLSAuth        bool `json:"hasOpenvpnTlsAuth"`
	HasOpenVPNTLSCrypt       bool `json:"hasOpenvpnTlsCrypt"`
	HasOpenVPNTLSCryptV2     bool `json:"hasOpenvpnTlsCryptV2"`
	HasOpenVPNPassword       bool `json:"hasOpenvpnPassword"`
}

// VPNRuntimeInfo captures live connection status, interactive auth links/IDs, server push state, and latest probe telemetry.
type VPNRuntimeInfo struct {
	State                 string   `json:"state"` // "disabled" | "idle" | "connecting" | "connected" | "auth_required" | "error"
	RuntimeProxyName      string   `json:"runtimeProxyName,omitempty"`
	AuthURL               string   `json:"authUrl,omitempty"`
	ZeroTierNodeID        string   `json:"zeroTierNodeId,omitempty"`
	EasyTierInstanceID    string   `json:"easyTierInstanceId,omitempty"`
	PeerSummary           string   `json:"peerSummary,omitempty"`
	AssignedIPs           []string `json:"assignedIps,omitempty"`
	PushedRoutes          []string `json:"pushedRoutes,omitempty"`
	PushedDNS             []string `json:"pushedDns,omitempty"`
	PushedRedirectGateway bool     `json:"pushedRedirectGateway,omitempty"`
	LastMessage           string   `json:"lastMessage,omitempty"`
	LastProbeOK           bool     `json:"lastProbeOk"`
	LastProbeMode         string   `json:"lastProbeMode,omitempty"`
	LastProbeRTTMs        int      `json:"lastProbeRttMs,omitempty"`
	LastProbeTarget       string   `json:"lastProbeTarget,omitempty"`
	LastProbeError        string   `json:"lastProbeError,omitempty"`
	LastProbeAt           string   `json:"lastProbeAt,omitempty"`
	UpdatedAt             string   `json:"updatedAt,omitempty"`
}

// VPNProfileRecord is the persisted non-sensitive representation of one VPN tunnel in vpn_profiles.json.
type VPNProfileRecord struct {
	ID          string                `json:"id"`
	Name        string                `json:"name"`
	Protocol    VPNProtocol           `json:"protocol"`
	Enabled     bool                  `json:"enabled"`
	Note        string                `json:"note,omitempty"`
	SortOrder   int                   `json:"sortOrder"`
	Routing     VPNRoutingConfig      `json:"routing"`
	Probe       VPNProbeConfig        `json:"probe"`
	CachedPush  *VPNPushedState       `json:"cachedPush,omitempty"`
	WireGuard   *WireGuardVPNConfig   `json:"wireguard,omitempty"`
	EasyTier    *EasyTierVPNConfig    `json:"easytier,omitempty"`
	Tailscale   *TailscaleVPNConfig   `json:"tailscale,omitempty"`
	SSH         *SSHVPNConfig         `json:"ssh,omitempty"`
	Masque      *MasqueVPNConfig      `json:"masque,omitempty"`
	TrustTunnel *TrustTunnelVPNConfig `json:"trusttunnel,omitempty"`
	ZeroTier    *ZeroTierVPNConfig    `json:"zerotier,omitempty"`
	OpenVPN     *OpenVPNConfig        `json:"openvpn,omitempty"`
	CreatedAt   string                `json:"createdAt,omitempty"`
	UpdatedAt   string                `json:"updatedAt,omitempty"`
}

// VPNProfileSummary is the sanitized card-level view returned to the VPN Center list screen.
type VPNProfileSummary struct {
	ID               string           `json:"id"`
	Name             string           `json:"name"`
	Protocol         VPNProtocol      `json:"protocol"`
	Enabled          bool             `json:"enabled"`
	Note             string           `json:"note,omitempty"`
	SortOrder        int              `json:"sortOrder"`
	EndpointSummary  string           `json:"endpointSummary"`
	Routing          VPNRoutingConfig `json:"routing"`
	Probe            VPNProbeConfig   `json:"probe"`
	CachedPush       *VPNPushedState  `json:"cachedPush,omitempty"`
	RoutingConflicts []string         `json:"routingConflicts,omitempty"`
	RuleCount        int              `json:"ruleCount"`
	SecretMask       VPNSecretMask    `json:"secretMask"`
	Runtime          VPNRuntimeInfo   `json:"runtime"`
	HasStateDir      bool             `json:"hasStateDir"`
	CreatedAt        string           `json:"createdAt,omitempty"`
	UpdatedAt        string           `json:"updatedAt,omitempty"`
}

// VPNProfileDetail is returned when opening a VPN profile in the editor sheet (sanitized, no raw secrets).
type VPNProfileDetail struct {
	Profile    VPNProfileRecord `json:"profile"`
	SecretMask VPNSecretMask    `json:"secretMask"`
	Runtime    VPNRuntimeInfo   `json:"runtime"`
}

// VPNProfileInput carries a complete create or update submission from the UI or an importer.
type VPNProfileInput struct {
	ID          string                `json:"id,omitempty"`
	Name        string                `json:"name"`
	Protocol    VPNProtocol           `json:"protocol"`
	Enabled     bool                  `json:"enabled"`
	Note        string                `json:"note,omitempty"`
	SortOrder   int                   `json:"sortOrder,omitempty"`
	Routing     VPNRoutingConfig      `json:"routing"`
	Probe       VPNProbeConfig        `json:"probe"`
	WireGuard   *WireGuardVPNConfig   `json:"wireguard,omitempty"`
	EasyTier    *EasyTierVPNConfig    `json:"easytier,omitempty"`
	Tailscale   *TailscaleVPNConfig   `json:"tailscale,omitempty"`
	SSH         *SSHVPNConfig         `json:"ssh,omitempty"`
	Masque      *MasqueVPNConfig      `json:"masque,omitempty"`
	TrustTunnel *TrustTunnelVPNConfig `json:"trusttunnel,omitempty"`
	ZeroTier    *ZeroTierVPNConfig    `json:"zerotier,omitempty"`
	OpenVPN     *OpenVPNConfig        `json:"openvpn,omitempty"`
	Secrets     VPNSecretsInput       `json:"secrets"`
}

// ToRecord converts VPNProfileInput into its non-sensitive VPNProfileRecord representation.
func (in VPNProfileInput) ToRecord() VPNProfileRecord {
	return VPNProfileRecord{
		ID:          in.ID,
		Name:        in.Name,
		Protocol:    in.Protocol,
		Enabled:     in.Enabled,
		Note:        in.Note,
		SortOrder:   in.SortOrder,
		Routing:     in.Routing,
		Probe:       in.Probe,
		WireGuard:   in.WireGuard,
		EasyTier:    in.EasyTier,
		Tailscale:   in.Tailscale,
		SSH:         in.SSH,
		Masque:      in.Masque,
		TrustTunnel: in.TrustTunnel,
		ZeroTier:    in.ZeroTier,
		OpenVPN:     in.OpenVPN,
	}
}

// VPNImportResult wraps a pre-filled VPNProfileInput generated from an external config file or YAML snippet.
type VPNImportResult struct {
	Input    VPNProfileInput `json:"input"`
	Source   string          `json:"source"` // "wireguard_conf", "openvpn_ovpn", "mihomo_yaml"
	Notes    []string        `json:"notes"`
	Warnings []string        `json:"warnings"`
}

// VPNYAMLPreview contains rendered Mihomo proxy YAML, top-priority intranet rules, DNS policies, and validation status.
type VPNYAMLPreview struct {
	ProxyYAML       string            `json:"proxyYaml"`
	Rules           []string          `json:"rules"`
	FakeIPFilter    []string          `json:"fakeIpFilter,omitempty"`
	DNSNameservers  map[string]string `json:"dnsNameservers,omitempty"`
	Conflicts       []string          `json:"conflicts,omitempty"`
	Valid           bool              `json:"valid"`
	ValidationError string            `json:"validationError,omitempty"`
	Warnings        []string          `json:"warnings,omitempty"`
	SecretsRevealed bool              `json:"secretsRevealed"`
}

// SyncVPNPushedRoutesResult is returned by RPC "sync_vpn_pushed_routes".
type SyncVPNPushedRoutesResult struct {
	ProfileID string           `json:"profileId"`
	Pushed    VPNPushedState   `json:"pushed"`
	Changed   bool             `json:"changed"`
	Reloaded  bool             `json:"reloaded"`
	Detail    VPNProfileDetail `json:"detail"`
	Message   string           `json:"message"`
}

// PromoteVPNPushedRoutesResult is returned by RPC "promote_vpn_pushed_routes".
type PromoteVPNPushedRoutesResult struct {
	ProfileID   string           `json:"profileId"`
	AddedRoutes int              `json:"addedRoutes"`
	AddedDNS    int              `json:"addedDns"`
	Detail      VPNProfileDetail `json:"detail"`
	Message     string           `json:"message"`
}

// VPNProbeResult reports the outcome of probing a VPN profile's intranet or tunnel reachability.
type VPNProbeResult struct {
	ProfileID string `json:"profileId"`
	OK        bool   `json:"ok"`
	Mode      string `json:"mode"` // "tcp", "http", "wake"
	Target    string `json:"target"`
	RTTMs     int    `json:"rttMs"`
	HTTPCode  int    `json:"httpCode,omitempty"`
	Message   string `json:"message"`
	Error     string `json:"error,omitempty"`
	TestedAt  string `json:"testedAt"`
}

// VPNStatusUpdate is pushed over the "vpn:status" event whenever a VPN profile's runtime status changes.
type VPNStatusUpdate struct {
	ProfileID string         `json:"profileId"`
	Runtime   VPNRuntimeInfo `json:"runtime"`
	Timestamp string         `json:"timestamp"`
}
