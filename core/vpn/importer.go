package vpn

import (
	"errors"
	"fmt"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"strconv"
	"strings"

	"gopkg.in/yaml.v3"

	"mihomoturbo-phone/core/model"
)

const maxImportedCertBytes = 512 * 1024

// ImportWireGuardConf parses a standard WireGuard or AmneziaWG .conf file into a pre-filled VPNProfileInput.
func ImportWireGuardConf(rawText string, fileName string) (model.VPNImportResult, error) {
	res := model.VPNImportResult{
		Source:   "wireguard_conf",
		Notes:    []string{},
		Warnings: []string{},
	}

	cleaned := stripUTF8BOM(normalizeLF(rawText))
	if strings.TrimSpace(cleaned) == "" {
		return res, errors.New("WireGuard 配置内容为空")
	}

	type rawPeer struct {
		publicKey           string
		presharedKey        string
		endpoint            string
		allowedIPs          []string
		persistentKeepalive int
	}

	var (
		section      string
		privateKey   string
		addresses    []string
		dnsList      []string
		mtu          int
		awg          model.AmneziaWGConfig
		hasAWG       bool
		hasAWGV3Only bool
		peers        []rawPeer
		curPeer      *rawPeer
	)

	lines := strings.Split(cleaned, "\n")
	for _, rawLine := range lines {
		line := stripINIComment(rawLine)
		if line == "" {
			continue
		}
		if strings.HasPrefix(line, "[") && strings.HasSuffix(line, "]") {
			sec := strings.ToLower(strings.TrimSpace(line[1 : len(line)-1]))
			switch sec {
			case "interface":
				section = "interface"
				curPeer = nil
			case "peer":
				section = "peer"
				peers = append(peers, rawPeer{})
				curPeer = &peers[len(peers)-1]
			default:
				section = sec
				curPeer = nil
			}
			continue
		}

		eq := strings.IndexByte(line, '=')
		if eq <= 0 {
			continue
		}
		key := strings.ToLower(strings.TrimSpace(line[:eq]))
		val := strings.TrimSpace(line[eq+1:])
		if val == "" {
			continue
		}

		switch section {
		case "interface":
			switch key {
			case "privatekey":
				privateKey = val
			case "address":
				addresses = append(addresses, splitCommaOrSpace(val)...)
			case "dns":
				dnsList = append(dnsList, splitCommaOrSpace(val)...)
			case "mtu":
				if n, err := strconv.Atoi(val); err == nil && n > 0 {
					mtu = n
				}
			case "jc":
				if n, err := strconv.Atoi(val); err == nil {
					awg.JC = n
					hasAWG = true
				}
			case "jmin":
				if n, err := strconv.Atoi(val); err == nil {
					awg.JMin = n
					hasAWG = true
				}
			case "jmax":
				if n, err := strconv.Atoi(val); err == nil {
					awg.JMax = n
					hasAWG = true
				}
			case "s1":
				if n, err := strconv.Atoi(val); err == nil {
					awg.S1 = n
					hasAWG = true
				}
			case "s2":
				if n, err := strconv.Atoi(val); err == nil {
					awg.S2 = n
					hasAWG = true
				}
			case "s3":
				if n, err := strconv.Atoi(val); err == nil {
					awg.S3 = n
					hasAWG = true
				}
			case "s4":
				if n, err := strconv.Atoi(val); err == nil {
					awg.S4 = n
					hasAWG = true
				}
			case "h1":
				awg.H1 = val
				hasAWG = true
			case "h2":
				awg.H2 = val
				hasAWG = true
			case "h3":
				awg.H3 = val
				hasAWG = true
			case "h4":
				awg.H4 = val
				hasAWG = true
			case "i1":
				awg.I1 = val
				hasAWG = true
			case "i2":
				awg.I2 = val
				hasAWG = true
			case "i3":
				awg.I3 = val
				hasAWG = true
			case "i4":
				awg.I4 = val
				hasAWG = true
			case "i5":
				awg.I5 = val
				hasAWG = true
			case "j1":
				awg.J1 = val
				hasAWG = true
			case "j2":
				awg.J2 = val
				hasAWG = true
			case "j3":
				awg.J3 = val
				hasAWG = true
			case "itime":
				if n, err := strconv.ParseInt(val, 10, 64); err == nil {
					awg.Itime = n
					hasAWG = true
				}
			case "headerprotectionkey", "header_protection_key":
				awg.HeaderProtectionKey = val
				hasAWG = true
				hasAWGV3Only = true
			case "contentpaddingaddition", "content_padding_addition":
				awg.ContentPaddingAddition = val
				hasAWG = true
				hasAWGV3Only = true
			case "rekeyaftertime", "rekey_after_time":
				awg.RekeyAfterTime = val
				hasAWG = true
				hasAWGV3Only = true
			case "rekeytimeout", "rekey_timeout":
				awg.RekeyTimeout = val
				hasAWG = true
				hasAWGV3Only = true
			case "rejectaftertime", "reject_after_time":
				awg.RejectAfterTime = val
				hasAWG = true
				hasAWGV3Only = true
			case "keepalivetimeout", "keepalive_timeout":
				awg.KeepaliveTimeout = val
				hasAWG = true
				hasAWGV3Only = true
			case "maxhandshakeattempts", "max_handshake_attempts":
				awg.MaxHandshakeAttempts = val
				hasAWG = true
				hasAWGV3Only = true
			case "randomtrailers", "random_trailers":
				if b, ok := parseLooseBool(val); ok {
					awg.RandomTrailers = b
					hasAWG = true
					hasAWGV3Only = true
				}
			case "disablecookies", "disable_cookies":
				if b, ok := parseLooseBool(val); ok {
					awg.DisableCookies = b
					hasAWG = true
					hasAWGV3Only = true
				}
			}

		case "peer":
			if curPeer == nil {
				continue
			}
			switch key {
			case "publickey":
				curPeer.publicKey = val
			case "presharedkey":
				curPeer.presharedKey = val
			case "endpoint":
				curPeer.endpoint = val
			case "allowedips":
				curPeer.allowedIPs = append(curPeer.allowedIPs, splitCommaOrSpace(val)...)
			case "persistentkeepalive":
				if n, err := strconv.Atoi(val); err == nil && n > 0 {
					curPeer.persistentKeepalive = n
				}
			}
		}
	}

	if privateKey == "" && len(peers) == 0 {
		return res, errors.New("未检测到有效的 WireGuard [Interface] 或 [Peer] 配置块")
	}

	wgCfg := &model.WireGuardVPNConfig{
		MTU: mtu,
		UDP: true,
	}

	var extraAddrCount int
	for _, rawAddr := range addresses {
		ipAddr, isV6, ok := parseAddressFamily(rawAddr)
		if !ok {
			res.Warnings = append(res.Warnings, fmt.Sprintf("跳过无法解析的本机 Address: %s", rawAddr))
			continue
		}
		if !isV6 {
			if wgCfg.IP == "" {
				wgCfg.IP = ipAddr
			} else {
				extraAddrCount++
			}
		} else {
			if wgCfg.IPv6 == "" {
				wgCfg.IPv6 = ipAddr
			} else {
				extraAddrCount++
			}
		}
	}
	if extraAddrCount > 0 {
		res.Warnings = append(res.Warnings, fmt.Sprintf("检测到 %d 个额外本机地址，已保留首个 IPv4 与 IPv6 地址", extraAddrCount))
	}

	if hasAWG {
		if hasAWGV3Only && awg.Version == 0 {
			awg.Version = 3
		}
		awgCopy := awg
		wgCfg.AmneziaWG = &awgCopy
		res.Notes = append(res.Notes, "已自动识别并导入 AmneziaWG 混淆参数")
	}

	routing := model.DefaultVPNRoutingConfig(model.VPNProtocolWireGuard)
	secrets := model.VPNSecretsInput{
		WireGuardPrivateKey: privateKey,
	}

	for _, rawDNS := range dnsList {
		if _, err := netip.ParseAddr(rawDNS); err == nil {
			routing.IntranetDNS = append(routing.IntranetDNS, rawDNS)
		} else if strings.Contains(rawDNS, ".") {
			routing.IntranetDomains = append(routing.IntranetDomains, rawDNS)
		}
	}
	routing.IntranetDNS = normalizeTrimmedUnique(routing.IntranetDNS)
	routing.IntranetDomains = normalizeDomainList(routing.IntranetDomains)
	if len(routing.IntranetDNS) > 0 {
		wgCfg.RemoteDNSResolve = true
		wgCfg.DNS = append([]string(nil), routing.IntranetDNS...)
		res.Notes = append(res.Notes, fmt.Sprintf("已自动提取 %d 个内网 DNS 服务器", len(routing.IntranetDNS)))
	}

	var intranetCIDRs []string
	var firstHost string
	var sawDefaultRoute bool

	collectAllowed := func(rawList []string) []string {
		cleaned := make([]string, 0, len(rawList))
		for _, item := range rawList {
			pfx, err := parseCIDROrIP(item)
			if err != nil {
				res.Warnings = append(res.Warnings, fmt.Sprintf("跳过无效 AllowedIPs 项: %s", item))
				continue
			}
			norm := pfx.Masked().String()
			cleaned = append(cleaned, norm)
			if norm == "0.0.0.0/0" || norm == "::/0" {
				sawDefaultRoute = true
			} else {
				intranetCIDRs = append(intranetCIDRs, norm)
			}
		}
		return normalizeTrimmedUnique(cleaned)
	}

	if len(peers) == 1 {
		p := peers[0]
		host, port, err := splitHostPortDefault(p.endpoint, 51820)
		if err != nil && p.endpoint != "" {
			res.Warnings = append(res.Warnings, fmt.Sprintf("对端 Endpoint 格式异常 (%s)，请手动核对", p.endpoint))
		}
		wgCfg.Server = host
		wgCfg.Port = port
		wgCfg.PublicKey = p.publicKey
		wgCfg.AllowedIPs = collectAllowed(p.allowedIPs)
		wgCfg.PersistentKeepalive = p.persistentKeepalive
		secrets.WireGuardPreSharedKey = p.presharedKey
		firstHost = host
	} else if len(peers) > 1 {
		peerPSKs := map[string]string{}
		for idx, p := range peers {
			host, port, err := splitHostPortDefault(p.endpoint, 51820)
			if err != nil && p.endpoint != "" {
				res.Warnings = append(res.Warnings, fmt.Sprintf("第 %d 个 Peer Endpoint 格式异常 (%s)", idx+1, p.endpoint))
			}
			if firstHost == "" && host != "" {
				firstHost = host
			}
			allowed := collectAllowed(p.allowedIPs)
			if len(allowed) == 0 {
				allowed = defaultWireGuardAllowedIPs(wgCfg.IP, wgCfg.IPv6)
			}
			wgCfg.Peers = append(wgCfg.Peers, model.WireGuardPeerConfig{
				Server:     host,
				Port:       port,
				PublicKey:  p.publicKey,
				AllowedIPs: allowed,
			})
			if p.presharedKey != "" && p.publicKey != "" {
				peerPSKs[p.publicKey] = p.presharedKey
			}
			if wgCfg.PersistentKeepalive == 0 && p.persistentKeepalive > 0 {
				wgCfg.PersistentKeepalive = p.persistentKeepalive
			}
		}
		if len(wgCfg.Peers) > 0 {
			wgCfg.Server = wgCfg.Peers[0].Server
			wgCfg.Port = wgCfg.Peers[0].Port
		}
		if len(peerPSKs) > 0 {
			secrets.WireGuardPeerPreSharedKeys = peerPSKs
		}
		res.Notes = append(res.Notes, fmt.Sprintf("已导入 %d 个 WireGuard 多对端 Peer 配置", len(peers)))
	}

	if normCIDRs, err := normalizeCIDRList(intranetCIDRs); err == nil && len(normCIDRs) > 0 {
		routing.IntranetCIDRs = normCIDRs
		routing.StaticRoutes = make([]model.VPNStaticRoute, 0, len(normCIDRs))
		for _, cidr := range normCIDRs {
			routing.StaticRoutes = append(routing.StaticRoutes, model.VPNStaticRoute{
				CIDR:    cidr,
				Action:  model.VPNRouteActionVPN,
				Enabled: true,
				Note:    "来自 .conf AllowedIPs",
			})
		}
		res.Notes = append(res.Notes, fmt.Sprintf("已从 AllowedIPs 自动提取 %d 条内网分流网段", len(normCIDRs)))
	} else if sawDefaultRoute {
		res.Warnings = append(res.Warnings, "原配置 AllowedIPs 为全局路由 (0.0.0.0/0)，未自动添加内网网段；如仅用于访问内网，请手动添加网段，或通过「VPN 出口」策略组使用")
	}

	if privateKey == "" {
		res.Warnings = append(res.Warnings, "原配置中未包含 PrivateKey，请在保存前补填本机私钥")
	}

	name := deriveNameFromFile(fileName)
	if name == "" {
		if firstHost != "" {
			name = "WireGuard - " + firstHost
		} else {
			name = "WireGuard VPN"
		}
	}

	res.Input = model.VPNProfileInput{
		Name:      name,
		Protocol:  model.VPNProtocolWireGuard,
		Enabled:   true,
		Routing:   routing,
		Probe:     model.DefaultVPNProbeConfig(),
		WireGuard: wgCfg,
		Secrets:   secrets,
	}
	if len(res.Notes) == 0 {
		res.Notes = append(res.Notes, "已成功解析 WireGuard 配置文件")
	}
	return res, nil
}

