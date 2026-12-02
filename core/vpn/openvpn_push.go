package vpn

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"regexp"
	"strings"
	"time"

	"github.com/metacubex/mihomo/component/dialer"
	"github.com/metacubex/mihomo/component/proxydialer"
	ovpn "github.com/metacubex/mihomo/transport/openvpn"
	"github.com/metacubex/mihomo/tunnel"

	"mihomoturbo-phone/core/model"
)

const (
	defaultOpenVPNPushTimeout = 15 * time.Second
	minOpenVPNPushTimeout     = 3 * time.Second
	maxOpenVPNPushTimeout     = 30 * time.Second
)

var (
	reOVPNLogPrefixes = regexp.MustCompile(`prefixes=\[([^\]]*)\]`)
	reOVPNLogRoutes   = regexp.MustCompile(`routes=\[([^\]]*)\]`)
	reOVPNLogDNS      = regexp.MustCompile(`dns=\[([^\]]*)\]`)
	reOVPNLogRedirect = regexp.MustCompile(`redirect=(true|false)`)
)

// FetchOpenVPNPush connects to an OpenVPN server using Mihomo's embedded transport/openvpn client,
// executes a single lightweight Handshake to retrieve PUSH_REPLY (assigned IPs, routes, DNS, redirect),
// immediately closes the connection, and returns the normalized VPNPushedState.
//
// When dialFn is nil, Mihomo's dialer (honoring dialer.DefaultSocketHook for Android VpnService.protect
// and profile.Routing.IPVersion / profile.Routing.DialerProxy) is used automatically.
func FetchOpenVPNPush(
	ctx context.Context,
	profile model.VPNProfileRecord,
	secrets VPNSecretBundle,
	dialFn func(ctx context.Context, network, addr string) (net.Conn, error),
) (model.VPNPushedState, error) {
	rec := cloneProfileRecord(profile)
	if err := NormalizeProfileRecord(&rec); err != nil {
		return model.VPNPushedState{}, err
	}
	if rec.Protocol != model.VPNProtocolOpenVPN || rec.OpenVPN == nil {
		return model.VPNPushedState{}, errors.New("仅 OpenVPN 协议支持拉取服务端推送路由")
	}

	secrets = normalizeSecretBundle(secrets)
	cfg := rec.OpenVPN
	if cfg.Server == "" {
		return model.VPNPushedState{}, errors.New("OpenVPN 缺少服务器地址 (server)")
	}
	if cfg.Port <= 0 || cfg.Port > 65535 {
		return model.VPNPushedState{}, errors.New("OpenVPN 端口必须在 1 到 65535 之间")
	}
	if strings.TrimSpace(cfg.CA) == "" {
		return model.VPNPushedState{}, errors.New("OpenVPN 缺少 CA 证书内容 (ca)")
	}

	var transitionWindow time.Duration
	var transitionWindowSet bool
	if cfg.TranWindow != nil {
		if *cfg.TranWindow < 0 {
			return model.VPNPushedState{}, errors.New("OpenVPN tran-window 不能为负数")
		}
		transitionWindow = time.Duration(*cfg.TranWindow) * time.Second
		transitionWindowSet = true
	}

	clientCfg := &ovpn.ClientConfig{
		RemoteHost:          cfg.Server,
		RemotePort:          uint16(cfg.Port),
		Proto:               cfg.Proto,
		Dev:                 cfg.Dev,
		Cipher:              cfg.Cipher,
		DataCiphers:         append([]string(nil), cfg.DataCiphers...),
		FallbackCipher:      cfg.DataCipherFallback,
		Auth:                cfg.Auth,
		CompLZO:             cfg.CompLZO,
		CA:                  []byte(cfg.CA),
		Cert:                []byte(cfg.Cert),
		Key:                 []byte(secrets.OpenVPNKey),
		TLSAuth:             []byte(secrets.OpenVPNTLSAuth),
		KeyDirection:        cfg.KeyDirection,
		TLSCrypt:            []byte(secrets.OpenVPNTLSCrypt),
		TLSCryptV2:          []byte(secrets.OpenVPNTLSCryptV2),
		Username:            cfg.Username,
		Password:            secrets.OpenVPNPassword,
		PeerInfo:            cfg.PeerInfo,
		PingInterval:        time.Duration(cfg.Ping) * time.Second,
		PingRestart:         time.Duration(cfg.PingRestart) * time.Second,
		TransitionWindow:    transitionWindow,
		TransitionWindowSet: transitionWindowSet,
	}
	if err := clientCfg.Prepare(); err != nil {
		return model.VPNPushedState{}, translateMihomoError(model.VPNProtocolOpenVPN, err)
	}

	if ctx == nil {
		ctx = context.Background()
	}
	timeout := defaultOpenVPNPushTimeout
	if cfg.HandshakeTimeout > 0 {
		timeout = time.Duration(cfg.HandshakeTimeout) * time.Second
		if timeout < minOpenVPNPushTimeout {
			timeout = minOpenVPNPushTimeout
		} else if timeout > maxOpenVPNPushTimeout {
			timeout = maxOpenVPNPushTimeout
		}
	}
	handshakeCtx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()

	activeDial := dialFn
	if activeDial == nil {
		d, err := buildOpenVPNPushDialer(rec.Routing)
		if err != nil {
			return model.VPNPushedState{}, err
		}
		activeDial = d
	}

	network := clientCfg.Proto
	if network != ovpn.ProtoUDP && network != ovpn.ProtoTCP {
		return model.VPNPushedState{}, fmt.Errorf("不支持的 OpenVPN 传输协议: %q", clientCfg.Proto)
	}

	conn, err := activeDial(handshakeCtx, network, clientCfg.RemoteAddress())
	if err != nil {
		return model.VPNPushedState{}, fmt.Errorf("连接 OpenVPN 服务端 (%s) 失败: %w", clientCfg.RemoteAddress(), err)
	}

	var packetIO ovpn.PacketIO
	if network == ovpn.ProtoUDP {
		packetIO = ovpn.NewDatagramPacketIO(conn)
	} else {
		packetIO = ovpn.NewTCPPacketIO(conn)
	}

	client, err := ovpn.NewClient(clientCfg, packetIO)
	if err != nil {
		_ = packetIO.Close()
		return model.VPNPushedState{}, fmt.Errorf("初始化 OpenVPN 客户端失败: %w", err)
	}
	defer func() {
		_ = client.Close()
	}()

	push, err := client.Handshake(handshakeCtx)
	if err != nil {
		return model.VPNPushedState{}, fmt.Errorf("OpenVPN 握手拉取推送路由失败: %w", err)
	}

	return PushReplyToState(push), nil
}

