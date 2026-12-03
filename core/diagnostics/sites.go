package diagnostics

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"strconv"
	"strings"
	"time"
	"unicode"

	"mihomoturbo-phone/core/model"
)

const (
	maxSiteWorkers    = 8
	defaultSiteMaxSec = 6
)

// PresetSiteDef describes one built-in website tested by RunSiteMatrix.
type PresetSiteDef struct {
	ID            string
	Name          string
	Category      string // "domestic", "overseas", "social_dev", "ai", "streaming"
	Host          string
	Port          uint16
	URL           string
	ExpectedRoute string // "direct", "proxy", "any"
}

var presetSiteDefs = []PresetSiteDef{
	// Domestic direct (4)
	{ID: "baidu", Name: "百度", Category: "domestic", Host: "www.baidu.com", Port: 443, URL: "https://www.baidu.com/", ExpectedRoute: "direct"},
	{ID: "weixin", Name: "微信", Category: "domestic", Host: "weixin.qq.com", Port: 443, URL: "https://weixin.qq.com/", ExpectedRoute: "direct"},
	{ID: "taobao", Name: "淘宝", Category: "domestic", Host: "www.taobao.com", Port: 443, URL: "https://www.taobao.com/", ExpectedRoute: "direct"},
	{ID: "bilibili", Name: "哔哩哔哩", Category: "domestic", Host: "www.bilibili.com", Port: 443, URL: "https://www.bilibili.com/", ExpectedRoute: "direct"},

	// Overseas general (4)
	{ID: "google", Name: "Google", Category: "overseas", Host: "www.google.com", Port: 443, URL: "https://www.google.com/generate_204", ExpectedRoute: "proxy"},
	{ID: "cloudflare", Name: "Cloudflare", Category: "overseas", Host: "www.cloudflare.com", Port: 443, URL: "https://www.cloudflare.com/cdn-cgi/trace", ExpectedRoute: "proxy"},
	{ID: "wikipedia", Name: "Wikipedia", Category: "overseas", Host: "www.wikipedia.org", Port: 443, URL: "https://www.wikipedia.org/", ExpectedRoute: "proxy"},
	{ID: "apple", Name: "Apple", Category: "overseas", Host: "captive.apple.com", Port: 443, URL: "https://captive.apple.com/hotspot-detect.html", ExpectedRoute: "any"},

	// Social & Dev (5)
	{ID: "github", Name: "GitHub", Category: "social_dev", Host: "github.com", Port: 443, URL: "https://github.com/robots.txt", ExpectedRoute: "proxy"},
	{ID: "youtube", Name: "YouTube", Category: "social_dev", Host: "www.youtube.com", Port: 443, URL: "https://www.youtube.com/generate_204", ExpectedRoute: "proxy"},
	{ID: "x", Name: "X (Twitter)", Category: "social_dev", Host: "x.com", Port: 443, URL: "https://x.com/", ExpectedRoute: "proxy"},
	{ID: "telegram", Name: "Telegram", Category: "social_dev", Host: "telegram.org", Port: 443, URL: "https://telegram.org/", ExpectedRoute: "proxy"},
	{ID: "reddit", Name: "Reddit", Category: "social_dev", Host: "www.reddit.com", Port: 443, URL: "https://www.reddit.com/", ExpectedRoute: "proxy"},

	// AI services (3)
	{ID: "chatgpt", Name: "ChatGPT", Category: "ai", Host: "chatgpt.com", Port: 443, URL: "https://chatgpt.com/cdn-cgi/trace", ExpectedRoute: "proxy"},
	{ID: "claude", Name: "Claude", Category: "ai", Host: "claude.ai", Port: 443, URL: "https://claude.ai/cdn-cgi/trace", ExpectedRoute: "proxy"},
	{ID: "gemini", Name: "Gemini", Category: "ai", Host: "gemini.google.com", Port: 443, URL: "https://gemini.google.com/app", ExpectedRoute: "proxy"},

	// Streaming services (4)
	{ID: "netflix", Name: "Netflix", Category: "streaming", Host: "www.netflix.com", Port: 443, URL: "https://www.netflix.com/", ExpectedRoute: "proxy"},
	{ID: "disneyplus", Name: "Disney+", Category: "streaming", Host: "www.disneyplus.com", Port: 443, URL: "https://www.disneyplus.com/", ExpectedRoute: "proxy"},
	{ID: "tiktok", Name: "TikTok", Category: "streaming", Host: "www.tiktok.com", Port: 443, URL: "https://www.tiktok.com/", ExpectedRoute: "proxy"},
	{ID: "spotify", Name: "Spotify", Category: "streaming", Host: "www.spotify.com", Port: 443, URL: "https://www.spotify.com/", ExpectedRoute: "proxy"},
}

