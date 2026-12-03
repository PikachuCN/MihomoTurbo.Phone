package diagnostics

import (
	"context"
	"errors"
	"fmt"
	"io"
	"math"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/metacubex/mihomo/adapter"
	"github.com/metacubex/mihomo/adapter/outbound"
	"github.com/metacubex/mihomo/component/proxydialer"
	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/tunnel"

	"mihomoturbo-phone/core/model"
)

const (
	browserUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

	maxSmallBodyBytes     = 256 * 1024
	maxStreamingBodyBytes = 512 * 1024
	maxSiteBodyBytes      = 4 * 1024
)

var _ proxydialer.Tunnel = (*isolatedTunnel)(nil)

// isolatedTunnel implements proxydialer.Tunnel for standalone adapter.ParseProxy calls
// without mutating Mihomo's global tunnel state.
type isolatedTunnel struct {
	proxies map[string]constant.Proxy
}

func newIsolatedTunnel() *isolatedTunnel {
	return &isolatedTunnel{
		proxies: map[string]constant.Proxy{
			"DIRECT":      adapter.NewProxy(outbound.NewDirect()),
			"REJECT":      adapter.NewProxy(outbound.NewReject()),
			"REJECT-DROP": adapter.NewProxy(outbound.NewRejectDrop()),
			"PASS":        adapter.NewProxy(outbound.NewPass()),
		},
	}
}

func (t *isolatedTunnel) HandleTCPConn(conn net.Conn, _ *constant.Metadata) {
	if conn != nil {
		_ = conn.Close()
	}
}

func (t *isolatedTunnel) HandleUDPPacket(packet constant.UDPPacket, _ *constant.Metadata) {
	if packet != nil {
		packet.Drop()
	}
}

func (t *isolatedTunnel) NatTable() constant.NatTable {
	return tunnel.NatTable()
}

func (t *isolatedTunnel) Proxies() map[string]constant.Proxy {
	cp := make(map[string]constant.Proxy, len(t.proxies))
	for k, v := range t.proxies {
		cp[k] = v
	}
	return cp
}

// ParseIsolatedNodeProxy deep-clones and sanitizes rawConfig, then builds an isolated
// Mihomo constant.Proxy without touching the live runtime tunnel.
func ParseIsolatedNodeProxy(rawConfig map[string]any) (proxy constant.Proxy, err error) {
	if len(rawConfig) == 0 {
		return nil, errors.New("代理节点配置为空")
	}
	defer func() {
		if rec := recover(); rec != nil {
			proxy = nil
			err = fmt.Errorf("解析隔离代理异常: %v", rec)
		}
	}()

	cloned := sanitizeProxyConfig(deepCloneMap(rawConfig))
	if _, ok := cloned["type"]; !ok {
		return nil, errors.New("代理配置缺少协议字段 type")
	}
	if name, ok := cloned["name"].(string); !ok || strings.TrimSpace(name) == "" {
		cloned["name"] = "diag-isolated-proxy"
	}
	// Avoid dangling dialer-proxy references when running isolated outside the full runtime.
	if dp, ok := cloned["dialer-proxy"].(string); ok {
		upper := strings.ToUpper(strings.TrimSpace(dp))
		if upper != "" && upper != "DIRECT" {
			delete(cloned, "dialer-proxy")
		}
	}
	return adapter.ParseProxy(cloned, adapter.WithTunnelForAPI(newIsolatedTunnel()))
}

// BuildAbortableProxyClient returns an *http.Client that dials exclusively through proxy
// and an abort closure that forcibly closes all active and idle connections to prevent leaks.
func BuildAbortableProxyClient(proxy constant.Proxy, timeout time.Duration) (*http.Client, func()) {
	if timeout <= 0 {
		timeout = 10 * time.Second
	}
	tlsTimeout := min(timeout, 8*time.Second)
	dialCap := min(max(timeout, 5*time.Second), 15*time.Second)
	tracker := newActiveConnTracker()

	tr := &http.Transport{
		Proxy:                 nil,
		DisableKeepAlives:     false,
		ForceAttemptHTTP2:     true,
		MaxIdleConns:          12,
		MaxIdleConnsPerHost:   6,
		IdleConnTimeout:       20 * time.Second,
		TLSHandshakeTimeout:   tlsTimeout,
		ResponseHeaderTimeout: timeout,
		ExpectContinueTimeout: 1 * time.Second,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			if proxy == nil {
				return nil, errors.New("代理适配器为空")
			}
			if tracker.IsAborted() {
				return nil, context.Canceled
			}
			meta, err := buildTCPMetadata(addr)
			if err != nil {
				return nil, err
			}
			conn, err := dialProxyGuarded(ctx, proxy, meta, dialCap)
			if err != nil {
				return nil, err
			}
			return tracker.Track(conn)
		},
	}

	abort := func() {
		tracker.AbortAll()
		tr.CloseIdleConnections()
	}

	return &http.Client{
		Transport: tr,
		Timeout:   timeout,
	}, abort
}

