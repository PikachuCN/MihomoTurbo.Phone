package vpn

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/metacubex/mihomo/adapter"
	C "github.com/metacubex/mihomo/constant"

	"mihomoturbo-phone/core/model"
)

// DefaultHTTPProbeURL is the lightweight public HTTP 204 endpoint used when probing
// non-mesh VPN tunnels without a custom intranet target.
const DefaultHTTPProbeURL = "https://www.gstatic.com/generate_204"

// ProbeProxy probes reachability through an active Mihomo constant.Proxy using TCP, HTTP,
// or auto mode (which wakes lazy overlay tunnels or defaults to DefaultHTTPProbeURL).
func ProbeProxy(ctx context.Context, proxy C.Proxy, cfg model.VPNProbeConfig) model.VPNProbeResult {
	testedAt := time.Now().Format(time.RFC3339)
	if proxy == nil {
		return model.VPNProbeResult{
			OK:       false,
			Mode:     "auto",
			Error:    "代理实例未初始化",
			Message:  "探活失败：代理实例不可用",
			TestedAt: testedAt,
		}
	}

	timeout := time.Duration(cfg.TimeoutMs) * time.Millisecond
	if timeout <= 0 {
		timeout = 8 * time.Second
	} else if timeout < time.Second {
		timeout = time.Second
	} else if timeout > 60*time.Second {
		timeout = 60 * time.Second
	}

	if ctx == nil {
		ctx = context.Background()
	}
	probeCtx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()

	mode := strings.ToLower(strings.TrimSpace(cfg.Mode))
	target := strings.TrimSpace(cfg.Target)

	switch mode {
	case "tcp":
		return probeTCP(probeCtx, proxy, target, testedAt)
	case "http":
		if target == "" {
			target = DefaultHTTPProbeURL
		}
		return probeHTTP(probeCtx, proxy, target, timeout, testedAt)
	default:
		if target != "" {
			lower := strings.ToLower(target)
			if strings.HasPrefix(lower, "http://") || strings.HasPrefix(lower, "https://") {
				return probeHTTP(probeCtx, proxy, target, timeout, testedAt)
			}
			return probeTCP(probeCtx, proxy, target, testedAt)
		}
		if isLazyMeshProxy(proxy.Type()) {
			return probeWakeOverlay(probeCtx, proxy, testedAt)
		}
		return probeHTTP(probeCtx, proxy, DefaultHTTPProbeURL, timeout, testedAt)
	}
}

// ProbeProfileIsolated instantiates a temporary isolated Mihomo proxy for profile+secrets,
// executes ProbeProxy, and deterministically closes the proxy afterward.
func ProbeProfileIsolated(
	ctx context.Context,
	profile model.VPNProfileRecord,
	secrets VPNSecretBundle,
	cfg model.VPNProbeConfig,
) model.VPNProbeResult {
	testedAt := time.Now().Format(time.RFC3339)
	m, err := BuildOutboundMap(profile, secrets, profile.Name, "")
	if err != nil {
		return model.VPNProbeResult{
			ProfileID: profile.ID,
			OK:        false,
			Mode:      cfg.Mode,
			Target:    cfg.Target,
			Error:     err.Error(),
			Message:   "构造 VPN 隧道配置失败",
			TestedAt:  testedAt,
		}
	}
	p, err := adapter.ParseProxy(m)
	if err != nil {
		tErr := translateMihomoError(profile.Protocol, err)
		return model.VPNProbeResult{
			ProfileID: profile.ID,
			OK:        false,
			Mode:      cfg.Mode,
			Target:    cfg.Target,
			Error:     tErr.Error(),
			Message:   "初始化 VPN 隧道适配器失败",
			TestedAt:  testedAt,
		}
	}
	defer func() {
		if p != nil {
			_ = p.Close()
		}
	}()

	res := ProbeProxy(ctx, p, cfg)
	res.ProfileID = profile.ID
	return res
}

