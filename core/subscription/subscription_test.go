package subscription

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"io"
	"net/http"
	"strings"
	"testing"
	"unicode"

	"mihomoturbo-phone/core/model"
)

type roundTripFunc func(*http.Request) (*http.Response, error)

func (f roundTripFunc) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func TestCleanNodeDisplayNameAndCountryExtraction(t *testing.T) {
	cases := []struct {
		raw      string
		wantCC   string
		wantName string
	}{
		{"🇭🇰 香港 IPLC 01", "HK", "香港 IPLC 01"},
		{"🇺🇸 US-LosAngeles-02", "US", "US-LosAngeles-02"},
		{"🇯🇵 Tokyo-BGP-01", "JP", "Tokyo-BGP-01"},
		{"🇸🇬 新加坡专线 03", "SG", "新加坡专线 03"},
		{"🇹🇼 台湾原生 01", "TW", "台湾原生 01"},
		{"🇰🇷 首尔高速", "KR", "首尔高速"},
		{"🇩🇪 Frankfurt-01", "DE", "Frankfurt-01"},
	}

	for _, tc := range cases {
		cleaned := CleanNodeDisplayName(tc.raw)
		if cleaned != tc.wantName {
			t.Errorf("CleanNodeDisplayName(%q) = %q, want %q", tc.raw, cleaned, tc.wantName)
		}
		for _, r := range cleaned {
			if r >= 0x1F000 || unicode.Is(unicode.So, r) {
				t.Errorf("CleanNodeDisplayName(%q) = %q still contains emoji/symbol", tc.raw, cleaned)
			}
		}
		if gotCC := ExtractCountryFromName(tc.raw); gotCC != tc.wantCC {
			t.Errorf("ExtractCountryFromName(%q) = %q, want %q", tc.raw, gotCC, tc.wantCC)
		}
	}
}

func TestParseClashYAMLWithTemplateAndDedup(t *testing.T) {
	yamlSub := `
proxies:
  - name: "🇭🇰 香港 01"
    type: ss
    server: hk1.example.com
    port: 443
    cipher: aes-256-gcm
    password: secret-password-1
    udp: true
  - name: "香港 01 重复"
    type: ss
    server: hk1.example.com
    port: 443
    cipher: aes-256-gcm
    password: secret-password-1
    udp: true
  - name: "🇭🇰 香港 01"
    type: trojan
    server: hk2.example.com
    port: 443
    password: trojan-password-2
    sni: hk2.example.com
  - name: "🇺🇸 美国 01"
    type: vless
    server: us1.example.com
    port: 443
    uuid: 11111111-1111-1111-1111-111111111111
    tls: true
    servername: us1.example.com
    network: tcp
proxy-groups:
  - name: "🚀 节点选择"
    type: select
    proxies:
      - "🇭🇰 香港 01"
      - "🇺🇸 美国 01"
  - name: "💬 AI 服务"
    type: select
    proxies:
      - "🇺🇸 美国 01"
rules:
  - DOMAIN-SUFFIX,openai.com,💬 AI 服务
  - GEOIP,CN,DIRECT
  - MATCH,🚀 节点选择
`

	p := NewParser()
	src := model.SubscriptionSource{
		ID:         "sub-yaml",
		Name:       "测试 YAML",
		Type:       "text",
		RawContent: yamlSub,
		Enabled:    true,
	}

	nodes, tpl, hasTpl, _, err := p.ParseSourceWithTemplate(context.Background(), src, "")
	if err != nil {
		t.Fatalf("ParseSourceWithTemplate failed: %v", err)
	}
	if len(nodes) != 4 {
		t.Fatalf("expected 4 raw nodes, got %d", len(nodes))
	}
	if !hasTpl || len(tpl.ProxyGroups) != 2 || len(tpl.Rules) != 3 {
		t.Fatalf("expected template with 2 groups & 3 rules, got hasTpl=%v groups=%d rules=%d", hasTpl, len(tpl.ProxyGroups), len(tpl.Rules))
	}

	unique, rawCnt, removedCnt := p.Deduplicate(nodes)
	if rawCnt != 4 || len(unique) != 3 || removedCnt != 1 {
		t.Fatalf("expected dedup 4 -> 3 (removed 1), got raw=%d unique=%d removed=%d", rawCnt, len(unique), removedCnt)
	}

	// Verify same-name distinct nodes get #2 disambiguation and zero flag emojis remain in Name
	names := map[string]bool{}
	for _, n := range unique {
		names[n.Name] = true
		if n.NameCountry == "" {
			t.Errorf("expected extracted country for node %q", n.Name)
		}
		for _, r := range n.Name {
			if r >= 0x1F000 || unicode.Is(unicode.So, r) {
				t.Errorf("deduplicated node.Name %q still contains emoji/symbol", n.Name)
			}
		}
	}
	if len(names) != 3 {
		t.Fatalf("expected 3 unique disambiguated names, got %#v", names)
	}
}