// ImportOpenVPNConf parses an OpenVPN .ovpn file (inline blocks and optional sibling cert/key files when filePath is set).
func ImportOpenVPNConf(rawText string, filePath string) (model.VPNImportResult, error) {
	res := model.VPNImportResult{
		Source:   "openvpn_ovpn",
		Notes:    []string{},
		Warnings: []string{},
	}

	cleaned := stripUTF8BOM(normalizeLF(rawText))
	if strings.TrimSpace(cleaned) == "" {
		return res, errors.New("OpenVPN 配置内容为空")
	}

	cfg := &model.OpenVPNConfig{
		Port:  1194,
		Proto: "udp",
		Dev:   "tun",
		UDP:   true,
	}
	routing := model.DefaultVPNRoutingConfig(model.VPNProtocolOpenVPN)
	secrets := model.VPNSecretsInput{}

	inlineBlocks := map[string]string{}
	var activeTag string
	var blockBuf []string

	var (
		remoteCount        int
		hasPortDir         bool
		dirPort            int
		needUserPass       bool
		userPassFile       string
		extRefs            = map[string]string{}
		ovpnRoutes         []model.VPNStaticRoute
		ovpnRouteSeen      = map[string]int{}
		dhcpDNS            []string
		dhcpDomains        []string
		sawRouteNoPull     bool
		sawPullFilterRoute bool
		sawPullFilterDNS   bool
		sawRedirectGateway bool
		sawPushPeerInfo    bool
		linkMTUVal         int
		mssFixVal          int
		sawMssFix          bool
	)

	addOVPNRoute := func(cidr string, action string, note string) {
		if cidr == "" {
			return
		}
		entry := model.VPNStaticRoute{
			CIDR:    cidr,
			Action:  action,
			Enabled: true,
			Note:    note,
		}
		if idx, dup := ovpnRouteSeen[cidr]; dup {
			ovpnRoutes[idx] = entry
			return
		}
		ovpnRouteSeen[cidr] = len(ovpnRoutes)
		ovpnRoutes = append(ovpnRoutes, entry)
	}

	lines := strings.Split(cleaned, "\n")
	for _, rawLine := range lines {
		trimmed := strings.TrimSpace(rawLine)
		if activeTag != "" {
			closeTag := "</" + activeTag + ">"
			if strings.EqualFold(trimmed, closeTag) {
				inlineBlocks[activeTag] = strings.TrimSpace(strings.Join(blockBuf, "\n"))
				activeTag = ""
				blockBuf = nil
				continue
			}
			blockBuf = append(blockBuf, rawLine)
			continue
		}

		if trimmed == "" || strings.HasPrefix(trimmed, "#") || strings.HasPrefix(trimmed, ";") {
			continue
		}

		if strings.HasPrefix(trimmed, "<") && strings.HasSuffix(trimmed, ">") && !strings.HasPrefix(trimmed, "</") {
			tag := strings.ToLower(strings.TrimSpace(trimmed[1 : len(trimmed)-1]))
			switch tag {
			case "ca", "cert", "key", "tls-auth", "tls-crypt", "tls-crypt-v2":
				activeTag = tag
				blockBuf = nil
				continue
			}
		}

		args := splitOpenVPNArgs(trimmed)
		if len(args) == 0 {
			continue
		}
		dir := strings.ToLower(args[0])
		switch dir {
		case "remote":
			if len(args) >= 2 {
				remoteCount++
				if remoteCount == 1 {
					cfg.Server = args[1]
					if len(args) >= 3 {
						if p, err := strconv.Atoi(args[2]); err == nil && p > 0 && p <= 65535 {
							cfg.Port = p
						}
					}
					if len(args) >= 4 {
						cfg.Proto = normalizeOVPNProto(args[3])
					}
				}
			}
		case "port":
			if len(args) >= 2 {
				if p, err := strconv.Atoi(args[1]); err == nil && p > 0 && p <= 65535 {
					hasPortDir = true
					dirPort = p
				}
			}
		case "proto":
			if len(args) >= 2 {
				cfg.Proto = normalizeOVPNProto(args[1])
			}
		case "dev":
			if len(args) >= 2 {
				dev := strings.ToLower(strings.TrimSpace(args[1]))
				if strings.HasPrefix(dev, "tap") {
					res.Warnings = append(res.Warnings, "原配置使用 dev tap，但内嵌 Mihomo OpenVPN 仅支持 dev tun，已自动调整为 tun")
				}
				cfg.Dev = "tun"
			}
		case "cipher":
			if len(args) >= 2 {
				cfg.Cipher = strings.ToUpper(strings.TrimSpace(args[1]))
			}
		case "data-ciphers", "ncp-ciphers":
			if len(args) >= 2 {
				for _, p := range strings.Split(args[1], ":") {
					p = strings.ToUpper(strings.TrimSpace(p))
					if p != "" {
						cfg.DataCiphers = append(cfg.DataCiphers, p)
					}
				}
			}
		case "data-ciphers-fallback":
			if len(args) >= 2 {
				cfg.DataCipherFallback = strings.ToUpper(strings.TrimSpace(args[1]))
			}
		case "auth":
			if len(args) >= 2 {
				cfg.Auth = strings.ToUpper(strings.TrimSpace(args[1]))
			}
		case "comp-lzo":
			if len(args) >= 2 {
				cfg.CompLZO = strings.ToLower(strings.TrimSpace(args[1]))
			} else {
				cfg.CompLZO = "yes"
			}
		case "compress":
			if len(args) >= 2 {
				c := strings.ToLower(strings.TrimSpace(args[1]))
				if c == "lzo" {
					cfg.CompLZO = "yes"
				} else if c != "" && c != "stub-v2" {
					res.Warnings = append(res.Warnings, fmt.Sprintf("检测到 compress %s，若服务端强制非 LZO 压缩可能影响兼容性", c))
				}
			}
		case "key-direction":
			if len(args) >= 2 {
				cfg.KeyDirection = strings.TrimSpace(args[1])
			}
		case "ping":
			if len(args) >= 2 {
				if n, err := strconv.Atoi(args[1]); err == nil && n > 0 {
					cfg.Ping = n
				}
			}
		case "ping-restart":
			if len(args) >= 2 {
				if n, err := strconv.Atoi(args[1]); err == nil && n > 0 {
					cfg.PingRestart = n
				}
			}
		case "keepalive":
			if len(args) >= 3 {
				if p, err := strconv.Atoi(args[1]); err == nil && p > 0 {
					cfg.Ping = p
				}
				if r, err := strconv.Atoi(args[2]); err == nil && r > 0 {
					cfg.PingRestart = r
				}
			}
		case "tun-mtu":
			if len(args) >= 2 {
				if n, err := strconv.Atoi(args[1]); err == nil && n > 0 {
					cfg.MTU = n
				}
			}
		case "link-mtu":
			if len(args) >= 2 {
				if n, err := strconv.Atoi(args[1]); err == nil && n > 0 {
					linkMTUVal = n
				}
			}
		case "mssfix":
			sawMssFix = true
			if len(args) >= 2 {
				if n, err := strconv.Atoi(args[1]); err == nil && n > 0 {
					mssFixVal = n
				}
			}
		case "handshake-timeout", "hand-window":
			if len(args) >= 2 {
				if n, err := strconv.Atoi(args[1]); err == nil && n > 0 {
					cfg.HandshakeTimeout = n
				}
			}
		case "tran-window":
			if len(args) >= 2 {
				if n, err := strconv.Atoi(args[1]); err == nil && n >= 0 {
					v := n
					cfg.TranWindow = &v
				}
			}
		case "push-peer-info":
			sawPushPeerInfo = true
		case "setenv":
			if len(args) >= 3 && strings.HasPrefix(args[1], "UV_") {
				if cfg.PeerInfo == nil {
					cfg.PeerInfo = map[string]string{}
				}
				cfg.PeerInfo[args[1]] = args[2]
			}
		case "route-nopull":
			sawRouteNoPull = true
			routing.AcceptPushedRoutes = model.BoolPtr(false)
		case "pull-filter":
			if len(args) >= 3 && strings.EqualFold(args[1], "ignore") {
				pat := strings.ToLower(strings.TrimSpace(args[2]))
				if pat == "route" || strings.HasPrefix(pat, "route ") || pat == "route-ipv6" || strings.HasPrefix(pat, "route-ipv6 ") {
					sawPullFilterRoute = true
					routing.AcceptPushedRoutes = model.BoolPtr(false)
				} else if pat == "dhcp-option" || strings.HasPrefix(pat, "dhcp-option dns") {
					sawPullFilterDNS = true
					routing.AcceptPushedDNS = model.BoolPtr(false)
				}
			}
		case "redirect-gateway":
			sawRedirectGateway = true
		case "auth-user-pass":
			needUserPass = true
			if len(args) >= 2 {
				userPassFile = args[1]
			}
		case "route":
			if len(args) >= 2 {
				if cidr, isDefault, isNetGateway, ok := parseOpenVPNRouteDirective(args[1:]); ok {
					if isDefault {
						sawRedirectGateway = true
					} else if isNetGateway {
						addOVPNRoute(cidr, model.VPNRouteActionDirect, "来自 .ovpn (net_gateway)")
					} else {
						addOVPNRoute(cidr, model.VPNRouteActionVPN, "来自 .ovpn")
					}
				}
			}
		case "route-ipv6":
			if len(args) >= 2 {
				if cidr, isDefault, isNetGateway, ok := parseOpenVPNRouteIPv6Directive(args[1:]); ok {
					if isDefault {
						sawRedirectGateway = true
					} else if isNetGateway {
						addOVPNRoute(cidr, model.VPNRouteActionDirect, "来自 .ovpn (net_gateway)")
					} else {
						addOVPNRoute(cidr, model.VPNRouteActionVPN, "来自 .ovpn")
					}
				}
			}
		case "dhcp-option":
			if len(args) >= 3 {
				opt := strings.ToUpper(args[1])
				switch opt {
				case "DNS":
					if _, err := netip.ParseAddr(args[2]); err == nil {
						dhcpDNS = append(dhcpDNS, args[2])
					}
				case "DOMAIN", "DOMAIN-SEARCH":
					dhcpDomains = append(dhcpDomains, args[2])
				}
			}
		case "ca", "cert", "key", "tls-crypt", "tls-crypt-v2":
			if len(args) >= 2 {
				extRefs[dir] = args[1]
			}
		case "tls-auth":
			if len(args) >= 2 {
				extRefs["tls-auth"] = args[1]
				if len(args) >= 3 && cfg.KeyDirection == "" {
					cfg.KeyDirection = strings.TrimSpace(args[2])
				}
			}
		}
	}

	if cfg.Server == "" && len(inlineBlocks) == 0 && len(extRefs) == 0 {
		return res, errors.New("未检测到有效的 OpenVPN remote 地址或证书配置")
	}
	if remoteCount > 1 {
		res.Warnings = append(res.Warnings, fmt.Sprintf("原配置包含 %d 条 remote 地址，已采用首条 %s:%d", remoteCount, cfg.Server, cfg.Port))
	}
	if hasPortDir && cfg.Port == 1194 && dirPort > 0 {
		cfg.Port = dirPort
	}

	baseDir := ""
	if strings.TrimSpace(filePath) != "" {
		baseDir = filepath.Dir(filePath)
	}
	inlinedCount := 0
	for _, tag := range []string{"ca", "cert", "key", "tls-auth", "tls-crypt", "tls-crypt-v2"} {
		if inlineBlocks[tag] != "" {
			continue
		}
		ref := extRefs[tag]
		if ref == "" {
			continue
		}
		if baseDir == "" {
			res.Warnings = append(res.Warnings, fmt.Sprintf("配置引用了外部文件 %s (%s)，请改用内联 .ovpn 或手动粘贴内容", tag, ref))
			continue
		}
		content, err := readSafeSiblingFile(baseDir, ref)
		if err != nil {
			res.Warnings = append(res.Warnings, fmt.Sprintf("未能自动读取外部 %s 文件 (%s): %v", tag, ref, err))
			continue
		}
		inlineBlocks[tag] = content
		inlinedCount++
	}
	if inlinedCount > 0 {
		res.Notes = append(res.Notes, fmt.Sprintf("已自动读取并内联 %d 个同目录证书/密钥文件", inlinedCount))
	}

	cfg.CA = inlineBlocks["ca"]
	cfg.Cert = inlineBlocks["cert"]
	secrets.OpenVPNKey = inlineBlocks["key"]
	secrets.OpenVPNTLSAuth = inlineBlocks["tls-auth"]
	secrets.OpenVPNTLSCrypt = inlineBlocks["tls-crypt"]
	secrets.OpenVPNTLSCryptV2 = inlineBlocks["tls-crypt-v2"]

	if needUserPass {
		if userPassFile != "" && baseDir != "" {
			if content, err := readSafeSiblingFile(baseDir, userPassFile); err == nil {
				credLines := strings.Split(content, "\n")
				if len(credLines) >= 1 && strings.TrimSpace(credLines[0]) != "" {
					cfg.Username = strings.TrimSpace(credLines[0])
				}
				if len(credLines) >= 2 && credLines[1] != "" {
					secrets.OpenVPNPassword = strings.TrimRight(credLines[1], "\r\n")
				}
				if cfg.Username != "" {
					res.Notes = append(res.Notes, "已从同目录 auth-user-pass 文件读取用户名与密码")
				}
			} else {
				res.Warnings = append(res.Warnings, "配置启用了 auth-user-pass，请在表单中填写 OpenVPN 用户名与密码")
			}
		} else {
			res.Warnings = append(res.Warnings, "配置启用了 auth-user-pass，请在保存前填写 OpenVPN 用户名与密码")
		}
	}

	if len(ovpnRoutes) > 0 {
		routing.StaticRoutes = ovpnRoutes
		mirrored := make([]string, 0, len(ovpnRoutes))
		excludeCount := 0
		for _, r := range ovpnRoutes {
			if r.Enabled && r.Action == model.VPNRouteActionVPN {
				mirrored = append(mirrored, r.CIDR)
			} else if r.Enabled && r.Action == model.VPNRouteActionDirect {
				excludeCount++
			}
		}
		routing.IntranetCIDRs = mirrored
		if excludeCount > 0 {
			res.Notes = append(res.Notes, fmt.Sprintf("已从 route 指令提取 %d 条静态路由（含 %d 条直连排除）", len(ovpnRoutes), excludeCount))
		} else {
			res.Notes = append(res.Notes, fmt.Sprintf("已从 route 指令提取 %d 条静态路由", len(ovpnRoutes)))
		}
	}
	if sawRouteNoPull {
		res.Notes = append(res.Notes, "检测到 route-nopull，已自动关闭「自动生效服务端推送路由」")
	} else if sawPullFilterRoute {
		res.Notes = append(res.Notes, "检测到 pull-filter ignore route，已自动关闭「自动生效服务端推送路由」")
	}
	if sawPullFilterDNS {
		res.Notes = append(res.Notes, "检测到 pull-filter ignore dhcp-option DNS，已自动关闭「自动生效服务端推送 DNS」")
	}
	if sawRedirectGateway {
		res.Warnings = append(res.Warnings, "原配置包含 redirect-gateway 全局网关重定向；为避免误接管全部流量，已保持默认「按路由分流」，如需全局走此隧道请在「路由与 DNS」中手动切换为「全局接管」")
	}
	if linkMTUVal > 0 {
		res.Warnings = append(res.Warnings, fmt.Sprintf("原配置指定了 link-mtu %d；内嵌 Mihomo 使用隧道内部 MTU（tun-mtu），如需调优请在高级参数中手动调整 MTU", linkMTUVal))
	}
	if sawMssFix {
		if mssFixVal > 0 {
			res.Warnings = append(res.Warnings, fmt.Sprintf("原配置指定了 mssfix %d；用户态协议栈暂不单独设置 mssfix，如遇大包异常可适当调小 MTU", mssFixVal))
		} else {
			res.Warnings = append(res.Warnings, "原配置启用了 mssfix；用户态协议栈暂不单独设置 mssfix，如遇大包异常可适当调小 MTU")
		}
	}
	if sawPushPeerInfo {
		res.Notes = append(res.Notes, "检测到 push-peer-info，如需向服务端上报自定义 PeerInfo 键值对请在高级参数中补充")
	}
	if len(dhcpDNS) > 0 {
		routing.IntranetDNS = normalizeTrimmedUnique(dhcpDNS)
		cfg.RemoteDNSResolve = true
		cfg.DNS = append([]string(nil), routing.IntranetDNS...)
		res.Notes = append(res.Notes, fmt.Sprintf("已提取 %d 个内网 DNS 服务器", len(routing.IntranetDNS)))
	}
	if len(dhcpDomains) > 0 {
		routing.IntranetDomains = normalizeDomainList(dhcpDomains)
	}

	if cfg.CA == "" {
		res.Warnings = append(res.Warnings, "未找到 CA 证书内容，请在保存前粘贴 PEM 格式的 CA 证书")
	}

	name := deriveNameFromFile(filePath)
	if name == "" {
		if cfg.Server != "" {
			name = "OpenVPN - " + cfg.Server
		} else {
			name = "OpenVPN"
		}
	}

	res.Input = model.VPNProfileInput{
		Name:     name,
		Protocol: model.VPNProtocolOpenVPN,
		Enabled:  true,
		Routing:  routing,
		Probe:    model.DefaultVPNProbeConfig(),
		OpenVPN:  cfg,
		Secrets:  secrets,
	}
	if len(res.Notes) == 0 {
		res.Notes = append(res.Notes, "已成功解析 OpenVPN 配置文件")
	}
	return res, nil
}