// PresetSites returns a defensive copy of the 20 preset website definitions.
func PresetSites() []PresetSiteDef {
	out := make([]PresetSiteDef, len(presetSiteDefs))
	copy(out, presetSiteDefs)
	return out
}

// NormalizeCustomSiteInput parses and validates a user-provided domain, IP, host:port,
// IPv6 literal, or full HTTP/HTTPS URL into canonical (host, port, testURL).
func NormalizeCustomSiteInput(raw string) (host string, port uint16, testURL string, err error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return "", 0, "", errors.New("请输入要测试的域名、IP 或网址")
	}
	for _, r := range trimmed {
		if unicode.IsSpace(r) || unicode.IsControl(r) {
			return "", 0, "", errors.New("输入包含非法空白或控制字符，请检查域名或网址格式")
		}
	}

	candidate := trimmed
	hasScheme := strings.Contains(candidate, "://")
	if !hasScheme {
		// Reject unexpected scheme prefixes such as "ftp:foo" or "javascript:alert(1)"
		// while still permitting bare IPv6 addresses (e.g. "2606:4700::1") and host:port.
		if ip, ipErr := netip.ParseAddr(candidate); ipErr == nil {
			unmapped := ip.Unmap()
			if unmapped.Is6() {
				candidate = "https://[" + unmapped.String() + "]/"
			} else {
				candidate = "https://" + unmapped.String() + "/"
			}
		} else {
			scheme := "https"
			// If explicit ":80" (without scheme), default to http.
			hostPortPart := candidate
			if slash := strings.IndexAny(hostPortPart, "/?#"); slash >= 0 {
				hostPortPart = hostPortPart[:slash]
			}
			if _, pStr, splitErr := net.SplitHostPort(hostPortPart); splitErr == nil && pStr == "80" {
				scheme = "http"
			}
			candidate = scheme + "://" + candidate
		}
	}

	u, parseErr := url.Parse(candidate)
	if parseErr != nil {
		return "", 0, "", fmt.Errorf("网址格式无效: %w", parseErr)
	}

	scheme := strings.ToLower(strings.TrimSpace(u.Scheme))
	if scheme != "http" && scheme != "https" {
		return "", 0, "", fmt.Errorf("仅支持 http 或 https 协议，不支持 %q", u.Scheme)
	}

	rawHost := strings.TrimSpace(u.Hostname())
	rawHost = strings.TrimSuffix(rawHost, ".")
	if rawHost == "" {
		return "", 0, "", errors.New("未识别到有效的主机名或 IP 地址")
	}

	if ip, ipErr := netip.ParseAddr(rawHost); ipErr == nil {
		host = ip.Unmap().String()
	} else {
		lowerHost := strings.ToLower(rawHost)
		if !isValidHostname(lowerHost) {
			return "", 0, "", fmt.Errorf("无效的主机名: %q", rawHost)
		}
		host = lowerHost
	}

	if pStr := strings.TrimSpace(u.Port()); pStr != "" {
		pNum, pErr := strconv.ParseUint(pStr, 10, 16)
		if pErr != nil || pNum == 0 || pNum > 65535 {
			return "", 0, "", fmt.Errorf("端口号无效: %q", pStr)
		}
		port = uint16(pNum)
	} else if scheme == "http" {
		port = 80
	} else {
		port = 443
	}

	if u.Path == "" {
		u.Path = "/"
	}
	u.Scheme = scheme
	u.Fragment = ""
	testURL = u.String()
	return host, port, testURL, nil
}