func isLazyMeshProxy(tp C.AdapterType) bool {
	switch tp {
	case C.Tailscale, C.EasyTier, C.ZeroTier:
		return true
	default:
		return false
	}
}

func probeTCP(ctx context.Context, proxy C.Proxy, target string, testedAt string) model.VPNProbeResult {
	res := model.VPNProbeResult{
		Mode:     "tcp",
		Target:   target,
		TestedAt: testedAt,
	}
	if target == "" {
		res.Error = "TCP 探活目标不能为空，请填写 主机:端口（例如 10.0.0.1:22）"
		res.Message = res.Error
		return res
	}
	meta, err := buildTCPMetadata(target)
	if err != nil {
		res.Error = fmt.Sprintf("TCP 探活目标格式无效，应为 主机:端口（例如 10.0.0.1:22）: %v", err)
		res.Message = res.Error
		return res
	}

	start := time.Now()
	conn, dialErr := dialTCPGuarded(ctx, proxy, meta)
	elapsed := int(time.Since(start).Milliseconds())
	if dialErr != nil {
		res.RTTMs = elapsed
		res.Error = formatProbeError(proxy.Type(), target, dialErr)
		res.Message = fmt.Sprintf("内网 TCP 探活失败 (%s)", target)
		return res
	}
	forceCloseConn(conn)
	if elapsed < 1 {
		elapsed = 1
	}
	res.OK = true
	res.RTTMs = elapsed
	res.Message = fmt.Sprintf("TCP 端口连通正常 (%dms)", elapsed)
	return res
}

func probeHTTP(ctx context.Context, proxy C.Proxy, target string, timeout time.Duration, testedAt string) model.VPNProbeResult {
	res := model.VPNProbeResult{
		Mode:     "http",
		Target:   target,
		TestedAt: testedAt,
	}
	u, err := url.Parse(target)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		res.Error = fmt.Sprintf("HTTP 探活目标 URL 无效: %q", target)
		res.Message = res.Error
		return res
	}

	skipTLS := isPrivateOrIntranetHost(u.Hostname())
	client, abort := buildAbortableHTTPClient(proxy, timeout, skipTLS)
	defer abort()

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		res.Error = fmt.Sprintf("构造 HTTP 请求失败: %v", err)
		res.Message = res.Error
		return res
	}
	req.Header.Set("User-Agent", "MihomoTurbo-VPN-Probe/1.0")

	start := time.Now()
	resp, doErr := client.Do(req)
	elapsed := int(time.Since(start).Milliseconds())
	if doErr != nil {
		res.RTTMs = elapsed
		res.Error = formatProbeError(proxy.Type(), target, doErr)
		res.Message = fmt.Sprintf("HTTP 探活失败 (%s)", target)
		return res
	}
	defer func() {
		_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))
		_ = resp.Body.Close()
	}()

	if elapsed < 1 {
		elapsed = 1
	}
	res.RTTMs = elapsed
	res.HTTPCode = resp.StatusCode
	if resp.StatusCode >= 200 && resp.StatusCode < 500 {
		res.OK = true
		res.Message = fmt.Sprintf("HTTP 探活连通正常 (HTTP %d, %dms)", resp.StatusCode, elapsed)
	} else {
		res.OK = false
		res.Error = fmt.Sprintf("目标返回服务端错误 HTTP %d", resp.StatusCode)
		res.Message = res.Error
	}
	return res
}

func probeWakeOverlay(ctx context.Context, proxy C.Proxy, testedAt string) model.VPNProbeResult {
	wakeTarget := "100.100.100.100:80"
	res := model.VPNProbeResult{
		Mode:     "wake",
		Target:   wakeTarget,
		TestedAt: testedAt,
	}
	meta, _ := buildTCPMetadata(wakeTarget)
	conn, err := dialTCPGuarded(ctx, proxy, meta)
	if err == nil {
		forceCloseConn(conn)
		res.OK = true
		res.Message = formatWakeReadyMessage(proxy.Type())
		return res
	}

	return classifyWakeOverlayError(proxy.Type(), res, err)
}