// ImportMihomoYAML parses a single Mihomo proxy mapping or a proxies: snippet for any of the 8 VPN protocols.
func ImportMihomoYAML(rawYAML string) (model.VPNImportResult, error) {
	res := model.VPNImportResult{
		Source:   "mihomo_yaml",
		Notes:    []string{},
		Warnings: []string{},
	}

	trimmed := stripUTF8BOM(strings.TrimSpace(rawYAML))
	if trimmed == "" {
		return res, errors.New("YAML 内容为空")
	}

	var rawDoc any
	if err := yaml.Unmarshal([]byte(trimmed), &rawDoc); err != nil {
		return res, fmt.Errorf("YAML 语法解析失败: %w", err)
	}

	proxyMap, extraCount, err := extractFirstProxyMap(rawDoc)
	if err != nil {
		return res, err
	}
	if extraCount > 0 {
		res.Warnings = append(res.Warnings, fmt.Sprintf("YAML 中包含 %d 个节点，已提取首个 VPN 节点配置", extraCount+1))
	}

	rawType := stringField(proxyMap, "type")
	proto := model.NormalizeVPNProtocol(rawType)
	if !model.IsValidVPNProtocol(proto) {
		return res, fmt.Errorf("不支持的 VPN 协议类型 %q（仅支持 tailscale、easytier、zerotier、wireguard、openvpn、ssh、masque、trusttunnel）", rawType)
	}

	name := stringField(proxyMap, "name")
	if name == "" {
		name = model.VPNProtocolDisplayName(proto) + " VPN"
	}

	routing := model.DefaultVPNRoutingConfig(proto)
	if dp := stringField(proxyMap, "dialer-proxy"); dp != "" {
		routing.DialerProxy = dp
	}
	if ipv := strings.ToLower(strings.TrimSpace(stringField(proxyMap, "ip-version"))); ipv != "" {
		switch ipv {
		case "dual", "ipv4", "ipv6", "ipv4-prefer", "ipv6-prefer":
			routing.IPVersion = ipv
		}
	}
	secrets := model.VPNSecretsInput{}

	input := model.VPNProfileInput{
		Name:     name,
		Protocol: proto,
		Enabled:  true,
		Routing:  routing,
		Probe:    model.DefaultVPNProbeConfig(),
	}

	switch proto {
	case model.VPNProtocolWireGuard:
		cfg := &model.WireGuardVPNConfig{
			Server:                  stringField(proxyMap, "server"),
			Port:                    intField(proxyMap, "port"),
			IP:                      stringField(proxyMap, "ip"),
			IPv6:                    stringField(proxyMap, "ipv6"),
			PublicKey:               stringField(proxyMap, "public-key"),
			AllowedIPs:              stringSliceField(proxyMap, "allowed-ips"),
			Reserved:                intSliceField(proxyMap, "reserved"),
			MTU:                     intField(proxyMap, "mtu"),
			Workers:                 intField(proxyMap, "workers"),
			PersistentKeepalive:     intField(proxyMap, "persistent-keepalive"),
			UDP:                     boolFieldDefault(proxyMap, "udp", true),
			RemoteDNSResolve:        boolField(proxyMap, "remote-dns-resolve"),
			DNS:                     stringSliceField(proxyMap, "dns"),
			RefreshServerIPInterval: intField(proxyMap, "refresh-server-ip-interval"),
		}
		cfg.IPStackMode, cfg.CongestionController = parseIPStackFields(proxyMap)
		secrets.WireGuardPrivateKey = stringField(proxyMap, "private-key")
		secrets.WireGuardPreSharedKey = stringField(proxyMap, "pre-shared-key")
		if rawPeers := sliceField(proxyMap, "peers"); len(rawPeers) > 0 {
			peerPSKs := map[string]string{}
			for _, item := range rawPeers {
				pm := asStringMap(item)
				if pm == nil {
					continue
				}
				pub := stringField(pm, "public-key")
				cfg.Peers = append(cfg.Peers, model.WireGuardPeerConfig{
					Server:     stringField(pm, "server"),
					Port:       intField(pm, "port"),
					PublicKey:  pub,
					AllowedIPs: stringSliceField(pm, "allowed-ips"),
					Reserved:   intSliceField(pm, "reserved"),
				})
				if psk := stringField(pm, "pre-shared-key"); psk != "" && pub != "" {
					peerPSKs[pub] = psk
				}
			}
			if len(peerPSKs) > 0 {
				secrets.WireGuardPeerPreSharedKeys = peerPSKs
			}
		}
		if awgMap := asStringMap(proxyMap["amnezia-wg-option"]); len(awgMap) > 0 {
			cfg.AmneziaWG = parseAmneziaWGFromMap(awgMap)
			res.Notes = append(res.Notes, "已识别 AmneziaWG 混淆参数")
		}
		if len(cfg.DNS) > 0 {
			input.Routing.IntranetDNS = append([]string(nil), cfg.DNS...)
		}
		input.WireGuard = cfg

	case model.VPNProtocolEasyTier:
		cfg := &model.EasyTierVPNConfig{
			NetworkName:         stringField(proxyMap, "network-name"),
			Hostname:            stringField(proxyMap, "hostname"),
			IPv4:                stringField(proxyMap, "ipv4"),
			DHCP:                boolField(proxyMap, "dhcp"),
			Peers:               stringSliceField(proxyMap, "peers"),
			Listeners:           stringSliceField(proxyMap, "listeners"),
			NoListener:          boolPtrField(proxyMap, "no-listener"),
			MappedListeners:     stringSliceField(proxyMap, "mapped-listeners"),
			ExitNodes:           stringSliceField(proxyMap, "exit-nodes"),
			ProxyNetworks:       stringSliceField(proxyMap, "proxy-networks"),
			InstanceName:        stringField(proxyMap, "instance-name"),
			TLDDNSZone:          stringField(proxyMap, "tld-dns-zone"),
			UDP:                 boolFieldDefault(proxyMap, "udp", true),
			AcceptDNS:           boolPtrField(proxyMap, "accept-dns"),
			EnableExitNode:      boolPtrField(proxyMap, "enable-exit-node"),
			EnableEncryption:    boolPtrField(proxyMap, "enable-encryption"),
			EncryptionAlgorithm: stringField(proxyMap, "encryption-algorithm"),
			PrivateMode:         boolPtrField(proxyMap, "private-mode"),
			LatencyFirst:        boolPtrField(proxyMap, "latency-first"),
			DisableP2P:          boolPtrField(proxyMap, "disable-p2p"),
			EnableKCPProxy:      boolPtrField(proxyMap, "enable-kcp-proxy"),
			DisableKCPInput:     boolPtrField(proxyMap, "disable-kcp-input"),
			EnableQUICProxy:     boolPtrField(proxyMap, "enable-quic-proxy"),
			DisableQUICInput:    boolPtrField(proxyMap, "disable-quic-input"),
			MTU:                 intField(proxyMap, "mtu"),
			SecureMode:          boolPtrField(proxyMap, "secure-mode"),
			LocalPublicKey:      stringField(proxyMap, "local-public-key"),
		}
		secrets.EasyTierNetworkSecret = stringField(proxyMap, "network-secret")
		secrets.EasyTierLocalPrivateKey = stringField(proxyMap, "local-private-key")
		if cfg.TLDDNSZone != "" {
			input.Routing.IntranetDomains = []string{strings.Trim(cfg.TLDDNSZone, ".")}
		}
		input.EasyTier = cfg

	case model.VPNProtocolTailscale:
		cfg := &model.TailscaleVPNConfig{
			Hostname:               stringField(proxyMap, "hostname"),
			ControlURL:             stringField(proxyMap, "control-url"),
			Ephemeral:              boolField(proxyMap, "ephemeral"),
			UDP:                    boolFieldDefault(proxyMap, "udp", true),
			AcceptRoutes:           boolPtrField(proxyMap, "accept-routes"),
			ExitNode:               stringField(proxyMap, "exit-node"),
			ExitNodeAllowLANAccess: boolPtrField(proxyMap, "exit-node-allow-lan-access"),
		}
		secrets.TailscaleAuthKey = stringField(proxyMap, "auth-key")
		input.Tailscale = cfg

	case model.VPNProtocolSSH:
		privKey := stringField(proxyMap, "private-key")
		password := stringField(proxyMap, "password")
		authType := "password"
		if privKey != "" {
			authType = "key"
		}
		port := intField(proxyMap, "port")
		if port <= 0 {
			port = 22
		}
		cfg := &model.SSHVPNConfig{
			Server:            stringField(proxyMap, "server"),
			Port:              port,
			Username:          stringField(proxyMap, "username"),
			AuthType:          authType,
			HostKey:           stringSliceField(proxyMap, "host-key"),
			HostKeyAlgorithms: stringSliceField(proxyMap, "host-key-algorithms"),
		}
		secrets.SSHPassword = password
		secrets.SSHPrivateKey = privKey
		secrets.SSHPrivateKeyPassphrase = stringField(proxyMap, "private-key-passphrase")
		input.SSH = cfg

	case model.VPNProtocolMasque:
		port := intField(proxyMap, "port")
		if port <= 0 {
			port = 443
		}
		cfg := &model.MasqueVPNConfig{
			Server:               stringField(proxyMap, "server"),
			Port:                 port,
			PublicKey:            stringField(proxyMap, "public-key"),
			IP:                   stringField(proxyMap, "ip"),
			IPv6:                 stringField(proxyMap, "ipv6"),
			URI:                  stringField(proxyMap, "uri"),
			SNI:                  stringField(proxyMap, "sni"),
			Network:              stringField(proxyMap, "network"),
			MTU:                  intField(proxyMap, "mtu"),
			UDP:                  boolFieldDefault(proxyMap, "udp", true),
			HandshakeTimeout:     intField(proxyMap, "handshake-timeout"),
			SkipCertVerify:       boolField(proxyMap, "skip-cert-verify"),
			CongestionController: stringField(proxyMap, "congestion-controller"),
			CWND:                 intField(proxyMap, "cwnd"),
			BBRProfile:           stringField(proxyMap, "bbr-profile"),
			RemoteDNSResolve:     boolField(proxyMap, "remote-dns-resolve"),
			DNS:                  stringSliceField(proxyMap, "dns"),
		}
		cfg.IPStackMode, _ = parseIPStackFields(proxyMap)
		secrets.MasquePrivateKey = stringField(proxyMap, "private-key")
		if len(cfg.DNS) > 0 {
			input.Routing.IntranetDNS = append([]string(nil), cfg.DNS...)
		}
		input.Masque = cfg

	case model.VPNProtocolTrustTunnel:
		port := intField(proxyMap, "port")
		if port <= 0 {
			port = 443
		}
		cfg := &model.TrustTunnelVPNConfig{
			Server:               stringField(proxyMap, "server"),
			Port:                 port,
			Username:             stringField(proxyMap, "username"),
			SNI:                  stringField(proxyMap, "sni"),
			ALPN:                 stringSliceField(proxyMap, "alpn"),
			ClientFingerprint:    stringField(proxyMap, "client-fingerprint"),
			SkipCertVerify:       boolField(proxyMap, "skip-cert-verify"),
			NameCertVerify:       stringField(proxyMap, "name-cert-verify"),
			Fingerprint:          stringField(proxyMap, "fingerprint"),
			UDP:                  boolFieldDefault(proxyMap, "udp", true),
			HealthCheck:          boolField(proxyMap, "health-check"),
			Quic:                 boolField(proxyMap, "quic"),
			CongestionController: stringField(proxyMap, "congestion-controller"),
			CWND:                 intField(proxyMap, "cwnd"),
			BBRProfile:           stringField(proxyMap, "bbr-profile"),
			MaxConnections:       intField(proxyMap, "max-connections"),
			MinStreams:           intField(proxyMap, "min-streams"),
			MaxStreams:           intField(proxyMap, "max-streams"),
		}
		secrets.TrustTunnelPassword = stringField(proxyMap, "password")
		secrets.TrustTunnelPrivateKey = stringField(proxyMap, "private-key")
		secrets.TrustTunnelCertificate = stringField(proxyMap, "certificate")
		input.TrustTunnel = cfg

	case model.VPNProtocolZeroTier:
		cfg := &model.ZeroTierVPNConfig{
			Network:           stringField(proxyMap, "network"),
			Planet:            stringField(proxyMap, "planet"),
			MTU:               intField(proxyMap, "mtu"),
			PhysicalMTU:       intField(proxyMap, "physical-mtu"),
			UDP:               boolFieldDefault(proxyMap, "udp", true),
			RemoteDNSResolve:  boolField(proxyMap, "remote-dns-resolve"),
			DNS:               stringSliceField(proxyMap, "dns"),
			LowBandwidth:      boolField(proxyMap, "low-bandwidth"),
			EncryptedHello:    boolField(proxyMap, "encrypted-hello"),
			PrimaryPort:       intField(proxyMap, "primary-port"),
			SecondaryPort:     intField(proxyMap, "secondary-port"),
			TCPFallbackMode:   stringField(proxyMap, "tcp-fallback-mode"),
			TCPFallbackRelay:  stringField(proxyMap, "tcp-fallback-relay"),
			RemoteTraceTarget: stringField(proxyMap, "remote-trace-target"),
			RemoteTraceLevel:  uint64(max(0, intField(proxyMap, "remote-trace-level"))),
		}
		cfg.IPStackMode, cfg.CongestionController = parseIPStackFields(proxyMap)
		if rawOrbits := sliceField(proxyMap, "orbit"); len(rawOrbits) > 0 {
			for _, item := range rawOrbits {
				om := asStringMap(item)
				if om == nil {
					continue
				}
				cfg.Orbit = append(cfg.Orbit, model.ZeroTierOrbitConfig{
					World: stringField(om, "world"),
					Seed:  stringField(om, "seed"),
				})
			}
		}
		secrets.ZeroTierIdentitySecret = stringField(proxyMap, "identity-secret")
		if len(cfg.DNS) > 0 {
			input.Routing.IntranetDNS = append([]string(nil), cfg.DNS...)
		}
		input.ZeroTier = cfg

	case model.VPNProtocolOpenVPN:
		port := intField(proxyMap, "port")
		if port <= 0 {
			port = 1194
		}
		cfg := &model.OpenVPNConfig{
			Server:             stringField(proxyMap, "server"),
			Port:               port,
			Proto:              normalizeOVPNProto(stringField(proxyMap, "proto")),
			Dev:                stringField(proxyMap, "dev"),
			Cipher:             stringField(proxyMap, "cipher"),
			DataCiphers:        stringSliceField(proxyMap, "data-ciphers"),
			DataCipherFallback: stringField(proxyMap, "data-ciphers-fallback"),
			Auth:               stringField(proxyMap, "auth"),
			CompLZO:            stringField(proxyMap, "comp-lzo"),
			KeyDirection:       stringField(proxyMap, "key-direction"),
			Username:           stringField(proxyMap, "username"),
			Ping:               intField(proxyMap, "ping"),
			PingRestart:        intField(proxyMap, "ping-restart"),
			TranWindow:         intPtrField(proxyMap, "tran-window"),
			HandshakeTimeout:   intField(proxyMap, "handshake-timeout"),
			MTU:                intField(proxyMap, "mtu"),
			UDP:                boolFieldDefault(proxyMap, "udp", true),
			RemoteDNSResolve:   boolField(proxyMap, "remote-dns-resolve"),
			DNS:                stringSliceField(proxyMap, "dns"),
			PeerInfo:           stringMapField(proxyMap, "peer-info"),
			CA:                 stringField(proxyMap, "ca"),
			Cert:               stringField(proxyMap, "cert"),
		}
		cfg.IPStackMode, cfg.CongestionController = parseIPStackFields(proxyMap)
		secrets.OpenVPNKey = stringField(proxyMap, "key")
		secrets.OpenVPNTLSAuth = stringField(proxyMap, "tls-auth")
		secrets.OpenVPNTLSCrypt = stringField(proxyMap, "tls-crypt")
		secrets.OpenVPNTLSCryptV2 = stringField(proxyMap, "tls-crypt-v2")
		secrets.OpenVPNPassword = stringField(proxyMap, "password")
		if len(cfg.DNS) > 0 {
			input.Routing.IntranetDNS = append([]string(nil), cfg.DNS...)
		}
		input.OpenVPN = cfg
	}

	input.Secrets = secrets
	res.Input = input
	res.Notes = append([]string{fmt.Sprintf("已从 Mihomo YAML 解析 %s 出站配置，并已将敏感凭据分离至密库字段", model.VPNProtocolDisplayName(proto))}, res.Notes...)
	return res, nil
}

