package subscription

import (
	"bytes"
	"context"
	"encoding/base64"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/metacubex/mihomo/common/convert"
	"gopkg.in/yaml.v3"

	"mihomoturbo-phone/core/model"
)

const (
	defaultUserAgent     = "clash-verge/v2.2.0 mihomo/1.19"
	defaultFetchTimeout  = 20 * time.Second
	maxSubscriptionBytes = 32 << 20 // 32 MiB
	maxProviderDepth     = 2
)

// Parser fetches, parses, deduplicates, and extracts templates from proxy subscriptions.
type Parser struct {
	httpClient *http.Client
}

// NewParser returns a Parser ready for URL, file, and text subscriptions.
func NewParser() *Parser {
	return &Parser{
		httpClient: &http.Client{
			Timeout: defaultFetchTimeout,
		},
	}
}

// SetHTTPClient overrides the HTTP client (primarily for tests).
func (p *Parser) SetHTTPClient(client *http.Client) {
	if client != nil {
		p.httpClient = client
	}
}

// ParseSource fetches or reads a subscription source, auto-detects Clash/Mihomo YAML
// (including proxy-providers) or Base64/plaintext proxy URIs, and returns normalized ProxyNodes.
func (p *Parser) ParseSource(
	ctx context.Context,
	src model.SubscriptionSource,
	userAgent string,
) ([]model.ProxyNode, []string, error) {
	nodes, _, _, warnings, err := p.ParseSourceWithTemplate(ctx, src, userAgent)
	return nodes, warnings, err
}

// ParseSourceWithTemplate fetches or reads a subscription source once, parsing both its ProxyNodes
// and any Clash/Mihomo YAML proxy-groups/rules template.
func (p *Parser) ParseSourceWithTemplate(
	ctx context.Context,
	src model.SubscriptionSource,
	userAgent string,
) ([]model.ProxyNode, model.SubscriptionTemplate, bool, []string, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	ua := strings.TrimSpace(userAgent)
	if ua == "" {
		ua = strings.TrimSpace(src.UserAgent)
	}
	if ua == "" {
		ua = defaultUserAgent
	}

	rawBytes, baseDir, fetchWarnings, err := p.loadSourceBytes(ctx, src, ua)
	if err != nil {
		return nil, model.SubscriptionTemplate{}, false, fetchWarnings, err
	}

	nodes, parseWarnings, err := p.parsePayload(ctx, rawBytes, baseDir, ua, 0)
	warnings := append(fetchWarnings, parseWarnings...)
	if err != nil {
		return nil, model.SubscriptionTemplate{}, false, warnings, err
	}

	for i := range nodes {
		if nodes[i].SourceID == "" {
			nodes[i].SourceID = src.ID
		}
		if nodes[i].SourceName == "" {
			nodes[i].SourceName = src.Name
		}
	}

	// Extract subscription proxy-group/rules template when raw payload (or base64-decoded payload) is Clash YAML.
	tpl, hasTpl := ParseSubscriptionTemplate(src.ID, src.Name, rawBytes)
	if !hasTpl {
		if decoded, ok := tryDecodeBase64Payload(bytes.TrimSpace(bytes.TrimPrefix(rawBytes, []byte{0xEF, 0xBB, 0xBF}))); ok {
			tpl, hasTpl = ParseSubscriptionTemplate(src.ID, src.Name, decoded)
		}
	}

	return nodes, tpl, hasTpl, warnings, nil
}