// BuildMixedProxyClient builds an isolated *http.Client routing through the local Mihomo
// MixedPort URL (e.g. "http://127.0.0.1:7890") without mutating http.DefaultClient.
func BuildMixedProxyClient(proxyURL string, timeout time.Duration) (*http.Client, func(), error) {
	parsed, err := url.Parse(strings.TrimSpace(proxyURL))
	if err != nil || parsed.Scheme == "" || parsed.Host == "" {
		return nil, func() {}, fmt.Errorf("无效的本地混合代理地址: %q", proxyURL)
	}
	if timeout <= 0 {
		timeout = 10 * time.Second
	}
	tlsTimeout := min(timeout, 8*time.Second)
	tracker := newActiveConnTracker()
	dialer := &net.Dialer{
		Timeout:   min(timeout, 8*time.Second),
		KeepAlive: 15 * time.Second,
	}

	tr := &http.Transport{
		Proxy:                 http.ProxyURL(parsed),
		DisableKeepAlives:     false,
		ForceAttemptHTTP2:     true,
		MaxIdleConns:          16,
		MaxIdleConnsPerHost:   8,
		IdleConnTimeout:       20 * time.Second,
		TLSHandshakeTimeout:   tlsTimeout,
		ResponseHeaderTimeout: timeout,
		ExpectContinueTimeout: 1 * time.Second,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			if tracker.IsAborted() {
				return nil, context.Canceled
			}
			conn, dErr := dialer.DialContext(ctx, network, addr)
			if dErr != nil {
				return nil, dErr
			}
			return tracker.Track(conn)
		},
	}

	abort := func() {
		tracker.AbortAll()
		tr.CloseIdleConnections()
	}

	return &http.Client{
		Transport: tr,
		Timeout:   timeout,
	}, abort, nil
}

// BuildDirectClient returns an isolated *http.Client that dials the host physical network
// directly (Proxy: nil). On Android, MihomoVpnService excludes the app package from TUN.
func BuildDirectClient(timeout time.Duration) (*http.Client, func()) {
	if timeout <= 0 {
		timeout = 10 * time.Second
	}
	tlsTimeout := min(timeout, 8*time.Second)
	tracker := newActiveConnTracker()
	dialer := &net.Dialer{
		Timeout:   min(timeout, 8*time.Second),
		KeepAlive: 15 * time.Second,
	}

	tr := &http.Transport{
		Proxy:                 nil,
		DisableKeepAlives:     false,
		ForceAttemptHTTP2:     true,
		MaxIdleConns:          12,
		MaxIdleConnsPerHost:   6,
		IdleConnTimeout:       20 * time.Second,
		TLSHandshakeTimeout:   tlsTimeout,
		ResponseHeaderTimeout: timeout,
		ExpectContinueTimeout: 1 * time.Second,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			if tracker.IsAborted() {
				return nil, context.Canceled
			}
			conn, dErr := dialer.DialContext(ctx, network, addr)
			if dErr != nil {
				return nil, dErr
			}
			return tracker.Track(conn)
		},
	}

	abort := func() {
		tracker.AbortAll()
		tr.CloseIdleConnections()
	}

	return &http.Client{
		Transport: tr,
		Timeout:   timeout,
	}, abort
}

// SafeCloseProxy closes an isolated constant.Proxy with panic recovery.
func SafeCloseProxy(proxy constant.Proxy) {
	if proxy == nil {
		return
	}
	defer func() { _ = recover() }()
	_ = proxy.Close()
}

// SafeCloseProxyAsync closes an isolated constant.Proxy asynchronously to avoid blocking on slow teardown.
func SafeCloseProxyAsync(proxy constant.Proxy) {
	if proxy == nil {
		return
	}
	go SafeCloseProxy(proxy)
}