func classifyWakeOverlayError(tp C.AdapterType, res model.VPNProbeResult, err error) model.VPNProbeResult {
	if err == nil {
		res.OK = true
		res.Error = ""
		res.RTTMs = 0
		res.Message = formatWakeReadyMessage(tp)
		return res
	}

	lower := strings.ToLower(err.Error())
	// ZeroTier's ValidateDestination only runs after controller config, managed addresses,
	// and IP stack are all up, so an "outside ZeroTier managed routes" or IPv4-absent rejection
	// against the dummy wake address proves the ZeroTier tunnel is already online and ready.
	if strings.Contains(lower, "outside zerotier managed routes") ||
		strings.Contains(lower, "zerotier network has no managed ipv4 address") {
		res.OK = true
		res.Error = ""
		res.RTTMs = 0
		res.Message = formatWakeReadyMessage(C.ZeroTier)
		return res
	}

	if tp == C.ZeroTier || strings.Contains(lower, "zerotier") {
		if translated, matched := translateZeroTierProbeError(lower, ""); matched {
			res.OK = false
			res.RTTMs = 0
			res.Error = translated
			res.Message = translated
			return res
		}
	}

	if strings.Contains(lower, "connection refused") ||
		strings.Contains(lower, "no route") ||
		strings.Contains(lower, "unreachable") ||
		strings.Contains(lower, "reset by peer") ||
		(strings.Contains(lower, "not found") && !strings.Contains(lower, "network not found")) {
		res.OK = true
		res.Error = ""
		res.RTTMs = 0
		res.Message = formatWakeTriggeredMessage(tp)
		return res
	}

	if errors.Is(err, context.DeadlineExceeded) || strings.Contains(lower, "deadline exceeded") {
		res.OK = false
		res.RTTMs = 0
		res.Error = formatWakeTimeoutMessage(tp)
		res.Message = res.Error
		return res
	}

	res.OK = false
	res.RTTMs = 0
	res.Error = formatProbeError(tp, "", err)
	res.Message = "已触发隧道启动，请查看卡片授权提示或日志（如需测通内网请填写探活目标）"
	return res
}

func formatWakeReadyMessage(tp C.AdapterType) string {
	switch tp {
	case C.ZeroTier:
		return "ZeroTier 隧道已就绪；未配置探活目标，填写网段内设备地址可测量真实延迟"
	case C.Tailscale:
		return "Tailscale 隧道已就绪；未配置探活目标，填写组网内设备地址可测量真实延迟"
	case C.EasyTier:
		return "EasyTier 隧道已就绪；未配置探活目标，填写组网内设备地址可测量真实延迟"
	default:
		return "组网隧道已唤醒并就绪；填写内网探活目标可测量真实延迟"
	}
}

func formatWakeTriggeredMessage(tp C.AdapterType) string {
	switch tp {
	case C.ZeroTier:
		return "ZeroTier 隧道已唤醒；未配置探活目标，填写网段内设备地址可测量真实延迟"
	case C.Tailscale:
		return "Tailscale 隧道已唤醒；未配置探活目标，填写组网内设备地址可测量真实延迟"
	case C.EasyTier:
		return "EasyTier 隧道已唤醒；未配置探活目标，填写组网内设备地址可测量真实延迟"
	default:
		return "已触发组网隧道唤醒；填写内网探活目标可测量真实延迟"
	}
}

func formatWakeTimeoutMessage(tp C.AdapterType) string {
	switch tp {
	case C.ZeroTier:
		return "ZeroTier 握手等待超时，请确认节点 ID 已在控制台勾选授权且网络畅通"
	case C.Tailscale:
		return "Tailscale 唤醒等待超时，请打开授权链接完成登录或确认网络畅通"
	case C.EasyTier:
		return "EasyTier 唤醒等待超时，请检查引导节点连通性与网络密钥"
	default:
		return "隧道唤醒等待超时，请检查网络连接或授权状态后重试"
	}
}