func (p *Parser) loadSourceBytes(
	ctx context.Context,
	src model.SubscriptionSource,
	userAgent string,
) ([]byte, string, []string, error) {
	srcType := strings.ToLower(strings.TrimSpace(src.Type))
	if srcType == "" {
		switch {
		case strings.TrimSpace(src.URL) != "":
			srcType = "url"
		case strings.TrimSpace(src.FilePath) != "":
			srcType = "file"
		default:
			srcType = "text"
		}
	}

	switch srcType {
	case "url":
		targetURL := strings.TrimSpace(src.URL)
		if targetURL == "" {
			return nil, "", nil, errors.New("订阅链接不能为空")
		}
		data, err := p.fetchURL(ctx, targetURL, userAgent, nil)
		if err != nil {
			return nil, "", nil, err
		}
		return data, "", nil, nil

	case "file":
		filePath := strings.TrimSpace(src.FilePath)
		if filePath != "" {
			data, err := os.ReadFile(filePath)
			if err == nil {
				return data, filepath.Dir(filePath), nil, nil
			}
			if strings.TrimSpace(src.RawContent) != "" {
				return []byte(src.RawContent), filepath.Dir(filePath), []string{
					fmt.Sprintf("本地文件 %s 读取失败，已回退至缓存内容: %v", filePath, err),
				}, nil
			}
			return nil, "", nil, fmt.Errorf("读取订阅文件 %s 失败: %w", filePath, err)
		}
		if strings.TrimSpace(src.RawContent) != "" {
			return []byte(src.RawContent), "", nil, nil
		}
		return nil, "", nil, errors.New("订阅文件路径和内容均为空")

	case "text":
		if strings.TrimSpace(src.RawContent) == "" {
			return nil, "", nil, errors.New("订阅内容不能为空")
		}
		return []byte(src.RawContent), "", nil, nil

	default:
		return nil, "", nil, fmt.Errorf("不支持的订阅类型: %q", src.Type)
	}
}

func (p *Parser) fetchURL(ctx context.Context, rawURL string, userAgent string, extraHeaders map[string][]string) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return nil, fmt.Errorf("无效的订阅 URL %q: %w", rawURL, err)
	}
	req.Header.Set("User-Agent", userAgent)
	req.Header.Set("Accept", "*/*")
	for k, vals := range extraHeaders {
		if len(vals) == 0 {
			continue
		}
		req.Header.Del(k)
		for _, v := range vals {
			req.Header.Add(k, v)
		}
	}

	client := p.httpClient
	if client == nil {
		client = http.DefaultClient
	}
	resp, err := client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("拉取订阅失败 (%s): %w", rawURL, err)
	}
	defer func() { _ = resp.Body.Close() }()

	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("拉取订阅失败 (%s): HTTP %d", rawURL, resp.StatusCode)
	}
	data, err := io.ReadAll(io.LimitReader(resp.Body, maxSubscriptionBytes+1))
	if err != nil {
		return nil, fmt.Errorf("读取订阅响应失败 (%s): %w", rawURL, err)
	}
	if len(data) > maxSubscriptionBytes {
		return nil, fmt.Errorf("订阅内容超过最大限制 (%d 字节)", maxSubscriptionBytes)
	}
	return data, nil
}

type clashYAMLDoc struct {
	Proxies        []map[string]any              `yaml:"proxies"`
	LegacyProxies  []map[string]any              `yaml:"Proxy"`
	ProxyProviders map[string]proxyProviderEntry `yaml:"proxy-providers"`
}

type proxyProviderEntry struct {
	Type     string                `yaml:"type"`
	URL      string                `yaml:"url"`
	Path     string                `yaml:"path"`
	Header   map[string][]string   `yaml:"header"`
	Override proxyProviderOverride `yaml:"override"`
}

type proxyProviderOverride struct {
	AdditionalPrefix string `yaml:"additional-prefix"`
	AdditionalSuffix string `yaml:"additional-suffix"`
	DialerProxy      string `yaml:"dialer-proxy"`
	UDP              *bool  `yaml:"udp"`
}

func (p *Parser) parsePayload(
	ctx context.Context,
	raw []byte,
	baseDir string,
	userAgent string,
	depth int,
) ([]model.ProxyNode, []string, error) {
	cleaned := bytes.TrimSpace(bytes.TrimPrefix(raw, []byte{0xEF, 0xBB, 0xBF}))
	if len(cleaned) == 0 {
		return nil, nil, errors.New("订阅内容为空")
	}

	// 1) Try Clash/Mihomo YAML directly.
	if nodes, warnings, ok := p.tryParseClashYAML(ctx, cleaned, baseDir, userAgent, depth); ok {
		return nodes, warnings, nil
	}

	// 2) Try Base64 decoding when the payload doesn't already look like plaintext URI lines.
	decoded := cleaned
	if !looksLikeURIList(cleaned) {
		if b, ok := tryDecodeBase64Payload(cleaned); ok {
			decoded = bytes.TrimSpace(bytes.TrimPrefix(b, []byte{0xEF, 0xBB, 0xBF}))
			if nodes, warnings, okYAML := p.tryParseClashYAML(ctx, decoded, baseDir, userAgent, depth); okYAML {
				return nodes, warnings, nil
			}
		}
	}

	// 3) Parse as plaintext / decoded multi-line proxy URI list.
	return p.parseURIList(decoded)
}

