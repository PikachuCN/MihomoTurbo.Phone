package subscription

import (
	"fmt"
	"regexp"
	"sort"
	"strings"
	"unicode"

	"mihomoturbo-phone/core/model"
)

// SortMode controls ordering of proxy items within a strategy group.
type SortMode string

const (
	SortDefault SortMode = "default"
	SortDelay   SortMode = "delay"
	SortSpeed   SortMode = "speed"
)

// NormalizeSortMode returns a valid SortMode, defaulting to SortDefault.
func NormalizeSortMode(raw SortMode) SortMode {
	switch raw {
	case SortDelay:
		return SortDelay
	case SortSpeed:
		return SortSpeed
	default:
		return SortDefault
	}
}

// NextSortMode cycles default -> delay -> speed -> default.
func NextSortMode(cur SortMode) SortMode {
	switch NormalizeSortMode(cur) {
	case SortDefault:
		return SortDelay
	case SortDelay:
		return SortSpeed
	default:
		return SortDefault
	}
}

// SortModeLabel returns the zero-emoji Chinese display label for a SortMode.
func SortModeLabel(m SortMode) string {
	switch NormalizeSortMode(m) {
	case SortDelay:
		return "按延迟"
	case SortSpeed:
		return "按速度"
	default:
		return "默认序"
	}
}

// CleanNodeDisplayName strips regional-indicator flag emoji codepoints, variation selectors,
// ZWJ, tag characters, and decorative emoji symbols while keeping readable text intact.
func CleanNodeDisplayName(raw string) string {
	s := strings.TrimSpace(raw)
	if s == "" {
		return ""
	}
	var b strings.Builder
	b.Grow(len(s))
	for _, r := range s {
		// Strip Regional Indicator Symbols U+1F1E6..U+1F1FF, supplementary emoji/pictographs,
		// dingbats/misc symbols, variation selectors, ZWJ, and tag characters.
		if (r >= 0x1F1E6 && r <= 0x1F1FF) ||
			(r >= 0x1F300 && r <= 0x1FAFF) ||
			(r >= 0x2600 && r <= 0x27BF) ||
			r == 0xFE0F || r == 0xFE0E || r == 0x200D ||
			(r >= 0xE0020 && r <= 0xE007F) ||
			unicode.IsControl(r) {
			continue
		}
		b.WriteRune(r)
	}
	cleaned := strings.TrimSpace(b.String())
	cleaned = strings.TrimLeftFunc(cleaned, func(r rune) bool {
		return unicode.IsSpace(r)
	})
	if cleaned == "" {
		return s
	}
	return cleaned
}

// ResolveCountryLabelZh returns a concise zero-emoji Chinese region label for a country code,
// never exposing bare 2-letter ISO codes when a Chinese name exists.
func ResolveCountryLabelZh(countryCode, fallbackName string) string {
	code := model.NormalizeCountryCode(countryCode)
	if code != "" {
		if zh := strings.TrimSpace(model.CountryNameZh(code)); zh != "" && zh != code && zh != "其他地区" {
			return zh
		}
	}
	name := strings.TrimSpace(fallbackName)
	if name != "" && name != "未知" && name != "未识别" && name != "其他地区" && len(name) > 2 {
		return name
	}
	return ""
}

// ShortProtocol normalizes raw adapter/protocol names into compact labels for mobile badges.
func ShortProtocol(rawType, kind string) string {
	if kind == "group" {
		return "策略组"
	}
	if kind == "builtin" {
		return "内置"
	}
	return model.ShortProtocolTag(rawType)
}

// ModeLabelZh returns the short zero-emoji Chinese label for a routing mode.
func ModeLabelZh(mode string) string {
	switch strings.ToLower(strings.TrimSpace(mode)) {
	case "global":
		return "全局"
	case "direct":
		return "直连"
	default:
		return "规则"
	}
}

var protocolAliases = map[string]string{
	"HY2":    "hy2 hysteria2 hysteria",
	"HY":     "hy hysteria",
	"SS":     "ss shadowsocks",
	"SSR":    "ssr shadowsocksr",
	"WG":     "wg wireguard",
	"VLESS":  "vless reality vision",
	"VMESS":  "vmess",
	"TROJAN": "trojan",
	"TUIC":   "tuic",
	"ANYTLS": "anytls",
}