// ---- Importer helpers ----

func stripUTF8BOM(s string) string {
	return strings.TrimPrefix(s, "\uFEFF")
}

func stripINIComment(line string) string {
	trimmed := strings.TrimSpace(line)
	if trimmed == "" || strings.HasPrefix(trimmed, "#") || strings.HasPrefix(trimmed, ";") {
		return ""
	}
	for i := 1; i < len(trimmed); i++ {
		if (trimmed[i] == '#' || trimmed[i] == ';') && (trimmed[i-1] == ' ' || trimmed[i-1] == '\t') {
			return strings.TrimSpace(trimmed[:i])
		}
	}
	return trimmed
}

func splitCommaOrSpace(s string) []string {
	parts := strings.FieldsFunc(s, func(r rune) bool {
		return r == ',' || r == ' ' || r == '\t'
	})
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		p = strings.TrimSpace(p)
		if p != "" {
			out = append(out, p)
		}
	}
	return out
}

func parseAddressFamily(raw string) (normalized string, isV6 bool, ok bool) {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return "", false, false
	}
	if pfx, err := netip.ParsePrefix(raw); err == nil {
		addr := pfx.Addr().Unmap()
		return fmt.Sprintf("%s/%d", addr.String(), pfx.Bits()), addr.Is6(), true
	}
	if addr, err := netip.ParseAddr(raw); err == nil {
		addr = addr.Unmap()
		if addr.Is6() {
			return addr.String() + "/128", true, true
		}
		return addr.String() + "/32", false, true
	}
	return "", false, false
}

