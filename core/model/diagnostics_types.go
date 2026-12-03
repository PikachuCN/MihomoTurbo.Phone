package model

// DiagnosticsRequest specifies target selection and timeout parameters for exit risk,
// streaming unlock, and site connectivity diagnostics RPC calls.
type DiagnosticsRequest struct {
	RunID      string `json:"runId"`
	TargetKind string `json:"targetKind"` // "active", "node", "direct"
	TargetID   string `json:"targetId"`
	TargetName string `json:"targetName"`
	TargetType string `json:"targetType"` // "node", "vpn"
	TimeoutSec int    `json:"timeoutSec"`
}

// CustomSiteTestRequest specifies a user-supplied domain or URL to test routing and reachability.
type CustomSiteTestRequest struct {
	Input      string `json:"input"`
	TargetKind string `json:"targetKind"` // "active", "node", "direct"
	TargetID   string `json:"targetId"`
	TargetName string `json:"targetName"`
	TargetType string `json:"targetType"` // "node", "vpn"
	TimeoutSec int    `json:"timeoutSec"`
}

// DiagnosticsTargetOption describes one selectable subscription node or VPN tunnel
// available for isolated diagnostics probing.
type DiagnosticsTargetOption struct {
	ID              string `json:"id"`
	Name            string `json:"name"`
	DisplayName     string `json:"displayName"`
	Kind            string `json:"kind"` // "node", "vpn"
	Protocol        string `json:"protocol"`
	CountryCode     string `json:"countryCode"`
	CountryName     string `json:"countryName"`
	ActiveInRuntime bool   `json:"activeInRuntime"`
}

// RouteMatchInfo captures the real-time Mihomo routing decision for a destination host and port.
type RouteMatchInfo struct {
	Mode        string   `json:"mode"` // "rule", "global", "direct"
	RuleType    string   `json:"ruleType"`
	RulePayload string   `json:"rulePayload"`
	RuleDisplay string   `json:"ruleDisplay"`
	TargetGroup string   `json:"targetGroup"`
	Outbound    string   `json:"outbound"`
	Chains      []string `json:"chains"`
	Action      string   `json:"action"` // "direct", "proxy", "reject"
}

// ExitIPInfo holds egress IP geolocation, ASN, IP type classification, purity score,
// and threat/risk intelligence gathered from multi-source probes.
type ExitIPInfo struct {
	IP            string   `json:"ip"`
	CIDR          string   `json:"cidr"`
	CountryCode   string   `json:"countryCode"`
	CountryName   string   `json:"countryName"`
	CountryNameZh string   `json:"countryNameZh"`
	Region        string   `json:"region"`
	City          string   `json:"city"`
	ASN           uint     `json:"asn"`
	Org           string   `json:"org"`
	ISP           string   `json:"isp"`
	IPType        string   `json:"ipType"` // "Residential", "ISP", "Native", "Datacenter", "Unknown"
	IsNative      bool     `json:"isNative"`
	IsResidential bool     `json:"isResidential"`
	IsDatacenter  bool     `json:"isDatacenter"`
	IsProxy       bool     `json:"isProxy"`
	IsVPN         bool     `json:"isVpn"`
	IsTor         bool     `json:"isTor"`
	IsAbuser      bool     `json:"isAbuser"`
	IsCrawler     bool     `json:"isCrawler"`
	IsMobile      bool     `json:"isMobile"`
	IsBroadcast   bool     `json:"isBroadcast"`
	PurityScore   float64  `json:"purityScore"`
	TrustScore    float64  `json:"trustScore"`
	RiskLevel     string   `json:"riskLevel"` // "very_low", "low", "elevated", "high", "very_high"
	AbuserScore   string   `json:"abuserScore"`
	RepThreat     int      `json:"repThreat"`
	CompanyType   string   `json:"companyType"`
	ASNKind       string   `json:"asnKind"`
	RPKIStatus    string   `json:"rpkiStatus"`
	RDNS          string   `json:"rdns"`
	RiskTags      []string `json:"riskTags"`
	Provider      string   `json:"provider"`
	Error         string   `json:"error"`
}

// UnlockStatus represents the unlock probe result for a single AI or streaming platform.
type UnlockStatus struct {
	Status    string  `json:"status"` // "unlocked", "originals_only", "unsupported", "blocked", "error", "skipped"
	Region    string  `json:"region"`
	RegionZh  string  `json:"regionZh"`
	Note      string  `json:"note"`
	LatencyMs float64 `json:"latencyMs"`
	RouteRule string  `json:"routeRule"`
	Outbound  string  `json:"outbound"`
	ViaProxy  bool    `json:"viaProxy"`
}

// AIUnlock aggregates unlock probe results for the five major AI platforms.
type AIUnlock struct {
	ChatGPT    UnlockStatus `json:"chatgpt"`
	Claude     UnlockStatus `json:"claude"`
	Gemini     UnlockStatus `json:"gemini"`
	Perplexity UnlockStatus `json:"perplexity"`
	Copilot    UnlockStatus `json:"copilot"`
}

// StreamingUnlock aggregates unlock probe results for the six major streaming platforms.
type StreamingUnlock struct {
	Netflix        UnlockStatus `json:"netflix"`
	DisneyPlus     UnlockStatus `json:"disneyPlus"`
	YouTube        UnlockStatus `json:"youtube"`
	TikTok         UnlockStatus `json:"tiktok"`
	Spotify        UnlockStatus `json:"spotify"`
	BilibiliHKMOTW UnlockStatus `json:"bilibiliHkmotw"`
}