// FilterAndSortItems filters proxy items by query (matching node name, Chinese country, protocol)
// and sorts them according to sortBy.
func FilterAndSortItems(items []model.ProxyItemView, query string, sortBy SortMode) []model.ProxyItemView {
	q := strings.ToLower(strings.TrimSpace(query))
	out := make([]model.ProxyItemView, 0, len(items))
	for _, it := range items {
		if q != "" && !matchesProxyQuery(it, q) {
			continue
		}
		out = append(out, it)
	}

	switch NormalizeSortMode(sortBy) {
	case SortDelay:
		sort.SliceStable(out, func(i, j int) bool {
			di := effectiveDelayForSort(out[i])
			dj := effectiveDelayForSort(out[j])
			if di != dj {
				return di < dj
			}
			return out[i].Selected && !out[j].Selected
		})
	case SortSpeed:
		sort.SliceStable(out, func(i, j int) bool {
			si := effectiveSpeedMbps(out[i])
			sj := effectiveSpeedMbps(out[j])
			if si != sj {
				return si > sj
			}
			return effectiveDelayForSort(out[i]) < effectiveDelayForSort(out[j])
		})
	}
	return out
}

func matchesProxyQuery(it model.ProxyItemView, q string) bool {
	tokens := strings.Fields(q)
	if len(tokens) == 0 {
		return true
	}
	proto := ShortProtocol(it.Type, it.Kind)
	alias := protocolAliases[proto]
	haystack := strings.ToLower(strings.Join([]string{
		it.Name,
		CleanNodeDisplayName(it.Name),
		it.DisplayName,
		it.Type,
		proto,
		alias,
		it.CountryCode,
		it.CountryName,
		ResolveCountryLabelZh(it.CountryCode, it.CountryName),
	}, " "))
	for _, tok := range tokens {
		if !strings.Contains(haystack, tok) {
			return false
		}
	}
	return true
}

func effectiveDelayForSort(it model.ProxyItemView) int {
	if it.DelayMs > 0 {
		return it.DelayMs
	}
	if it.Kind == "builtin" {
		return 999998
	}
	return 999999
}

func effectiveSpeedMbps(it model.ProxyItemView) float64 {
	if it.DownloadMbps > 0 {
		return it.DownloadMbps
	}
	return it.RealPeakDownloadMbps
}

// FormatSpeed formats bytes-per-second into a compact, zero-emoji human-readable rate.
func FormatSpeed(bps int64) string {
	if bps <= 0 {
		return "0 B/s"
	}
	const (
		kb = 1024.0
		mb = 1024.0 * 1024.0
		gb = 1024.0 * 1024.0 * 1024.0
	)
	v := float64(bps)
	switch {
	case bps < 1024:
		return fmt.Sprintf("%d B/s", bps)
	case bps < 1024*1024:
		return fmt.Sprintf("%.1f KB/s", v/kb)
	case bps < 1024*1024*1024:
		return fmt.Sprintf("%.2f MB/s", v/mb)
	default:
		return fmt.Sprintf("%.2f GB/s", v/gb)
	}
}

// FormatMemoryBytes formats memory bytes into a compact MB/GB string.
func FormatMemoryBytes(bytes uint64) string {
	if bytes == 0 {
		return "--"
	}
	mb := float64(bytes) / (1024.0 * 1024.0)
	if mb >= 1024 {
		return fmt.Sprintf("%.2f GB", mb/1024.0)
	}
	if mb >= 100 {
		return fmt.Sprintf("%.0f MB", mb)
	}
	return fmt.Sprintf("%.1f MB", mb)
}

// FormatMbps formats download throughput in Mbps compactly.
func FormatMbps(mbps float64) string {
	if mbps <= 0 {
		return ""
	}
	if mbps >= 100 {
		return fmt.Sprintf("%.0f Mbps", mbps)
	}
	return fmt.Sprintf("%.1f Mbps", mbps)
}