func (p *Parser) tryParseClashYAML(
	ctx context.Context,
	data []byte,
	baseDir string,
	userAgent string,
	depth int,
) ([]model.ProxyNode, []string, bool) {
	if !bytes.Contains(data, []byte("proxies:")) &&
		!bytes.Contains(data, []byte("proxy-providers:")) &&
		!bytes.Contains(data, []byte("Proxy:")) {
		if !bytes.HasPrefix(data, []byte("- ")) {
			return nil, nil, false
		}
		var rawList []map[string]any
		if err := yaml.Unmarshal(data, &rawList); err != nil || len(rawList) == 0 {
			return nil, nil, false
		}
		if !looksLikeProxyMap(rawList[0]) {
			return nil, nil, false
		}
		nodes, warnings := buildNodesFromMaps(rawList)
		return nodes, warnings, true
	}

	var doc clashYAMLDoc
	if err := yaml.Unmarshal(data, &doc); err != nil {
		return nil, nil, false
	}

	rawProxies := doc.Proxies
	if len(rawProxies) == 0 && len(doc.LegacyProxies) > 0 {
		rawProxies = doc.LegacyProxies
	}
	if len(rawProxies) == 0 && len(doc.ProxyProviders) == 0 {
		return nil, nil, false
	}

	nodes, warnings := buildNodesFromMaps(rawProxies)

	if len(doc.ProxyProviders) > 0 && depth < maxProviderDepth {
		provNames := make([]string, 0, len(doc.ProxyProviders))
		for name := range doc.ProxyProviders {
			provNames = append(provNames, name)
		}
		sort.Strings(provNames)

		for _, provName := range provNames {
			if ctx.Err() != nil {
				warnings = append(warnings, fmt.Sprintf("proxy-provider %q 展开已取消", provName))
				break
			}
			prov := doc.ProxyProviders[provName]
			provBytes, provBaseDir, err := p.loadProviderBytes(ctx, prov, baseDir, userAgent)
			if err != nil {
				warnings = append(warnings, fmt.Sprintf("proxy-provider %q 加载失败: %v", provName, err))
				continue
			}
			provNodes, provWarn, err := p.parsePayload(ctx, provBytes, provBaseDir, userAgent, depth+1)
			warnings = append(warnings, provWarn...)
			if err != nil {
				warnings = append(warnings, fmt.Sprintf("proxy-provider %q 解析失败: %v", provName, err))
				continue
			}
			for i := range provNodes {
				applyProviderOverride(&provNodes[i], prov.Override)
			}
			nodes = append(nodes, provNodes...)
		}
	}

	return nodes, warnings, true
}

func (p *Parser) loadProviderBytes(
	ctx context.Context,
	prov proxyProviderEntry,
	baseDir string,
	userAgent string,
) ([]byte, string, error) {
	provType := strings.ToLower(strings.TrimSpace(prov.Type))
	switch provType {
	case "http", "":
		if strings.TrimSpace(prov.URL) != "" {
			data, err := p.fetchURL(ctx, strings.TrimSpace(prov.URL), userAgent, prov.Header)
			if err == nil {
				return data, "", nil
			}
			if pPath := resolveProviderPath(prov.Path, baseDir); pPath != "" {
				if localData, rErr := os.ReadFile(pPath); rErr == nil {
					return localData, filepath.Dir(pPath), nil
				}
			}
			return nil, "", err
		}
		if pPath := resolveProviderPath(prov.Path, baseDir); pPath != "" {
			data, err := os.ReadFile(pPath)
			if err != nil {
				return nil, "", err
			}
			return data, filepath.Dir(pPath), nil
		}
		return nil, "", errors.New("provider 缺少 url 和 path")

	case "file":
		pPath := resolveProviderPath(prov.Path, baseDir)
		if pPath == "" {
			return nil, "", errors.New("file provider path 为空")
		}
		data, err := os.ReadFile(pPath)
		if err != nil {
			return nil, "", err
		}
		return data, filepath.Dir(pPath), nil

	default:
		return nil, "", fmt.Errorf("不支持的 provider 类型: %q", prov.Type)
	}
}