// ExitIPProfileSlot describes the probed egress IP profile and verdict for one distinct
// landing node shared by one or more business routing roles.
type ExitIPProfileSlot struct {
	SlotKey      string     `json:"slotKey"` // "main", "ai", "streaming", "node", "direct"
	Roles        []string   `json:"roles"`
	GroupNames   []string   `json:"groupNames"`
	ProxyName    string     `json:"proxyName"`
	ViaProxy     bool       `json:"viaProxy"`
	ExitIP       ExitIPInfo `json:"exitIp"`
	PurityScore  float64    `json:"purityScore"`
	RiskLevel    string     `json:"riskLevel"` // "low", "medium", "high"
	Verdict      string     `json:"verdict"`   // "safe", "caution", "high_risk"
	VerdictTitle string     `json:"verdictTitle"`
	RiskTags     []string   `json:"riskTags"`
	PositiveTags []string   `json:"positiveTags"`
}

// ExitRiskReport is the comprehensive output of diag_check_exit_risk combining multi-group
// egress IP purity intelligence, five AI platform unlock probes, and anti-IP-jump evaluation.
type ExitRiskReport struct {
	GeneratedAt             string              `json:"generatedAt"`
	DurationMs              int64               `json:"durationMs"`
	TargetKind              string              `json:"targetKind"`
	TargetID                string              `json:"targetId"`
	TargetName              string              `json:"targetName"`
	ViaProxy                bool                `json:"viaProxy"`
	PrimarySlotKey          string              `json:"primarySlotKey"`
	AISlotKey               string              `json:"aiSlotKey"`
	ExitSlots               []ExitIPProfileSlot `json:"exitSlots"`
	ExitIP                  ExitIPInfo          `json:"exitIp"`
	AI                      AIUnlock            `json:"ai"`
	PurityScore             float64             `json:"purityScore"`
	RiskLevel               string              `json:"riskLevel"` // "low", "medium", "high"
	Verdict                 string              `json:"verdict"`   // "safe", "caution", "high_risk"
	VerdictTitle            string              `json:"verdictTitle"`
	VerdictSummary          string              `json:"verdictSummary"`
	RiskTags                []string            `json:"riskTags"`
	PositiveTags            []string            `json:"positiveTags"`
	ManualSelectSafe        bool                `json:"manualSelectSafe"`
	AIRoutingEnabled        bool                `json:"aiRoutingEnabled"`
	StreamingRoutingEnabled bool                `json:"streamingRoutingEnabled"`
	AIUnlockedCount         int                 `json:"aiUnlockedCount"`
	AITotalCount            int                 `json:"aiTotalCount"`
	Suggestions             []string            `json:"suggestions"`
	Error                   string              `json:"error"`
}

// StreamingReport is the output of diag_check_streaming for the six streaming platforms.
type StreamingReport struct {
	GeneratedAt   string          `json:"generatedAt"`
	DurationMs    int64           `json:"durationMs"`
	TargetKind    string          `json:"targetKind"`
	TargetID      string          `json:"targetId"`
	TargetName    string          `json:"targetName"`
	ViaProxy      bool            `json:"viaProxy"`
	Streaming     StreamingUnlock `json:"streaming"`
	UnlockedCount int             `json:"unlockedCount"`
	TotalCount    int             `json:"totalCount"`
	Error         string          `json:"error"`
}

// SiteRouteItem describes connectivity, HTTP status, latency, and Mihomo route match
// for a single preset or custom website.
type SiteRouteItem struct {
	ID            string         `json:"id"`
	Name          string         `json:"name"`
	Category      string         `json:"category"` // "domestic", "overseas", "social_dev", "ai", "streaming", "custom"
	Host          string         `json:"host"`
	URL           string         `json:"url"`
	ExpectedRoute string         `json:"expectedRoute"` // "direct", "proxy", "any"
	Reachable     bool           `json:"reachable"`
	StatusCode    int            `json:"statusCode"`
	LatencyMs     float64        `json:"latencyMs"`
	Route         RouteMatchInfo `json:"route"`
	RouteHealth   string         `json:"routeHealth"` // "normal", "warn", "info"
	RouteNote     string         `json:"routeNote"`
	Error         string         `json:"error"`
}

// SiteConnectivityReport aggregates the 20-site routing and connectivity matrix results.
type SiteConnectivityReport struct {
	GeneratedAt    string          `json:"generatedAt"`
	DurationMs     int64           `json:"durationMs"`
	TargetKind     string          `json:"targetKind"`
	TargetID       string          `json:"targetId"`
	TargetName     string          `json:"targetName"`
	ProxyRunning   bool            `json:"proxyRunning"`
	ProxyMode      string          `json:"proxyMode"`
	TotalCount     int             `json:"totalCount"`
	ReachableCount int             `json:"reachableCount"`
	DirectCount    int             `json:"directCount"`
	ProxyCount     int             `json:"proxyCount"`
	WarnCount      int             `json:"warnCount"`
	Items          []SiteRouteItem `json:"items"`
	Error          string          `json:"error"`
}

// DiagnosticsProgressEvent is pushed asynchronously over diagnostics:progress while probes execute.
type DiagnosticsProgressEvent struct {
	RunID     string         `json:"runId"`
	Stage     string         `json:"stage"` // "exit_ip", "ai", "streaming", "site"
	Completed int            `json:"completed"`
	Total     int            `json:"total"`
	SiteItem  *SiteRouteItem `json:"siteItem,omitempty"`
	Message   string         `json:"message"`
}