func formatProbeError(tp C.AdapterType, target string, err error) string {
	if err == nil {
		return ""
	}
	raw := strings.TrimSpace(err.Error())
	lower := strings.ToLower(raw)
	if tp == C.ZeroTier || strings.Contains(lower, "zerotier") {
		if translated, ok := translateZeroTierProbeError(lower, target); ok {
			return translated
		}
	}
	return raw
}

func translateZeroTierProbeError(lower, target string) (string, bool) {
	switch {
	case strings.Contains(lower, "outside zerotier managed routes"):
		if target != "" {
			return fmt.Sprintf("目标 %s 不在 ZeroTier 托管路由网段内，请核对控制台 Managed Routes 或更换探活目标", target), true
		}
		return "目标地址不在 ZeroTier 托管路由网段内，请核对控制台 Managed Routes 或更换探活目标", true
	case strings.Contains(lower, "zerotier network access denied") || strings.Contains(lower, "access denied"):
		return "ZeroTier 网络拒绝访问，请复制节点 ID 前往控制台勾选授权", true
	case strings.Contains(lower, "zerotier network not found") || strings.Contains(lower, "unsupported zerotier ad-hoc network id"):
		return "未找到该 ZeroTier 网络，请核对 16 位网络 ID 是否正确", true
	case strings.Contains(lower, "zerotier network was left"):
		return "本节点已退出该 ZeroTier 网络，请重新连接", true
	case strings.Contains(lower, "zerotier network authentication required"):
		return "ZeroTier 网络需要浏览器 SSO 登录认证，请打开授权链接完成登录", true
	case strings.Contains(lower, "assigned no managed addresses"):
		return "ZeroTier 控制器尚未为本节点分配内网 IP，请检查控制台 IP 自动分配设置", true
	case strings.Contains(lower, "zerotier network has no managed ipv4 address"):
		return "ZeroTier 网络未分配 IPv4 地址，请检查控制台配置或改用 IPv6 探活目标", true
	case strings.Contains(lower, "zerotier core is not ready") || strings.Contains(lower, "zerotier stack is not ready"):
		return "ZeroTier 隧道正在初始化，请稍候重试", true
	default:
		return "", false
	}
}

func buildTCPMetadata(addr string) (*C.Metadata, error) {
	host, portStr, err := net.SplitHostPort(strings.TrimSpace(addr))
	if err != nil {
		return nil, err
	}
	portNum, err := strconv.ParseUint(portStr, 10, 16)
	if err != nil || portNum == 0 {
		return nil, fmt.Errorf("无效端口号 %q", portStr)
	}
	meta := &C.Metadata{
		NetWork: C.TCP,
		Type:    C.INNER,
		DstPort: uint16(portNum),
	}
	if ip, parseErr := netip.ParseAddr(host); parseErr == nil {
		meta.DstIP = ip.Unmap()
	} else {
		meta.Host = host
	}
	return meta, nil
}