func resolveProviderPath(pPath, baseDir string) string {
	pPath = strings.TrimSpace(pPath)
	if pPath == "" {
		return ""
	}
	if filepath.IsAbs(pPath) || baseDir == "" {
		return pPath
	}
	return filepath.Join(baseDir, pPath)
}

func applyProviderOverride(node *model.ProxyNode, ov proxyProviderOverride) {
	if ov.AdditionalPrefix != "" || ov.AdditionalSuffix != "" {
		node.OriginalName = ov.AdditionalPrefix + node.OriginalName + ov.AdditionalSuffix
		node.Name = node.OriginalName
		if node.RawConfig != nil {
			node.RawConfig["name"] = node.Name
		}
		if nc := ExtractCountryFromName(node.OriginalName); nc != "" {
			node.NameCountry = nc
			node.CountryName = model.CountryNameZh(nc)
		}
	}
	if ov.DialerProxy != "" && node.DialerProxy == "" {
		node.DialerProxy = ov.DialerProxy
		if node.RawConfig != nil {
			node.RawConfig["dialer-proxy"] = ov.DialerProxy
		}
	}
	if ov.UDP != nil {
		node.SupportUDP = *ov.UDP
		if node.RawConfig != nil {
			node.RawConfig["udp"] = *ov.UDP
		}
	}
}

func looksLikeProxyMap(m map[string]any) bool {
	if m == nil {
		return false
	}
	_, hasType := m["type"]
	_, hasServer := m["server"]
	return hasType && hasServer
}

func looksLikeURIList(data []byte) bool {
	supportedPrefixes := []string{
		"ss://", "ssr://", "vmess://", "vless://", "trojan://",
		"hysteria://", "hysteria2://", "hy2://", "tuic://",
		"wireguard://", "wg://", "anytls://", "socks://", "socks5://",
		"http://", "https://", "mierus://",
	}
	lines := strings.Split(string(data), "\n")
	for _, rawLine := range lines {
		line := strings.TrimSpace(rawLine)
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, "//") {
			continue
		}
		lower := strings.ToLower(line)
		for _, pref := range supportedPrefixes {
			if strings.HasPrefix(lower, pref) {
				return true
			}
		}
		return false
	}
	return false
}

func tryDecodeBase64Payload(data []byte) ([]byte, bool) {
	compact := make([]byte, 0, len(data))
	for _, b := range data {
		switch b {
		case ' ', '\t', '\r', '\n':
			continue
		default:
			compact = append(compact, b)
		}
	}
	if len(compact) < 8 {
		return nil, false
	}

	s := string(compact)
	unpadded := strings.TrimRight(s, "=")

	encodings := []*base64.Encoding{
		base64.RawStdEncoding,
		base64.StdEncoding,
		base64.RawURLEncoding,
		base64.URLEncoding,
	}
	for _, enc := range encodings {
		candidate := s
		if enc == base64.RawStdEncoding || enc == base64.RawURLEncoding {
			candidate = unpadded
		} else if rem := len(candidate) % 4; rem != 0 {
			candidate += strings.Repeat("=", 4-rem)
		}
		decoded, err := enc.DecodeString(candidate)
		if err != nil || len(decoded) == 0 {
			continue
		}
		if utf8.Valid(decoded) && (bytes.Contains(decoded, []byte("://")) || bytes.Contains(decoded, []byte("proxies:"))) {
			return decoded, true
		}
	}
	return nil, false
}