func parseCIDROrIP(raw string) (netip.Prefix, error) {
	raw = strings.TrimSpace(raw)
	if pfx, err := netip.ParsePrefix(raw); err == nil {
		return pfx, nil
	}
	addr, err := netip.ParseAddr(raw)
	if err != nil {
		return netip.Prefix{}, err
	}
	addr = addr.Unmap()
	return netip.PrefixFrom(addr, addr.BitLen()), nil
}

func splitHostPortDefault(endpoint string, defaultPort int) (string, int, error) {
	endpoint = strings.TrimSpace(endpoint)
	if endpoint == "" {
		return "", defaultPort, nil
	}
	host, portStr, err := net.SplitHostPort(endpoint)
	if err != nil {
		if !strings.Contains(endpoint, ":") {
			return endpoint, defaultPort, nil
		}
		return endpoint, defaultPort, err
	}
	p, pErr := strconv.Atoi(portStr)
	if pErr != nil || p <= 0 || p > 65535 {
		return host, defaultPort, fmt.Errorf("端口无效: %s", portStr)
	}
	return host, p, nil
}

func parseLooseBool(val string) (bool, bool) {
	switch strings.ToLower(strings.TrimSpace(val)) {
	case "1", "true", "yes", "on":
		return true, true
	case "0", "false", "no", "off":
		return false, true
	default:
		return false, false
	}
}