func dialProxyGuarded(ctx context.Context, proxy constant.Proxy, meta *constant.Metadata, dialCap time.Duration) (net.Conn, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	dialCtx, cancel := context.WithTimeout(ctx, dialCap)
	defer cancel()

	type dialRes struct {
		conn net.Conn
		err  error
	}
	ch := make(chan dialRes, 1)
	go func() {
		var res dialRes
		defer func() {
			if rec := recover(); rec != nil {
				res = dialRes{err: fmt.Errorf("代理拨号异常: %v", rec)}
			}
			select {
			case ch <- res:
			default:
				if res.conn != nil {
					forceCloseConnAsync(res.conn)
				}
			}
		}()
		c, err := proxy.DialContext(dialCtx, meta)
		res = dialRes{conn: c, err: err}
	}()

	select {
	case res := <-ch:
		if res.err != nil {
			if res.conn != nil {
				forceCloseConnAsync(res.conn)
			}
			return nil, res.err
		}
		if res.conn == nil {
			return nil, errors.New("代理返回空连接")
		}
		if err := ctx.Err(); err != nil {
			forceCloseConnAsync(res.conn)
			return nil, err
		}
		return res.conn, nil
	case <-dialCtx.Done():
		return nil, dialCtx.Err()
	}
}

type activeConnTracker struct {
	mu      sync.Mutex
	aborted bool
	conns   map[*trackedConn]struct{}
}

func newActiveConnTracker() *activeConnTracker {
	return &activeConnTracker{
		conns: make(map[*trackedConn]struct{}),
	}
}

func (t *activeConnTracker) IsAborted() bool {
	t.mu.Lock()
	aborted := t.aborted
	t.mu.Unlock()
	return aborted
}

func (t *activeConnTracker) Track(raw net.Conn) (net.Conn, error) {
	t.mu.Lock()
	if t.aborted {
		t.mu.Unlock()
		forceCloseConnAsync(raw)
		return nil, context.Canceled
	}
	tc := &trackedConn{
		Conn:    raw,
		tracker: t,
	}
	t.conns[tc] = struct{}{}
	t.mu.Unlock()
	return tc, nil
}

func (t *activeConnTracker) remove(tc *trackedConn) {
	t.mu.Lock()
	delete(t.conns, tc)
	t.mu.Unlock()
}

func (t *activeConnTracker) AbortAll() {
	t.mu.Lock()
	t.aborted = true
	toClose := make([]*trackedConn, 0, len(t.conns))
	for tc := range t.conns {
		toClose = append(toClose, tc)
	}
	t.conns = make(map[*trackedConn]struct{})
	t.mu.Unlock()

	if len(toClose) == 0 {
		return
	}

	for _, tc := range toClose {
		_ = tc.Conn.SetDeadline(time.Now())
	}

	done := make(chan struct{})
	go func() {
		defer close(done)
		var wg sync.WaitGroup
		for _, tc := range toClose {
			wg.Add(1)
			go func(c *trackedConn) {
				defer wg.Done()
				defer func() { _ = recover() }()
				_ = c.Close()
			}(tc)
		}
		wg.Wait()
	}()

	select {
	case <-done:
	case <-time.After(100 * time.Millisecond):
	}
}

type trackedConn struct {
	net.Conn
	tracker   *activeConnTracker
	closeOnce sync.Once
	closeErr  error
}

func (c *trackedConn) Close() error {
	c.closeOnce.Do(func() {
		if c.tracker != nil {
			c.tracker.remove(c)
		}
		_ = c.Conn.SetDeadline(time.Now())
		c.closeErr = c.Conn.Close()
	})
	return c.closeErr
}

func forceCloseConnAsync(conn net.Conn) {
	if conn == nil {
		return
	}
	go func() {
		defer func() { _ = recover() }()
		_ = conn.SetDeadline(time.Now())
		_ = conn.Close()
	}()
}

func buildTCPMetadata(addr string) (*constant.Metadata, error) {
	host, portStr, err := net.SplitHostPort(addr)
	if err != nil {
		return nil, fmt.Errorf("无效拨号地址 %q: %w", addr, err)
	}
	portNum, err := strconv.ParseUint(portStr, 10, 16)
	if err != nil || portNum == 0 {
		return nil, fmt.Errorf("无效拨号端口 %q", portStr)
	}
	meta := &constant.Metadata{
		NetWork: constant.TCP,
		Type:    constant.INNER,
		DstPort: uint16(portNum),
	}
	if ip, parseErr := netip.ParseAddr(host); parseErr == nil {
		meta.DstIP = ip.Unmap()
	} else {
		meta.Host = host
	}
	return meta, nil
}