func (p *Parser) parseURIList(data []byte) ([]model.ProxyNode, []string, error) {
	rawLines := strings.Split(string(data), "\n")
	nodes := make([]model.ProxyNode, 0, len(rawLines))
	var warnings []string
	skippedBad := 0

	for _, rawLine := range rawLines {
		line := strings.TrimSpace(strings.TrimRight(rawLine, "\r"))
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, "//") || strings.HasPrefix(line, ";") {
			continue
		}
		scheme, _, found := strings.Cut(line, "://")
		if !found {
			continue
		}
		scheme = strings.ToLower(strings.TrimSpace(scheme))

		switch scheme {
		case "wireguard", "wg":
			rawMap, err := parseWireGuardURI(line)
			if err != nil {
				skippedBad++
				if len(warnings) < 10 {
					warnings = append(warnings, fmt.Sprintf("跳过无效 wireguard 节点: %v", err))
				}
				continue
			}
			node, err := mapToProxyNode(rawMap)
			if err != nil {
				skippedBad++
				continue
			}
			nodes = append(nodes, node)

		default:
			prepared := normalizeShareURIForMihomo(scheme, line)
			converted, err := convert.ConvertsV2Ray([]byte(prepared))
			if err != nil || len(converted) == 0 {
				skippedBad++
				if len(warnings) < 10 {
					warnings = append(warnings, fmt.Sprintf("跳过无法解析的 %s:// 节点", scheme))
				}
				continue
			}
			for _, m := range converted {
				node, err := mapToProxyNode(m)
				if err != nil {
					skippedBad++
					continue
				}
				nodes = append(nodes, node)
			}
		}
	}

	if skippedBad > 10 {
		warnings = append(warnings, fmt.Sprintf("共跳过 %d 条无法解析的节点 URI", skippedBad))
	}
	if len(nodes) == 0 {
		return nil, warnings, errors.New("未在订阅内容中解析到有效代理节点")
	}
	return nodes, warnings, nil
}

func normalizeShareURIForMihomo(scheme, line string) string {
	switch scheme {
	case "ss":
		rest := line[len("ss://"):]
		fragIdx := strings.IndexByte(rest, '#')
		body := rest
		frag := ""
		if fragIdx >= 0 {
			body = rest[:fragIdx]
			frag = rest[fragIdx:]
		}
		if !strings.Contains(body, "@") && !strings.Contains(body, ":") {
			unpadded := strings.TrimRight(body, "=")
			unpadded = strings.NewReplacer("-", "+", "_", "/").Replace(unpadded)
			return "ss://" + unpadded + frag
		}
	case "vmess":
		rest := strings.TrimSpace(line[len("vmess://"):])
		if !strings.Contains(rest, "@") {
			unpadded := strings.TrimRight(rest, "=")
			unpadded = strings.NewReplacer("-", "+", "_", "/").Replace(unpadded)
			return "vmess://" + unpadded
		}
	}
	return line
}

func parseWireGuardURI(line string) (map[string]any, error) {
	u, err := url.Parse(line)
	if err != nil {
		return nil, err
	}
	server := u.Hostname()
	if server == "" {
		return nil, errors.New("missing server host")
	}
	portStr := u.Port()
	if portStr == "" {
		portStr = "51820"
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("invalid port %q", portStr)
	}

	q := u.Query()
	privKey := u.User.Username()
	if privKey == "" {
		privKey = firstNonEmpty(q.Get("privatekey"), q.Get("private-key"))
	}
	pubKey := firstNonEmpty(q.Get("publickey"), q.Get("public-key"), q.Get("peer_public_key"))
	psk := firstNonEmpty(q.Get("presharedkey"), q.Get("pre-shared-key"), q.Get("psk"))

	name := strings.TrimSpace(u.Fragment)
	if name == "" {
		name = fmt.Sprintf("WireGuard-%s:%d", server, port)
	}

	wg := map[string]any{
		"name":               name,
		"type":               "wireguard",
		"server":             server,
		"port":               port,
		"private-key":        privKey,
		"public-key":         pubKey,
		"udp":                true,
		"remote-dns-resolve": true,
	}
	if psk != "" {
		wg["pre-shared-key"] = psk
	}

	if addrParam := firstNonEmpty(q.Get("address"), q.Get("ip")); addrParam != "" {
		for _, part := range strings.Split(addrParam, ",") {
			part = strings.TrimSpace(part)
			if part == "" {
				continue
			}
			hostIP := part
			if slash := strings.IndexByte(part, '/'); slash > 0 {
				hostIP = part[:slash]
			}
			if strings.Contains(hostIP, ":") {
				wg["ipv6"] = hostIP
			} else {
				wg["ip"] = hostIP
			}
		}
	}
	if mtuStr := q.Get("mtu"); mtuStr != "" {
		if mtu, err := strconv.Atoi(mtuStr); err == nil && mtu > 0 {
			wg["mtu"] = mtu
		}
	}
	if resStr := q.Get("reserved"); resStr != "" {
		var reserved []int
		for _, p := range strings.Split(resStr, ",") {
			if v, err := strconv.Atoi(strings.TrimSpace(p)); err == nil && v >= 0 && v <= 255 {
				reserved = append(reserved, v)
			}
		}
		if len(reserved) == 3 {
			wg["reserved"] = reserved
		}
	}
	return wg, nil
}