// Country extraction from node display names (flags, Chinese names/cities, English names/cities, ISO/IATA tokens).
type nameCountryRule struct {
	code     string
	keywords []string
}

// Checked in order: non-CN Chinese regions before CN so "中国香港"/"深港"/"沪日" resolve to landing country.
var zhNameCountryRules = []nameCountryRule{
	{"HK", []string{"中国香港", "香港", "九龙", "九龍", "沙田", "荃湾", "葵涌", "深港", "广港", "粤港", "沪港", "京港"}},
	{"TW", []string{"中国台湾", "中国台灣", "台湾", "台灣", "台北", "臺北", "台中", "高雄", "彰化", "新北", "桃园", "沪台", "深台"}},
	{"MO", []string{"中国澳门", "澳门", "澳門"}},
	{"JP", []string{"日本", "东京", "東京", "大阪", "埼玉", "横滨", "名古屋", "福冈", "札幌", "软银", "沪日", "深日", "京日", "广日"}},
	{"SG", []string{"新加坡", "狮城", "獅城", "坡县", "深新", "沪新", "广新"}},
	{"US", []string{"美国", "美國", "洛杉矶", "洛杉磯", "圣何塞", "聖何塞", "西雅图", "西雅圖", "纽约", "紐約", "芝加哥", "达拉斯", "達拉斯", "迈阿密", "硅谷", "矽谷", "凤凰城", "弗吉尼亚", "俄勒冈", "亚特兰大", "拉斯维加斯", "美西", "美东", "美中", "沪美", "深美", "京美"}},
	{"GB", []string{"英国", "英國", "伦敦", "倫敦", "曼彻斯特", "爱丁堡", "京英", "沪英"}},
	{"DE", []string{"德国", "德國", "法兰克福", "法蘭克福", "柏林", "慕尼黑", "京德", "沪德"}},
	{"KR", []string{"韩国", "韓國", "首尔", "首爾", "釜山", "春川", "仁川", "沪韩", "京韩"}},
	{"FR", []string{"法国", "法國", "巴黎", "马赛"}},
	{"NL", []string{"荷兰", "荷蘭", "阿姆斯特丹", "鹿特丹"}},
	{"CA", []string{"加拿大", "多伦多", "多倫多", "温哥华", "溫哥華", "蒙特利尔"}},
	{"AU", []string{"澳大利亚", "澳大利亞", "澳洲", "悉尼", "墨尔本", "珀斯", "布里斯班"}},
	{"RU", []string{"俄罗斯", "俄羅斯", "莫斯科", "圣彼得堡", "伯力", "新西伯利亚"}},
	{"IN", []string{"印度", "孟买", "孟買", "班加罗尔", "新德里", "钦奈"}},
	{"TR", []string{"土耳其", "伊斯坦布尔", "伊斯坦堡", "安卡拉"}},
	{"AR", []string{"阿根廷", "布宜诺斯艾利斯"}},
	{"BR", []string{"巴西", "圣保罗", "聖保羅", "里约"}},
	{"VN", []string{"越南", "胡志明", "河内"}},
	{"TH", []string{"泰国", "泰國", "曼谷"}},
	{"MY", []string{"马来西亚", "馬來西亞", "吉隆坡", "新山"}},
	{"PH", []string{"菲律宾", "菲律賓", "马尼拉"}},
	{"ID", []string{"印度尼西亚", "印尼", "雅加达"}},
	{"CH", []string{"瑞士", "苏黎世", "日内瓦"}},
	{"SE", []string{"瑞典", "斯德哥尔摩"}},
	{"NO", []string{"挪威", "奥斯陆"}},
	{"FI", []string{"芬兰", "芬蘭", "赫尔辛基"}},
	{"DK", []string{"丹麦", "丹麥", "哥本哈根"}},
	{"IT", []string{"意大利", "米兰", "罗马"}},
	{"ES", []string{"西班牙", "马德里", "巴塞罗那"}},
	{"PT", []string{"葡萄牙", "里斯本"}},
	{"PL", []string{"波兰", "波蘭", "华沙"}},
	{"IE", []string{"爱尔兰", "愛爾蘭", "都柏林"}},
	{"AT", []string{"奥地利", "维也纳"}},
	{"BE", []string{"比利时", "布鲁塞尔"}},
	{"CZ", []string{"捷克", "布拉格"}},
	{"HU", []string{"匈牙利", "布达佩斯"}},
	{"RO", []string{"罗马尼亚", "布加勒斯特"}},
	{"UA", []string{"乌克兰", "基辅"}},
	{"IL", []string{"以色列", "特拉维夫"}},
	{"AE", []string{"阿联酋", "迪拜", "杜拜", "阿布扎比"}},
	{"SA", []string{"沙特", "利雅得"}},
	{"ZA", []string{"南非", "约翰内斯堡", "开普敦"}},
	{"NG", []string{"尼日利亚", "拉各斯"}},
	{"EG", []string{"埃及", "开罗"}},
	{"MX", []string{"墨西哥"}},
	{"CL", []string{"智利", "圣地亚哥"}},
	{"CO", []string{"哥伦比亚"}},
	{"NZ", []string{"新西兰", "新西蘭", "奥克兰"}},
	{"LU", []string{"卢森堡"}},
	{"IS", []string{"冰岛", "雷克雅未克"}},
	{"AQ", []string{"南极"}},
	{"CN", []string{"回国", "国内", "國內", "中国", "中國", "上海", "北京", "广州", "深圳", "杭州", "成都", "武汉", "南京", "东莞", "佛山", "宁波", "厦门"}},
}

