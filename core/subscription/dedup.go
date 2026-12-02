package subscription

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"strings"

	"mihomoturbo-phone/core/model"
)

// Deduplicate performs exact node deduplication by canonical SHA-256 protocol+server+port+credential
// fingerprint, disambiguates duplicate names (#2, #3), strips control characters, and enriches
// concise Chinese region labels without blocking on external DNS lookups.
func (p *Parser) Deduplicate(nodes []model.ProxyNode) (uniqueNodes []model.ProxyNode, rawCount int, removedCount int) {
	rawCount = len(nodes)
	if rawCount == 0 {
		return []model.ProxyNode{}, 0, 0
	}

	seenFP := make(map[string]struct{}, rawCount)
	usedNames := make(map[string]bool, rawCount)
	uniqueNodes = make([]model.ProxyNode, 0, rawCount)

	for _, srcNode := range nodes {
		node := cloneProxyNode(srcNode)
		if node.Type == "" && node.RawConfig != nil {
			node.Type = strings.ToLower(strings.TrimSpace(getString(node.RawConfig, "type")))
		}
		if node.Server == "" && node.RawConfig != nil {
			node.Server = strings.TrimSpace(getString(node.RawConfig, "server"))
		}
		if node.Port <= 0 && node.RawConfig != nil {
			node.Port = parsePort(node.RawConfig["port"])
		}
		if node.OriginalName == "" {
			node.OriginalName = sanitizeDisplayName(node.Name)
		}
		if node.OriginalName == "" {
			node.OriginalName = fmt.Sprintf("%s-%s:%d", node.Type, node.Server, node.Port)
		}
		if node.Name == "" {
			node.Name = node.OriginalName
		}
		if node.NameCountry == "" {
			node.NameCountry = ExtractCountryFromName(node.OriginalName)
		}
		if node.NameCountry != "" && node.CountryName == "" {
			node.CountryName = model.CountryNameZh(node.NameCountry)
		}

		fp := computeNodeFingerprint(node)
		if _, dup := seenFP[fp]; dup {
			continue
		}
		seenFP[fp] = struct{}{}

		node.Fingerprint = fp
		node.ID = "node-" + fp[:16]

		baseName := CleanNodeDisplayName(sanitizeDisplayName(node.Name))
		if baseName == "" {
			if node.CountryName != "" {
				baseName = fmt.Sprintf("%s %s:%d", node.CountryName, node.Server, node.Port)
			} else {
				baseName = fmt.Sprintf("%s-%s:%d", node.Type, node.Server, node.Port)
			}
		}
		finalName := baseName
		if usedNames[finalName] {
			for suffix := 2; ; suffix++ {
				candidate := fmt.Sprintf("%s #%d", baseName, suffix)
				if !usedNames[candidate] {
					finalName = candidate
					break
				}
			}
		}
		usedNames[finalName] = true
		node.Name = finalName
		if node.RawConfig != nil {
			node.RawConfig["name"] = finalName
		}

		uniqueNodes = append(uniqueNodes, node)
	}
	removedCount = rawCount - len(uniqueNodes)
	return uniqueNodes, rawCount, removedCount
}

func computeNodeFingerprint(node model.ProxyNode) string {
	raw := node.RawConfig
	fpData := map[string]any{
		"type":   strings.ToLower(strings.TrimSpace(node.Type)),
		"server": strings.ToLower(strings.TrimSpace(node.Server)),
		"port":   node.Port,
	}

	if raw != nil {
		scalarKeys := []string{
			"uuid", "password", "username", "token", "auth_str", "auth-str",
			"cipher", "alterId", "flow", "encryption",
			"protocol", "protocol-param", "obfs", "obfs-param", "obfs-password",
			"private-key", "public-key", "pre-shared-key", "ip", "ipv6",
			"network", "transport", "tls", "sni", "servername", "fingerprint",
			"plugin", "ports", "dialer-proxy", "congestion-controller", "udp-relay-mode",
		}
		for _, k := range scalarKeys {
			if v, ok := raw[k]; ok && v != nil {
				s := strings.TrimSpace(fmt.Sprint(v))
				if s != "" && s != "<nil>" {
					if k == "sni" || k == "servername" || k == "network" || k == "transport" || k == "cipher" || k == "flow" {
						s = strings.ToLower(s)
					}
					fpData[k] = s
				}
			}
		}

		if sni, ok := fpData["sni"]; ok && fpData["servername"] == nil {
			fpData["servername"] = sni
			delete(fpData, "sni")
		}

		if ro := asStringMap(raw["reality-opts"]); ro != nil {
			fpData["reality-public-key"] = strings.TrimSpace(getString(ro, "public-key"))
			fpData["reality-short-id"] = strings.TrimSpace(getString(ro, "short-id"))
		}
		if ws := asStringMap(raw["ws-opts"]); ws != nil {
			wsFP := map[string]any{
				"path": strings.TrimSpace(getString(ws, "path")),
			}
			if hdrs := asStringMap(ws["headers"]); hdrs != nil {
				if host := firstNonEmpty(getString(hdrs, "Host"), getString(hdrs, "host")); host != "" {
					wsFP["host"] = strings.ToLower(host)
				}
			}
			if v, ok := ws["v2ray-http-upgrade"]; ok {
				wsFP["http-upgrade"] = v
			}
			fpData["ws-opts"] = wsFP
		}
		if grpc := asStringMap(raw["grpc-opts"]); grpc != nil {
			fpData["grpc-service-name"] = strings.TrimSpace(getString(grpc, "grpc-service-name"))
		}
		if h2 := asStringMap(raw["h2-opts"]); h2 != nil {
			fpData["h2-opts"] = map[string]any{
				"path": getString(h2, "path"),
				"host": h2["host"],
			}
		}
		if httpOpts := asStringMap(raw["http-opts"]); httpOpts != nil {
			fpData["http-opts"] = map[string]any{
				"path":    httpOpts["path"],
				"headers": httpOpts["headers"],
			}
		}
		if po := asStringMap(raw["plugin-opts"]); po != nil {
			fpData["plugin-opts"] = po
		}
		if alpn, ok := raw["alpn"]; ok && alpn != nil {
			fpData["alpn"] = alpn
		}
		if res, ok := raw["reserved"]; ok && res != nil {
			fpData["reserved"] = res
		}
	}

	encoded, _ := json.Marshal(fpData)
	sum := sha256.Sum256(encoded)
	return hex.EncodeToString(sum[:])
}

func asStringMap(v any) map[string]any {
	if v == nil {
		return nil
	}
	if m, ok := v.(map[string]any); ok {
		return m
	}
	if m, ok := v.(map[any]any); ok {
		out := make(map[string]any, len(m))
		for k, val := range m {
			out[fmt.Sprint(k)] = val
		}
		return out
	}
	return nil
}

func cloneProxyNode(n model.ProxyNode) model.ProxyNode {
	cp := n
	if n.RawConfig != nil {
		cp.RawConfig = normalizeMap(n.RawConfig)
	}
	return cp
}