func TestParseBase64MultiProtocolURIsAndURLFetch(t *testing.T) {
	vmessJSON, _ := json.Marshal(map[string]any{
		"v":    "2",
		"ps":   "🇯🇵 日本 VMess",
		"add":  "jp.example.com",
		"port": "443",
		"id":   "22222222-2222-2222-2222-222222222222",
		"aid":  "0",
		"net":  "ws",
		"path": "/ws",
		"tls":  "tls",
		"sni":  "jp.example.com",
	})
	vmessURI := "vmess://" + base64.StdEncoding.EncodeToString(vmessJSON)
	ssUserInfo := base64.StdEncoding.EncodeToString([]byte("aes-128-gcm:pass123"))
	ssURI := "ss://" + ssUserInfo + "@sg.example.com:8388#" + "新加坡SS"
	vlessURI := "vless://33333333-3333-3333-3333-333333333333@us.example.com:443?encryption=none&security=tls&sni=us.example.com&type=tcp#美国VLESS"
	trojanURI := "trojan://mypass@hk.example.com:443?sni=hk.example.com#香港Trojan"
	hy2URI := "hysteria2://hy2pass@kr.example.com:443?sni=kr.example.com#韩国HY2"
	tuicURI := "tuic://44444444-4444-4444-4444-444444444444:tuicpass@tw.example.com:443?sni=tw.example.com&congestion_control=bbr#台湾TUIC"
	anytlsURI := "anytls://anypass@de.example.com:443?sni=de.example.com#德国AnyTLS"
	wgURI := "wireguard://YWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWE=@wg.example.com:51820?publickey=YmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmI=&address=10.0.0.2/32#美国WG"

	rawLines := strings.Join([]string{vmessURI, ssURI, vlessURI, trojanURI, hy2URI, tuicURI, anytlsURI, wgURI}, "\n")
	encodedSub := base64.StdEncoding.EncodeToString([]byte(rawLines))

	p := NewParser()
	p.SetHTTPClient(&http.Client{
		Transport: roundTripFunc(func(r *http.Request) (*http.Response, error) {
			return &http.Response{
				StatusCode: http.StatusOK,
				Body:       io.NopCloser(bytes.NewReader([]byte(encodedSub))),
				Header:     make(http.Header),
			}, nil
		}),
	})
	src := model.SubscriptionSource{
		ID:      "sub-url",
		Name:    "URL Base64",
		Type:    "url",
		URL:     "https://mock.sub.local/base64",
		Enabled: true,
	}

	nodes, _, hasTpl, _, err := p.ParseSourceWithTemplate(context.Background(), src, "")
	if err != nil {
		t.Fatalf("URL ParseSourceWithTemplate failed: %v", err)
	}
	if hasTpl {
		t.Fatalf("expected hasTpl=false for plain URI subscription")
	}
	if len(nodes) < 7 {
		t.Fatalf("expected at least 7 parsed multi-protocol URI nodes, got %d", len(nodes))
	}

	protoSeen := map[string]bool{}
	for _, n := range nodes {
		protoSeen[strings.ToLower(n.Type)] = true
	}
	for _, required := range []string{"vmess", "ss", "vless", "trojan", "hysteria2", "tuic", "wireguard"} {
		if !protoSeen[required] {
			t.Errorf("missing expected protocol %q in parsed set: %#v", required, protoSeen)
		}
	}
}

func TestFilterAndSortItems(t *testing.T) {
	items := []model.ProxyItemView{
		{Name: "🇺🇸 US-02", CountryCode: "US", CountryName: "美国", Type: "vless", ShortProtocol: "VLESS", DelayMs: 180, Alive: true, RealPeakDownloadMbps: 40},
		{Name: "🇭🇰 HK-01", CountryCode: "HK", CountryName: "香港", Type: "ss", ShortProtocol: "SS", DelayMs: 35, Alive: true, RealPeakDownloadMbps: 220},
		{Name: "🇯🇵 JP-01", CountryCode: "JP", CountryName: "日本", Type: "trojan", ShortProtocol: "TROJAN", DelayMs: -1, Alive: false, RealPeakDownloadMbps: 120},
	}

	bySpeed := FilterAndSortItems(items, "", SortSpeed)
	if bySpeed[0].Name != "🇭🇰 HK-01" || bySpeed[1].Name != "🇯🇵 JP-01" {
		t.Fatalf("speed sort failed: %+v", bySpeed)
	}

	byDelay := FilterAndSortItems(items, "", SortDelay)
	if byDelay[0].Name != "🇭🇰 HK-01" || byDelay[1].Name != "🇺🇸 US-02" || byDelay[2].Name != "🇯🇵 JP-01" {
		t.Fatalf("delay sort failed: %+v", byDelay)
	}

	filtered := FilterAndSortItems(items, "香港", "default")
	if len(filtered) != 1 || filtered[0].CountryCode != "HK" {
		t.Fatalf("search filter failed: %+v", filtered)
	}

	if ShortProtocol("hysteria2", "direct") != "HY2" || ShortProtocol("shadowsocks", "direct") != "SS" {
		t.Fatalf("unexpected ShortProtocol output")
	}
}