func deepCloneMap(src map[string]any) map[string]any {
	if src == nil {
		return nil
	}
	dst := make(map[string]any, len(src))
	for k, v := range src {
		dst[k] = deepCloneValue(v)
	}
	return dst
}

func deepCloneValue(v any) any {
	switch val := v.(type) {
	case map[string]any:
		return deepCloneMap(val)
	case map[any]any:
		dst := make(map[string]any, len(val))
		for k, mv := range val {
			dst[fmt.Sprint(k)] = deepCloneValue(mv)
		}
		return dst
	case []any:
		cp := make([]any, len(val))
		for i := range val {
			cp[i] = deepCloneValue(val[i])
		}
		return cp
	case []string:
		cp := make([]string, len(val))
		copy(cp, val)
		return cp
	case []int:
		cp := make([]int, len(val))
		copy(cp, val)
		return cp
	default:
		return v
	}
}

func sanitizeProxyConfig(m map[string]any) map[string]any {
	if m == nil {
		return nil
	}
	clean := cleanMapRecursive(m)
	if tp, ok := clean["type"].(string); ok {
		norm := strings.ToLower(strings.TrimSpace(tp))
		switch norm {
		case "hy2":
			norm = "hysteria2"
		case "wg":
			norm = "wireguard"
		case "shadowsocks":
			norm = "ss"
		case "shadowsocksr":
			norm = "ssr"
		}
		clean["type"] = norm
	}
	if port, ok := clean["port"]; ok {
		switch p := port.(type) {
		case float64:
			clean["port"] = int(p)
		case int64:
			clean["port"] = int(p)
		case uint64:
			clean["port"] = int(p)
		}
	}
	if dp, ok := clean["dialer-proxy"].(string); ok && strings.TrimSpace(dp) == "" {
		delete(clean, "dialer-proxy")
	}
	return clean
}

func cleanMapRecursive(m map[string]any) map[string]any {
	out := make(map[string]any, len(m))
	for k, v := range m {
		if v == nil {
			continue
		}
		switch val := v.(type) {
		case map[string]any:
			cleaned := cleanMapRecursive(val)
			if len(cleaned) > 0 {
				out[k] = cleaned
			}
		case []any:
			filtered := make([]any, 0, len(val))
			for _, elem := range val {
				if elem == nil {
					continue
				}
				if subMap, ok := elem.(map[string]any); ok {
					filtered = append(filtered, cleanMapRecursive(subMap))
				} else {
					filtered = append(filtered, elem)
				}
			}
			if len(filtered) > 0 {
				out[k] = filtered
			}
		default:
			out[k] = v
		}
	}
	return out
}

func probeHTTPGet(ctx context.Context, client *http.Client, targetURL string, timeout time.Duration, followRedirects bool, maxBytes int64) (*http.Response, string, error) {
	reqCtx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()

	c := &http.Client{
		Transport: client.Transport,
		Timeout:   timeout,
	}
	if !followRedirects {
		c.CheckRedirect = func(*http.Request, []*http.Request) error {
			return http.ErrUseLastResponse
		}
	}

	req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, targetURL, nil)
	if err != nil {
		return nil, "", err
	}
	req.Header.Set("User-Agent", browserUserAgent)
	req.Header.Set("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,*/*;q=0.7")
	req.Header.Set("Accept-Language", "en-US,en;q=0.9")

	resp, err := c.Do(req)
	if err != nil {
		return nil, "", err
	}
	defer func() { _ = resp.Body.Close() }()

	if maxBytes <= 0 {
		maxBytes = maxStreamingBodyBytes
	}
	bodyBytes, err := io.ReadAll(io.LimitReader(resp.Body, maxBytes))
	if err != nil {
		return resp, string(bodyBytes), err
	}
	return resp, string(bodyBytes), nil
}

func round2(v float64) float64 {
	if math.IsNaN(v) || math.IsInf(v, 0) {
		return 0
	}
	return math.Round(v*100) / 100
}

func elapsedMs(start time.Time) float64 {
	return round2(float64(time.Since(start)) / float64(time.Millisecond))
}

func formatRegionZh(region string) string {
	r := strings.ToUpper(strings.TrimSpace(region))
	if r == "" {
		return ""
	}
	if r == "HK/MO/TW" {
		return "港澳台"
	}
	cc := model.NormalizeCountryCode(r)
	if cc == "" {
		return ""
	}
	zh := model.CountryNameZh(cc)
	if zh == "其他地区" {
		return cc
	}
	return zh
}