var enNameCountryRules = []nameCountryRule{
	{"HK", []string{"hong kong", "hongkong"}},
	{"TW", []string{"taiwan", "taipei"}},
	{"MO", []string{"macau", "macao"}},
	{"JP", []string{"japan", "tokyo", "osaka", "saitama"}},
	{"SG", []string{"singapore"}},
	{"US", []string{"united states", "america", "los angeles", "san jose", "seattle", "new york", "chicago", "dallas", "miami", "silicon valley", "ashburn", "phoenix", "santa clara", "fremont", "virginia", "oregon"}},
	{"GB", []string{"united kingdom", "britain", "england", "london", "manchester"}},
	{"DE", []string{"germany", "frankfurt", "berlin", "munich", "nuremberg"}},
	{"KR", []string{"south korea", "korea", "seoul", "chuncheon", "busan"}},
	{"FR", []string{"france", "paris", "marseille"}},
	{"NL", []string{"netherlands", "holland", "amsterdam", "rotterdam"}},
	{"CA", []string{"canada", "toronto", "vancouver", "montreal"}},
	{"AU", []string{"australia", "sydney", "melbourne", "brisbane", "perth"}},
	{"RU", []string{"russia", "moscow", "khabarovsk", "novosibirsk"}},
	{"IN", []string{"india", "mumbai", "bangalore", "chennai", "delhi"}},
	{"TR", []string{"turkey", "turkiye", "istanbul", "ankara"}},
	{"AR", []string{"argentina", "buenos aires"}},
	{"BR", []string{"brazil", "sao paulo"}},
	{"VN", []string{"vietnam", "ho chi minh", "hanoi"}},
	{"TH", []string{"thailand", "bangkok"}},
	{"MY", []string{"malaysia", "kuala lumpur"}},
	{"PH", []string{"philippines", "manila"}},
	{"ID", []string{"indonesia", "jakarta"}},
	{"CH", []string{"switzerland", "zurich", "geneva"}},
	{"SE", []string{"sweden", "stockholm"}},
	{"NO", []string{"norway", "oslo"}},
	{"FI", []string{"finland", "helsinki"}},
	{"DK", []string{"denmark", "copenhagen"}},
	{"IT", []string{"italy", "milan", "rome"}},
	{"ES", []string{"spain", "madrid", "barcelona"}},
	{"PT", []string{"portugal", "lisbon"}},
	{"PL", []string{"poland", "warsaw"}},
	{"IE", []string{"ireland", "dublin"}},
	{"AT", []string{"austria", "vienna"}},
	{"BE", []string{"belgium", "brussels"}},
	{"CZ", []string{"czech", "prague"}},
	{"HU", []string{"hungary", "budapest"}},
	{"RO", []string{"romania", "bucharest"}},
	{"UA", []string{"ukraine", "kyiv", "kiev"}},
	{"IL", []string{"israel", "tel aviv"}},
	{"AE", []string{"united arab emirates", "dubai", "abu dhabi"}},
	{"SA", []string{"saudi arabia", "riyadh"}},
	{"ZA", []string{"south africa", "johannesburg"}},
	{"NG", []string{"nigeria", "lagos"}},
	{"EG", []string{"egypt", "cairo"}},
	{"MX", []string{"mexico"}},
	{"CL", []string{"chile", "santiago"}},
	{"CO", []string{"colombia", "bogota"}},
	{"NZ", []string{"new zealand", "auckland"}},
	{"LU", []string{"luxembourg"}},
	{"IS", []string{"iceland", "reykjavik"}},
	{"CN", []string{"china", "shanghai", "beijing", "shenzhen", "guangzhou"}},
}