func deriveNameFromFile(filePath string) string {
	filePath = strings.TrimSpace(filePath)
	if filePath == "" {
		return ""
	}
	base := filepath.Base(filePath)
	ext := filepath.Ext(base)
	return strings.TrimSpace(strings.TrimSuffix(base, ext))
}

func normalizeOVPNProto(proto string) string {
	switch strings.ToLower(strings.TrimSpace(proto)) {
	case "", "udp", "udp4", "udp6":
		return "udp"
	case "tcp", "tcp-client", "tcp4", "tcp4-client", "tcp6", "tcp6-client":
		return "tcp"
	default:
		return strings.ToLower(strings.TrimSpace(proto))
	}
}

func splitOpenVPNArgs(line string) []string {
	var args []string
	var cur strings.Builder
	var quote rune
	escaped := false

	for _, r := range line {
		if escaped {
			cur.WriteRune(r)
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
				continue
			}
			cur.WriteRune(r)
			continue
		}
		switch r {
		case '#', ';':
			if cur.Len() > 0 {
				args = append(args, cur.String())
			}
			return args
		case '"', '\'':
			quote = r
		case ' ', '\t':
			if cur.Len() > 0 {
				args = append(args, cur.String())
				cur.Reset()
			}
		default:
			cur.WriteRune(r)
		}
	}
	if cur.Len() > 0 {
		args = append(args, cur.String())
	}
	return args
}