func buildNodesFromMaps(rawList []map[string]any) ([]model.ProxyNode, []string) {
	nodes := make([]model.ProxyNode, 0, len(rawList))
	var warnings []string
	for idx, raw := range rawList {
		node, err := mapToProxyNode(raw)
		if err != nil {
			if len(warnings) < 10 {
				warnings = append(warnings, fmt.Sprintf("跳过第 %d 个无效节点: %v", idx+1, err))
			}
			continue
		}
		nodes = append(nodes, node)
	}
	return nodes, warnings
}

func mapToProxyNode(raw map[string]any) (model.ProxyNode, error) {
	if raw == nil {
		return model.ProxyNode{}, errors.New("nil proxy config")
	}
	clean := normalizeMap(raw)

	nodeType := strings.ToLower(strings.TrimSpace(getString(clean, "type")))
	if nodeType == "hy2" {
		nodeType = "hysteria2"
	}
	if nodeType == "" {
		return model.ProxyNode{}, errors.New("missing proxy type")
	}
	clean["type"] = nodeType

	server := strings.TrimSpace(getString(clean, "server"))
	port := parsePort(clean["port"])

	if (server == "" || port <= 0) && nodeType == "wireguard" {
		if peers, ok := clean["peers"].([]any); ok && len(peers) > 0 {
			if p0, ok := peers[0].(map[string]any); ok {
				if server == "" {
					server = strings.TrimSpace(getString(p0, "server"))
				}
				if port <= 0 {
					port = parsePort(p0["port"])
				}
			}
		}
	}

	if server == "" {
		return model.ProxyNode{}, errors.New("missing server")
	}
	if port <= 0 || port > 65535 {
		if nodeType == "hysteria2" && getString(clean, "ports") != "" {
			port = extractFirstPortFromRange(getString(clean, "ports"))
		}
		if port <= 0 || port > 65535 {
			return model.ProxyNode{}, fmt.Errorf("invalid port for server %s", server)
		}
	}
	clean["server"] = server
	clean["port"] = port

	origName := strings.TrimSpace(getString(clean, "name"))
	if origName == "" {
		origName = fmt.Sprintf("%s-%s:%d", nodeType, server, port)
	}
	clean["name"] = origName

	supportUDP := resolveSupportUDP(nodeType, clean)
	dialerProxy := strings.TrimSpace(getString(clean, "dialer-proxy"))
	nameCountry := ExtractCountryFromName(origName)
	countryName := ""
	if nameCountry != "" {
		countryName = model.CountryNameZh(nameCountry)
	}

	return model.ProxyNode{
		Name:         origName,
		OriginalName: origName,
		Type:         nodeType,
		Server:       server,
		Port:         port,
		SupportUDP:   supportUDP,
		DialerProxy:  dialerProxy,
		NameCountry:  nameCountry,
		CountryName:  countryName,
		RawConfig:    clean,
	}, nil
}