var tokenCountryMap = map[string]string{
	"HK": "HK", "HKG": "HK",
	"TW": "TW", "TPE": "TW", "KHH": "TW",
	"MO": "MO", "MFM": "MO",
	"JP": "JP", "JPN": "JP", "TYO": "JP", "NRT": "JP", "HND": "JP", "KIX": "JP", "OSA": "JP",
	"SG": "SG", "SGP": "SG", "SIN": "SG",
	"US": "US", "USA": "US", "LAX": "US", "SJC": "US", "SFO": "US", "SEA": "US", "NYC": "US", "JFK": "US", "ORD": "US", "DFW": "US", "MIA": "US", "IAD": "US", "EWR": "US", "PHX": "US", "LAS": "US", "ATL": "US",
	"GB": "GB", "UK": "GB", "GBR": "GB", "LHR": "GB", "LON": "GB",
	"DE": "DE", "DEU": "DE", "FRA": "DE", "BER": "DE", "MUC": "DE",
	"KR": "KR", "KOR": "KR", "ICN": "KR", "SEL": "KR",
	"FR": "FR", "CDG": "FR", "PAR": "FR",
	"NL": "NL", "NLD": "NL", "AMS": "NL",
	"CA": "CA", "CAN": "CA", "YYZ": "CA", "YVR": "CA", "YUL": "CA",
	"AU": "AU", "AUS": "AU", "SYD": "AU", "MEL": "AU",
	"RU": "RU", "RUS": "RU", "MOW": "RU", "SVO": "RU",
	"IN": "IN", "IND": "IN", "BOM": "IN", "BLR": "IN", "DEL": "IN",
	"TR": "TR", "TUR": "TR", "IST": "TR",
	"AR": "AR", "ARG": "AR", "EZE": "AR",
	"BR": "BR", "BRA": "BR", "GRU": "BR",
	"VN": "VN", "VNM": "VN", "SGN": "VN", "HAN": "VN",
	"TH": "TH", "THA": "TH", "BKK": "TH",
	"MY": "MY", "MYS": "MY", "KUL": "MY",
	"PH": "PH", "PHL": "PH", "MNL": "PH",
	"ID": "ID", "IDN": "ID", "CGK": "ID",
	"CH": "CH", "CHE": "CH", "ZRH": "CH",
	"SE": "SE", "SWE": "SE", "ARN": "SE",
	"NO": "NO", "NOR": "NO", "OSL": "NO",
	"FI": "FI", "FIN": "FI", "HEL": "FI",
	"DK": "DK", "DNK": "DK", "CPH": "DK",
	"IT": "IT", "ITA": "IT", "MXP": "IT", "FCO": "IT",
	"ES": "ES", "ESP": "ES", "MAD": "ES", "BCN": "ES",
	"PT": "PT", "PRT": "PT", "LIS": "PT",
	"PL": "PL", "POL": "PL", "WAW": "PL",
	"IE": "IE", "IRL": "IE", "DUB": "IE",
	"AT": "AT", "AUT": "AT", "VIE": "AT",
	"BE": "BE", "BEL": "BE", "BRU": "BE",
	"CZ": "CZ", "CZE": "CZ", "PRG": "CZ",
	"HU": "HU", "HUN": "HU", "BUD": "HU",
	"RO": "RO", "ROU": "RO", "OTP": "RO",
	"UA": "UA", "UKR": "UA",
	"IL": "IL", "ISR": "IL", "TLV": "IL",
	"AE": "AE", "ARE": "AE", "UAE": "AE", "DXB": "AE",
	"SA": "SA", "SAU": "SA",
	"ZA": "ZA", "ZAF": "ZA", "JNB": "ZA",
	"NG": "NG", "NGA": "NG",
	"EG": "EG", "EGY": "EG",
	"MX": "MX", "MEX": "MX",
	"CL": "CL", "CHL": "CL",
	"CO": "CO", "COL": "CO",
	"NZ": "NZ", "NZL": "NZ", "AKL": "NZ",
	"LU": "LU", "LUX": "LU",
	"IS": "IS", "ISL": "IS",
	"CN": "CN", "CHN": "CN", "SHA": "CN", "PEK": "CN", "PVG": "CN", "SZX": "CN",
}