func buildOpenVPNPushDialer(routing model.VPNRoutingConfig) (func(ctx context.Context, network, addr string) (net.Conn, error), error) {
	dp := strings.TrimSpace(routing.DialerProxy)
	if dp != "" && !strings.EqualFold(dp, "DIRECT") {
		proxies := tunnel.Proxies()
		if p, ok := proxies[dp]; ok && p != nil {
			return proxydialer.New(p, true).DialContext, nil
		}
		return nil, fmt.Errorf("前置拨号代理 %q 当前不可用，请先启动代理核心并确认代理名称有效", dp)
	}

	var opts []dialer.Option
	switch strings.ToLower(strings.TrimSpace(routing.IPVersion)) {
	case "ipv4":
		opts = append(opts, dialer.WithOnlySingleStack(true))
	case "ipv6":
		opts = append(opts, dialer.WithOnlySingleStack(false))
	case "ipv4-prefer":
		opts = append(opts, dialer.WithPreferIPv4())
	case "ipv6-prefer":
		opts = append(opts, dialer.WithPreferIPv6())
	}
	return dialer.NewDialer(opts...).DialContext, nil
}

// PushReplyToState converts Mihomo's transport/openvpn PushReply into a normalized VPNPushedState.
// Default routes (0.0.0.0/0, ::/0) are excluded from Routes and reflected via RedirectGateway=true.
func PushReplyToState(push *ovpn.PushReply) model.VPNPushedState {
	if push == nil {
		return model.VPNPushedState{}
	}
	raw := model.VPNPushedState{
		RedirectGateway: push.Redirect,
		UpdatedAt:       time.Now().Format(time.RFC3339),
	}
	for _, p := range push.Prefixes {
		if p.IsValid() {
			raw.AssignedIPs = append(raw.AssignedIPs, p.String())
		}
	}
	for _, r := range push.Routes {
		if !r.IsValid() {
			continue
		}
		if r.Bits() == 0 {
			raw.RedirectGateway = true
			continue
		}
		raw.Routes = append(raw.Routes, r.Masked().String())
	}
	for _, d := range push.DNS {
		if d.IsValid() {
			raw.DNS = append(raw.DNS, d.Unmap().String())
		}
	}
	return NormalizePushedState(raw)
}