func dialTCPGuarded(ctx context.Context, proxy C.Proxy, meta *C.Metadata) (net.Conn, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	type dialRes struct {
		conn net.Conn
		err  error
	}
	ch := make(chan dialRes, 1)
	go func() {
		var r dialRes
		defer func() {
			if rec := recover(); rec != nil {
				r = dialRes{err: fmt.Errorf("VPN 隧道拨号异常: %v", rec)}
			}
			select {
			case ch <- r:
			default:
				if r.conn != nil {
					forceCloseConn(r.conn)
				}
			}
		}()
		c, err := proxy.DialContext(ctx, meta)
		r = dialRes{conn: c, err: err}
	}()

	select {
	case r := <-ch:
		if r.err != nil {
			if r.conn != nil {
				forceCloseConn(r.conn)
			}
			return nil, r.err
		}
		if r.conn == nil {
			return nil, errors.New("代理返回空连接")
		}
		if err := ctx.Err(); err != nil {
			forceCloseConn(r.conn)
			return nil, err
		}
		return r.conn, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

func forceCloseConn(conn net.Conn) {
	if conn == nil {
		return
	}
	go func() {
		defer func() { _ = recover() }()
		_ = conn.SetDeadline(time.Now())
		_ = conn.Close()
	}()
}

func isPrivateOrIntranetHost(host string) bool {
	host = strings.TrimSpace(strings.ToLower(host))
	if host == "" {
		return false
	}
	if ip, err := netip.ParseAddr(host); err == nil {
		ip = ip.Unmap()
		if ip.IsPrivate() || ip.IsLoopback() || ip.IsLinkLocalUnicast() {
			return true
		}
		if cgnat, cErr := netip.ParsePrefix("100.64.0.0/10"); cErr == nil && cgnat.Contains(ip) {
			return true
		}
		return false
	}
	if !strings.Contains(host, ".") {
		return true
	}
	for _, suffix := range []string{".local", ".lan", ".internal", ".corp", ".home", ".ts.net", ".et.net", ".home.arpa"} {
		if strings.HasSuffix(host, suffix) {
			return true
		}
	}
	return false
}

type probeConnTracker struct {
	mu      sync.Mutex
	aborted bool
	conns   map[*probeTrackedConn]struct{}
}

type probeTrackedConn struct {
	net.Conn
	tracker   *probeConnTracker
	closeOnce sync.Once
	closeErr  error
}

func (c *probeTrackedConn) Close() error {
	c.closeOnce.Do(func() {
		c.tracker.mu.Lock()
		delete(c.tracker.conns, c)
		c.tracker.mu.Unlock()
		_ = c.Conn.SetDeadline(time.Now())
		c.closeErr = c.Conn.Close()
	})
	return c.closeErr
}

func (t *probeConnTracker) track(raw net.Conn) (net.Conn, error) {
	t.mu.Lock()
	if t.aborted {
		t.mu.Unlock()
		forceCloseConn(raw)
		return nil, context.Canceled
	}
	tc := &probeTrackedConn{Conn: raw, tracker: t}
	t.conns[tc] = struct{}{}
	t.mu.Unlock()
	return tc, nil
}

func (t *probeConnTracker) abortAll() {
	t.mu.Lock()
	t.aborted = true
	list := make([]*probeTrackedConn, 0, len(t.conns))
	for tc := range t.conns {
		list = append(list, tc)
	}
	t.conns = make(map[*probeTrackedConn]struct{})
	t.mu.Unlock()
	for _, tc := range list {
		_ = tc.Conn.SetDeadline(time.Now())
		go func(c *probeTrackedConn) {
			defer func() { _ = recover() }()
			_ = c.Close()
		}(tc)
	}
}

func buildAbortableHTTPClient(proxy C.Proxy, timeout time.Duration, skipTLSVerify bool) (*http.Client, func()) {
	tracker := &probeConnTracker{conns: make(map[*probeTrackedConn]struct{})}
	tlsTimeout := min(timeout, 8*time.Second)

	tr := &http.Transport{
		Proxy:                 nil,
		DisableKeepAlives:     true,
		TLSHandshakeTimeout:   tlsTimeout,
		ResponseHeaderTimeout: timeout,
		TLSClientConfig: &tls.Config{
			InsecureSkipVerify: skipTLSVerify,
		},
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			meta, err := buildTCPMetadata(addr)
			if err != nil {
				return nil, err
			}
			conn, err := dialTCPGuarded(ctx, proxy, meta)
			if err != nil {
				return nil, err
			}
			return tracker.track(conn)
		},
	}

	abort := func() {
		tracker.abortAll()
		tr.CloseIdleConnections()
	}

	return &http.Client{
		Transport: tr,
		Timeout:   timeout,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}, abort
}