var ambiguousTwoLetterCodes = map[string]bool{
	"IN": true, "AT": true, "IT": true, "NO": true,
	"IS": true, "BE": true, "MY": true, "ID": true,
	"OR": true, "TO": true, "ME": true, "SO": true,
}

var alphaNumTokenRe = regexp.MustCompile(`[A-Za-z]+`)

// ExtractCountryFromName extracts a normalized 2-letter ISO country code from a node name
// using flag emojis, Chinese keywords, English names/cities, and bounded ISO/IATA tokens.
func ExtractCountryFromName(name string) string {
	name = strings.TrimSpace(name)
	if name == "" {
		return ""
	}
	if code := extractFlagEmojiCode(name); code != "" {
		return code
	}
	for _, rule := range zhNameCountryRules {
		for _, kw := range rule.keywords {
			if strings.Contains(name, kw) {
				return rule.code
			}
		}
	}
	lower := strings.ToLower(name)
	for _, rule := range enNameCountryRules {
		for _, kw := range rule.keywords {
			if containsWordPhrase(lower, kw) {
				return rule.code
			}
		}
	}
	matches := alphaNumTokenRe.FindAllStringIndex(name, -1)
	var cnFallback string
	for _, loc := range matches {
		rawTok := name[loc[0]:loc[1]]
		upperTok := strings.ToUpper(rawTok)
		if upperTok == "CN" && loc[1] < len(name) && name[loc[1]] == '2' {
			continue
		}
		if ambiguousTwoLetterCodes[upperTok] && rawTok != upperTok {
			continue
		}
		if code, ok := tokenCountryMap[upperTok]; ok {
			if code == "CN" {
				if cnFallback == "" {
					cnFallback = code
				}
				continue
			}
			return code
		}
	}
	return cnFallback
}

func extractFlagEmojiCode(s string) string {
	const (
		riStart = 0x1F1E6
		riEnd   = 0x1F1FF
	)
	runes := []rune(s)
	for i := 0; i+1 < len(runes); i++ {
		r1, r2 := runes[i], runes[i+1]
		if r1 >= riStart && r1 <= riEnd && r2 >= riStart && r2 <= riEnd {
			code := string([]byte{
				byte('A' + (r1 - riStart)),
				byte('A' + (r2 - riStart)),
			})
			if code == "UK" {
				return "GB"
			}
			return code
		}
	}
	return ""
}

func containsWordPhrase(lowerText, phrase string) bool {
	idx := 0
	for {
		pos := strings.Index(lowerText[idx:], phrase)
		if pos < 0 {
			return false
		}
		start := idx + pos
		end := start + len(phrase)
		leftOK := start == 0 || !isASCIILetter(lowerText[start-1])
		rightOK := end == len(lowerText) || !isASCIILetter(lowerText[end])
		if leftOK && rightOK {
			return true
		}
		idx = start + 1
		if idx >= len(lowerText) {
			return false
		}
	}
}

func isASCIILetter(b byte) bool {
	return (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z')
}