func parseOpenVPNRouteDirective(args []string) (cidr string, isDefault bool, isNetGateway bool, ok bool) {
	if len(args) == 0 {
		return "", false, false, false
	}
	netStr := strings.TrimSpace(args[0])
	if netStr == "" || strings.EqualFold(netStr, "net_gateway") || strings.EqualFold(netStr, "vpn_gateway") || strings.EqualFold(netStr, "remote_host") {
		return "", false, false, false
	}
	for _, tok := range args[1:] {
		if strings.EqualFold(strings.TrimSpace(tok), "net_gateway") {
			isNetGateway = true
		}
	}
	if pfx, err := netip.ParsePrefix(netStr); err == nil {
		norm := pfx.Masked().String()
		if pfx.Bits() == 0 {
			return norm, true, isNetGateway, true
		}
		return norm, false, isNetGateway, true
	}
	addr, err := netip.ParseAddr(netStr)
	if err != nil {
		return "", false, false, false
	}
	addr = addr.Unmap()
	bits := addr.BitLen()
	if len(args) >= 2 && addr.Is4() {
		if maskAddr, mErr := netip.ParseAddr(strings.TrimSpace(args[1])); mErr == nil && maskAddr.Unmap().Is4() {
			ones, valid := ipv4MaskOnes(maskAddr.Unmap())
			if !valid {
				return "", false, false, false
			}
			bits = ones
		}
	}
	pfx := netip.PrefixFrom(addr, bits).Masked()
	norm := pfx.String()
	if pfx.Bits() == 0 {
		return norm, true, isNetGateway, true
	}
	return norm, false, isNetGateway, true
}

func parseOpenVPNRouteIPv6Directive(args []string) (cidr string, isDefault bool, isNetGateway bool, ok bool) {
	if len(args) == 0 {
		return "", false, false, false
	}
	target := strings.TrimSpace(args[0])
	if target == "" {
		return "", false, false, false
	}
	for _, tok := range args[1:] {
		if strings.EqualFold(strings.TrimSpace(tok), "net_gateway") {
			isNetGateway = true
		}
	}
	if pfx, err := netip.ParsePrefix(target); err == nil {
		norm := pfx.Masked().String()
		if pfx.Bits() == 0 {
			return norm, true, isNetGateway, true
		}
		return norm, false, isNetGateway, true
	}
	if addr, err := netip.ParseAddr(target); err == nil && addr.Is6() {
		return netip.PrefixFrom(addr, 128).String(), false, isNetGateway, true
	}
	return "", false, false, false
}

func readSafeSiblingFile(baseDir, ref string) (string, error) {
	ref = strings.TrimSpace(ref)
	if ref == "" {
		return "", errors.New("文件路径为空")
	}
	if filepath.IsAbs(ref) {
		return "", errors.New("出于安全考虑，仅自动读取同目录相对路径证书文件")
	}
	absBase, err := filepath.Abs(baseDir)
	if err != nil {
		return "", err
	}
	target := filepath.Clean(filepath.Join(absBase, ref))
	rel, err := filepath.Rel(absBase, target)
	if err != nil || strings.HasPrefix(rel, "..") || filepath.IsAbs(rel) {
		return "", errors.New("拒绝读取配置文件目录之外的相对路径")
	}
	info, err := os.Stat(target)
	if err != nil {
		return "", err
	}
	if info.IsDir() {
		return "", errors.New("目标是目录而非文件")
	}
	if info.Size() > maxImportedCertBytes {
		return "", fmt.Errorf("文件过大 (%d 字节)", info.Size())
	}
	raw, err := os.ReadFile(target)
	if err != nil {
		return "", err
	}
	return stripUTF8BOM(normalizeLF(string(raw))), nil
}