func resolveSupportUDP(nodeType string, clean map[string]any) bool {
	if rawUDP, exists := clean["udp"]; exists && rawUDP != nil {
		switch v := rawUDP.(type) {
		case bool:
			return v
		case string:
			if b, err := strconv.ParseBool(strings.TrimSpace(v)); err == nil {
				return b
			}
		case int:
			return v != 0
		}
	}
	switch nodeType {
	case "hysteria", "hysteria2", "tuic", "wireguard", "anytls", "mieru":
		return true
	default:
		return false
	}
}

func extractFirstPortFromRange(s string) int {
	for _, seg := range strings.Split(s, ",") {
		seg = strings.TrimSpace(seg)
		if seg == "" {
			continue
		}
		if dash := strings.IndexByte(seg, '-'); dash > 0 {
			seg = seg[:dash]
		}
		if p, err := strconv.Atoi(strings.TrimSpace(seg)); err == nil && p > 0 && p <= 65535 {
			return p
		}
	}
	return 0
}

// ParseSubscriptionTemplate parses Clash/Mihomo YAML proxy-groups and rules from rawYAML.
// Non-YAML payloads (Base64 blobs or plaintext URI lists) return ok=false safely.
func ParseSubscriptionTemplate(sourceID, sourceName string, rawYAML []byte) (model.SubscriptionTemplate, bool) {
	cleaned := bytes.TrimSpace(bytes.TrimPrefix(rawYAML, []byte{0xEF, 0xBB, 0xBF}))
	if len(cleaned) == 0 {
		return model.SubscriptionTemplate{}, false
	}

	var doc map[string]any
	if err := yaml.Unmarshal(cleaned, &doc); err != nil || len(doc) == 0 {
		return model.SubscriptionTemplate{}, false
	}

	rawGroupsVal, hasGroups := doc["proxy-groups"]
	if !hasGroups || rawGroupsVal == nil {
		return model.SubscriptionTemplate{}, false
	}
	rawGroups, ok := rawGroupsVal.([]any)
	if !ok || len(rawGroups) == 0 {
		return model.SubscriptionTemplate{}, false
	}

	groups := make([]model.SubscriptionProxyGroup, 0, len(rawGroups))
	seen := make(map[string]struct{}, len(rawGroups))
	for _, elem := range rawGroups {
		gm := asStringMap(elem)
		if len(gm) == 0 {
			continue
		}
		name := strings.TrimSpace(anyToString(gm["name"]))
		if name == "" {
			continue
		}
		if _, dup := seen[name]; dup {
			continue
		}
		seen[name] = struct{}{}

		groups = append(groups, model.SubscriptionProxyGroup{
			Name:                name,
			Type:                normalizeSubscriptionGroupType(anyToString(gm["type"])),
			Proxies:             anyToStringSlice(gm["proxies"]),
			Use:                 anyToStringSlice(gm["use"]),
			Filter:              strings.TrimSpace(anyToString(gm["filter"])),
			ExcludeFilter:       strings.TrimSpace(anyToString(gm["exclude-filter"])),
			IncludeAll:          anyToBool(gm["include-all"]),
			IncludeAllProxies:   anyToBool(gm["include-all-proxies"]),
			IncludeAllProviders: anyToBool(gm["include-all-providers"]),
			URL:                 strings.TrimSpace(anyToString(gm["url"])),
			Interval:            anyToNonNegInt(gm["interval"]),
			Tolerance:           anyToNonNegInt(gm["tolerance"]),
			Strategy:            strings.ToLower(strings.TrimSpace(anyToString(gm["strategy"]))),
			Hidden:              anyToBool(gm["hidden"]),
		})
	}
	if len(groups) == 0 {
		return model.SubscriptionTemplate{}, false
	}

	rules := make([]string, 0)
	if rawRulesVal, hasRules := doc["rules"]; hasRules && rawRulesVal != nil {
		for _, r := range anyToStringSlice(rawRulesVal) {
			if r != "" && !strings.HasPrefix(r, "#") {
				rules = append(rules, r)
			}
		}
	}

	return model.SubscriptionTemplate{
		SourceID:    strings.TrimSpace(sourceID),
		SourceName:  strings.TrimSpace(sourceName),
		ProxyGroups: groups,
		Rules:       rules,
		UpdatedAt:   time.Now().Format(time.RFC3339),
	}, true
}