func isValidHostname(host string) bool {
	if len(host) == 0 || len(host) > 253 {
		return false
	}
	labels := strings.Split(host, ".")
	for _, lbl := range labels {
		if len(lbl) == 0 || len(lbl) > 63 {
			return false
		}
		if lbl[0] == '-' || lbl[len(lbl)-1] == '-' {
			return false
		}
		for i := 0; i < len(lbl); i++ {
			c := lbl[i]
			ok := (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_'
			if !ok {
				return false
			}
		}
	}
	return true
}

func (r *Runner) probeSiteItem(
	ctx context.Context,
	client *http.Client,
	def PresetSiteDef,
	fetchURL string,
	timeout time.Duration,
	routeInfo model.RouteMatchInfo,
	targetKind string,
	proxyRunning bool,
	proxyMode string,
) model.SiteRouteItem {
	if routeInfo.Chains == nil {
		routeInfo.Chains = []string{}
	}

	item := model.SiteRouteItem{
		ID:            def.ID,
		Name:          def.Name,
		Category:      def.Category,
		Host:          def.Host,
		URL:           def.URL,
		ExpectedRoute: def.ExpectedRoute,
		Route:         routeInfo,
	}

	evaluateSiteRouteHealth(&item, targetKind, proxyRunning, proxyMode)

	if client == nil {
		item.Error = "探测通道未就绪"
		return item
	}

	siteTimeout := min(timeout, defaultSiteMaxSec*time.Second)
	if siteTimeout <= 0 {
		siteTimeout = defaultSiteMaxSec * time.Second
	}

	start := time.Now()
	resp, _, err := probeHTTPGet(ctx, client, fetchURL, siteTimeout, false, maxSiteBodyBytes)
	item.LatencyMs = elapsedMs(start)
	if err != nil {
		item.Reachable = false
		item.Error = compactNetError(err)
		return item
	}

	item.StatusCode = resp.StatusCode
	if resp.StatusCode >= 200 && resp.StatusCode < 500 {
		item.Reachable = true
	} else {
		item.Reachable = false
		item.Error = fmt.Sprintf("HTTP %d", resp.StatusCode)
	}
	return item
}

func evaluateSiteRouteHealth(item *model.SiteRouteItem, targetKind string, proxyRunning bool, proxyMode string) {
	if item == nil {
		return
	}
	switch targetKind {
	case "direct":
		item.RouteHealth = "info"
		item.RouteNote = "本机物理直连"
		return
	case "node":
		item.RouteHealth = "info"
		item.RouteNote = "指定节点隔离通道"
		return
	}

	if !proxyRunning {
		item.RouteHealth = "warn"
		item.RouteNote = "代理内核未运行"
		return
	}

	action := strings.ToLower(strings.TrimSpace(item.Route.Action))
	mode := strings.ToLower(strings.TrimSpace(proxyMode))
	if mode == "" {
		mode = strings.ToLower(strings.TrimSpace(item.Route.Mode))
	}

	if action == "reject" {
		item.RouteHealth = "warn"
		item.RouteNote = "命中拦截规则 (REJECT)"
		return
	}

	switch mode {
	case "global":
		if item.ExpectedRoute == "direct" && action == "proxy" {
			item.RouteHealth = "info"
			item.RouteNote = "全局模式走代理"
		} else if action == "direct" {
			item.RouteHealth = "info"
			item.RouteNote = "全局模式直连"
		} else {
			item.RouteHealth = "normal"
			item.RouteNote = "全局代理访问"
		}

	case "direct":
		if item.ExpectedRoute == "proxy" {
			item.RouteHealth = "warn"
			item.RouteNote = "当前处于直连模式"
		} else {
			item.RouteHealth = "info"
			item.RouteNote = "直连模式访问"
		}

	default: // "rule"
		switch item.ExpectedRoute {
		case "direct":
			if action == "proxy" {
				item.RouteHealth = "warn"
				item.RouteNote = "提醒：国内站点走代理"
			} else {
				item.RouteHealth = "normal"
				item.RouteNote = "国内直连正常"
			}
		case "proxy":
			if action == "direct" {
				item.RouteHealth = "warn"
				item.RouteNote = "提醒：海外未走代理"
			} else {
				item.RouteHealth = "normal"
				item.RouteNote = "海外代理分流正常"
			}
		default: // "any"
			item.RouteHealth = "info"
			if action == "direct" {
				item.RouteNote = "规则匹配直连"
			} else {
				item.RouteNote = "规则匹配代理"
			}
		}
	}
}

func compactNetError(err error) string {
	if err == nil {
		return ""
	}
	msg := strings.TrimSpace(err.Error())
	lower := strings.ToLower(msg)
	switch {
	case errors.Is(err, context.DeadlineExceeded) || strings.Contains(lower, "client.timeout") || strings.Contains(lower, "context deadline exceeded"):
		return "请求超时"
	case errors.Is(err, context.Canceled) || strings.Contains(lower, "context canceled"):
		return "检测已取消"
	case strings.Contains(lower, "connection refused"):
		return "连接被拒绝"
	case strings.Contains(lower, "no such host"):
		return "域名解析失败"
	case strings.Contains(lower, "eof"):
		return "对端提前断开连接 (EOF)"
	default:
		if len(msg) > 160 {
			return msg[:160]
		}
		return msg
	}
}