func extractFirstProxyMap(rawDoc any) (map[string]any, int, error) {
	switch v := rawDoc.(type) {
	case map[string]any:
		if rawProxies, ok := v["proxies"]; ok {
			list := asSlice(rawProxies)
			if len(list) == 0 {
				return nil, 0, errors.New("YAML 的 proxies 列表为空")
			}
			for _, item := range list {
				pm := asStringMap(item)
				if pm == nil {
					continue
				}
				if model.IsValidVPNProtocol(stringField(pm, "type")) {
					return pm, len(list) - 1, nil
				}
			}
			if first := asStringMap(list[0]); first != nil {
				return first, len(list) - 1, nil
			}
			return nil, 0, errors.New("proxies 列表中未找到有效的节点对象")
		}
		return v, 0, nil

	case []any:
		if len(v) == 0 {
			return nil, 0, errors.New("YAML 节点列表为空")
		}
		for _, item := range v {
			pm := asStringMap(item)
			if pm != nil && model.IsValidVPNProtocol(stringField(pm, "type")) {
				return pm, len(v) - 1, nil
			}
		}
		if first := asStringMap(v[0]); first != nil {
			return first, len(v) - 1, nil
		}
		return nil, 0, errors.New("YAML 列表中未找到有效的节点对象")

	default:
		return nil, 0, errors.New("YAML 内容必须为单个节点映射或 proxies 列表")
	}
}

func asStringMap(v any) map[string]any {
	switch m := v.(type) {
	case map[string]any:
		return m
	case map[any]any:
		out := make(map[string]any, len(m))
		for k, val := range m {
			out[fmt.Sprint(k)] = val
		}
		return out
	default:
		return nil
	}
}

func asSlice(v any) []any {
	if s, ok := v.([]any); ok {
		return s
	}
	return nil
}

func stringField(m map[string]any, key string) string {
	if m == nil {
		return ""
	}
	v, ok := m[key]
	if !ok || v == nil {
		return ""
	}
	switch s := v.(type) {
	case string:
		return strings.TrimSpace(s)
	default:
		return strings.TrimSpace(fmt.Sprint(s))
	}
}

func intField(m map[string]any, key string) int {
	if m == nil {
		return 0
	}
	v, ok := m[key]
	if !ok || v == nil {
		return 0
	}
	switch n := v.(type) {
	case int:
		return n
	case int64:
		return int(n)
	case uint64:
		return int(n)
	case float64:
		return int(n)
	case string:
		parsed, _ := strconv.Atoi(strings.TrimSpace(n))
		return parsed
	default:
		return 0
	}
}

func int64Field(m map[string]any, key string) int64 {
	if m == nil {
		return 0
	}
	v, ok := m[key]
	if !ok || v == nil {
		return 0
	}
	switch n := v.(type) {
	case int:
		return int64(n)
	case int64:
		return n
	case uint64:
		return int64(n)
	case float64:
		return int64(n)
	case string:
		parsed, _ := strconv.ParseInt(strings.TrimSpace(n), 10, 64)
		return parsed
	default:
		return 0
	}
}

func intPtrField(m map[string]any, key string) *int {
	if m == nil {
		return nil
	}
	if _, ok := m[key]; !ok {
		return nil
	}
	v := intField(m, key)
	return &v
}

func boolField(m map[string]any, key string) bool {
	return boolFieldDefault(m, key, false)
}

func boolFieldDefault(m map[string]any, key string, def bool) bool {
	p := boolPtrField(m, key)
	if p == nil {
		return def
	}
	return *p
}

func boolPtrField(m map[string]any, key string) *bool {
	if m == nil {
		return nil
	}
	v, ok := m[key]
	if !ok || v == nil {
		return nil
	}
	switch b := v.(type) {
	case bool:
		val := b
		return &val
	case string:
		if parsed, valid := parseLooseBool(b); valid {
			return &parsed
		}
	}
	return nil
}

func sliceField(m map[string]any, key string) []any {
	if m == nil {
		return nil
	}
	return asSlice(m[key])
}

func stringSliceField(m map[string]any, key string) []string {
	if m == nil {
		return nil
	}
	v, ok := m[key]
	if !ok || v == nil {
		return nil
	}
	switch s := v.(type) {
	case string:
		if strings.TrimSpace(s) == "" {
			return nil
		}
		return []string{strings.TrimSpace(s)}
	case []string:
		return normalizeTrimmedUnique(s)
	case []any:
		out := make([]string, 0, len(s))
		for _, item := range s {
			txt := strings.TrimSpace(fmt.Sprint(item))
			if txt != "" {
				out = append(out, txt)
			}
		}
		return out
	default:
		return nil
	}
}

func intSliceField(m map[string]any, key string) []int {
	raw := sliceField(m, key)
	if len(raw) == 0 {
		return nil
	}
	out := make([]int, 0, len(raw))
	for _, item := range raw {
		switch n := item.(type) {
		case int:
			out = append(out, n)
		case int64:
			out = append(out, int(n))
		case float64:
			out = append(out, int(n))
		case string:
			if parsed, err := strconv.Atoi(strings.TrimSpace(n)); err == nil {
				out = append(out, parsed)
			}
		}
	}
	return out
}

func stringMapField(m map[string]any, key string) map[string]string {
	sub := asStringMap(m[key])
	if len(sub) == 0 {
		return nil
	}
	out := make(map[string]string, len(sub))
	for k, v := range sub {
		out[k] = fmt.Sprint(v)
	}
	return out
}

func parseIPStackFields(m map[string]any) (mode, cc string) {
	sub := asStringMap(m["ip-stack"])
	if sub == nil {
		return "", ""
	}
	return stringField(sub, "mode"), stringField(sub, "congestion-controller")
}

func parseAmneziaWGFromMap(m map[string]any) *model.AmneziaWGConfig {
	return &model.AmneziaWGConfig{
		Version:                intField(m, "version"),
		JC:                     intField(m, "jc"),
		JMin:                   intField(m, "jmin"),
		JMax:                   intField(m, "jmax"),
		S1:                     intField(m, "s1"),
		S2:                     intField(m, "s2"),
		S3:                     intField(m, "s3"),
		S4:                     intField(m, "s4"),
		H1:                     stringField(m, "h1"),
		H2:                     stringField(m, "h2"),
		H3:                     stringField(m, "h3"),
		H4:                     stringField(m, "h4"),
		I1:                     stringField(m, "i1"),
		I2:                     stringField(m, "i2"),
		I3:                     stringField(m, "i3"),
		I4:                     stringField(m, "i4"),
		I5:                     stringField(m, "i5"),
		J1:                     stringField(m, "j1"),
		J2:                     stringField(m, "j2"),
		J3:                     stringField(m, "j3"),
		Itime:                  int64Field(m, "itime"),
		HeaderProtectionKey:    stringField(m, "header-protection-key"),
		ContentPaddingAddition: stringField(m, "content-padding-addition"),
		RekeyAfterTime:         stringField(m, "rekey-after-time"),
		RekeyTimeout:           stringField(m, "rekey-timeout"),
		RejectAfterTime:        stringField(m, "reject-after-time"),
		KeepaliveTimeout:       stringField(m, "keepalive-timeout"),
		MaxHandshakeAttempts:   stringField(m, "max-handshake-attempts"),
		RandomTrailers:         boolField(m, "random-trailers"),
		DisableCookies:         boolField(m, "disable-cookies"),
	}
}