// ParseOpenVPNHandshakeLog parses Mihomo's OpenVPN debug handshake line:
//
//	handshake complete: prefixes=[10.8.0.2/24] routes=[172.20.0.0/16 192.168.50.0/24] peer-id=0 dns=[10.8.0.1] redirect=false block-ipv6=false
//
// Returns the normalized VPNPushedState and true if the log line matched.
func ParseOpenVPNHandshakeLog(body string) (model.VPNPushedState, bool) {
	trimmed := strings.TrimSpace(body)
	if trimmed == "" {
		return model.VPNPushedState{}, false
	}
	lower := strings.ToLower(trimmed)
	idx := strings.Index(lower, "handshake complete:")
	if idx < 0 {
		return model.VPNPushedState{}, false
	}
	segment := trimmed[idx:]

	hasField := false
	raw := model.VPNPushedState{
		UpdatedAt: time.Now().Format(time.RFC3339),
	}

	if m := reOVPNLogPrefixes.FindStringSubmatch(segment); len(m) == 2 {
		hasField = true
		for _, tok := range strings.Fields(m[1]) {
			if pfx, err := netip.ParsePrefix(tok); err == nil {
				raw.AssignedIPs = append(raw.AssignedIPs, pfx.String())
			} else if addr, aErr := netip.ParseAddr(tok); aErr == nil {
				raw.AssignedIPs = append(raw.AssignedIPs, addr.Unmap().String())
			}
		}
	}

	if m := reOVPNLogRoutes.FindStringSubmatch(segment); len(m) == 2 {
		hasField = true
		for _, tok := range strings.Fields(m[1]) {
			if pfx, err := netip.ParsePrefix(tok); err == nil {
				if pfx.Bits() == 0 {
					raw.RedirectGateway = true
					continue
				}
				raw.Routes = append(raw.Routes, pfx.Masked().String())
			} else if addr, aErr := netip.ParseAddr(tok); aErr == nil {
				addr = addr.Unmap()
				raw.Routes = append(raw.Routes, netip.PrefixFrom(addr, addr.BitLen()).String())
			}
		}
	}

	if m := reOVPNLogDNS.FindStringSubmatch(segment); len(m) == 2 {
		hasField = true
		for _, tok := range strings.Fields(m[1]) {
			if addr, err := netip.ParseAddr(tok); err == nil {
				raw.DNS = append(raw.DNS, addr.Unmap().String())
			}
		}
	}

	if m := reOVPNLogRedirect.FindStringSubmatch(segment); len(m) == 2 {
		hasField = true
		if m[1] == "true" {
			raw.RedirectGateway = true
		}
	}

	if !hasField {
		return model.VPNPushedState{}, false
	}
	return NormalizePushedState(raw), true
}