func normalizeSubscriptionGroupType(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "url-test", "urltest":
		return "url-test"
	case "fallback":
		return "fallback"
	case "load-balance", "loadbalance":
		return "load-balance"
	default:
		return "select"
	}
}

func normalizeMap(in map[string]any) map[string]any {
	out := make(map[string]any, len(in))
	for k, v := range in {
		out[k] = normalizeValue(v)
	}
	return out
}

func normalizeValue(v any) any {
	switch tv := v.(type) {
	case map[string]any:
		return normalizeMap(tv)
	case map[any]any:
		m := make(map[string]any, len(tv))
		for k, val := range tv {
			m[fmt.Sprint(k)] = normalizeValue(val)
		}
		return m
	case []any:
		s := make([]any, len(tv))
		for i, item := range tv {
			s[i] = normalizeValue(item)
		}
		return s
	default:
		return v
	}
}

func getString(m map[string]any, key string) string {
	v, ok := m[key]
	if !ok || v == nil {
		return ""
	}
	switch tv := v.(type) {
	case string:
		return tv
	case fmt.Stringer:
		return tv.String()
	default:
		return fmt.Sprint(tv)
	}
}

func parsePort(v any) int {
	if v == nil {
		return 0
	}
	switch tv := v.(type) {
	case int:
		return tv
	case int64:
		return int(tv)
	case uint64:
		return int(tv)
	case uint:
		return int(tv)
	case float64:
		return int(tv)
	case string:
		s := strings.TrimSpace(tv)
		if p, err := strconv.Atoi(s); err == nil {
			return p
		}
		return extractFirstPortFromRange(s)
	default:
		p, _ := strconv.Atoi(strings.TrimSpace(fmt.Sprint(tv)))
		return p
	}
}

func firstNonEmpty(vals ...string) string {
	for _, v := range vals {
		if strings.TrimSpace(v) != "" {
			return strings.TrimSpace(v)
		}
	}
	return ""
}

func sanitizeDisplayName(s string) string {
	return strings.TrimSpace(strings.Map(func(r rune) rune {
		if unicode.IsControl(r) {
			return -1
		}
		return r
	}, s))
}

func anyToString(v any) string {
	if v == nil {
		return ""
	}
	switch s := v.(type) {
	case string:
		return s
	case int:
		return strconv.Itoa(s)
	case int64:
		return strconv.FormatInt(s, 10)
	case uint64:
		return strconv.FormatUint(s, 10)
	case float64:
		return strconv.FormatFloat(s, 'f', -1, 64)
	case bool:
		return strconv.FormatBool(s)
	default:
		return fmt.Sprint(v)
	}
}

func anyToStringSlice(v any) []string {
	if v == nil {
		return nil
	}
	switch arr := v.(type) {
	case []string:
		out := make([]string, 0, len(arr))
		for _, item := range arr {
			if s := strings.TrimSpace(item); s != "" {
				out = append(out, s)
			}
		}
		return out
	case []any:
		out := make([]string, 0, len(arr))
		for _, elem := range arr {
			if elem == nil {
				continue
			}
			if s := strings.TrimSpace(anyToString(elem)); s != "" {
				out = append(out, s)
			}
		}
		return out
	case string:
		if s := strings.TrimSpace(arr); s != "" {
			return []string{s}
		}
		return nil
	default:
		return nil
	}
}

func anyToBool(v any) bool {
	if v == nil {
		return false
	}
	switch b := v.(type) {
	case bool:
		return b
	case string:
		parsed, err := strconv.ParseBool(strings.TrimSpace(b))
		return err == nil && parsed
	case int:
		return b != 0
	default:
		return false
	}
}

func anyToNonNegInt(v any) int {
	if v == nil {
		return 0
	}
	switch n := v.(type) {
	case int:
		if n > 0 {
			return n
		}
	case int64:
		if n > 0 {
			return int(n)
		}
	case uint64:
		if n > 0 {
			return int(n)
		}
	case float64:
		if n > 0 {
			return int(n)
		}
	case string:
		if parsed, err := strconv.Atoi(strings.TrimSpace(n)); err == nil && parsed > 0 {
			return parsed
		}
	}
	return 0
}
