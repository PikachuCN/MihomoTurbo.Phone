package com.mihomoturbo.phone.ui.subscriptions

import com.mihomoturbo.phone.ui.components.SemanticTone

const val GROUP_STRATEGY_SMART = "smart"
const val GROUP_STRATEGY_FINE_GRAINED = "fine_grained"
const val GROUP_STRATEGY_OVERSEAS_ONLY = "overseas_only"
const val GROUP_STRATEGY_MINIMAL = "minimal"
const val GROUP_STRATEGY_SUBSCRIPTION = "subscription"

data class GroupBadgeSpec(
    val label: String,
    val tone: SemanticTone,
)

data class RoutingFlowStep(
    val stepNumber: Int,
    val title: String,
    val actionLabel: String,
    val actionTone: SemanticTone,
    val detail: String,
)

data class GroupStrategySpec(
    val id: String,
    val title: String,
    val shortLabel: String,
    val badgeText: String,
    val badgeTone: SemanticTone,
    val summary: String,
    val description: String,
    val usesGeoIP: Boolean,
    val groupBadges: List<GroupBadgeSpec>,
    val routingSteps: List<RoutingFlowStep>,
)

val AllGroupStrategySpecs: List<GroupStrategySpec> = listOf(
    GroupStrategySpec(
        id = GROUP_STRATEGY_SMART,
        title = "智能分流（绕过大陆）",
        shortLabel = "智能分流",
        badgeText = "默认 · 防跳 IP",
        badgeTone = SemanticTone.Emerald,
        summary = "先分流 AI / 流媒体与海外域名，再国内域名与 IP 直连，最后兜底代理",
        description = "全员纯手动 select（绝不使用 url-test 防跳 IP）。先匹配 AI、流媒体与常见海外域名，再判定中国高频域名与中国 IP (GEOIP,CN) 直连，其余流量由「漏网之鱼」兜底代理。",
        usesGeoIP = true,
        groupBadges = listOf(
            GroupBadgeSpec("节点选择", SemanticTone.Accent),
            GroupBadgeSpec("VPN 出口", SemanticTone.Violet),
            GroupBadgeSpec("AI 专用", SemanticTone.Emerald),
            GroupBadgeSpec("流媒体解锁", SemanticTone.Amber),
            GroupBadgeSpec("漏网之鱼", SemanticTone.Accent),
            GroupBadgeSpec("中文地区节点", SemanticTone.Neutral),
        ),
        routingSteps = listOf(
            RoutingFlowStep(
                stepNumber = 1,
                title = "VPN 内网与局域网",
                actionLabel = "优先路由",
                actionTone = SemanticTone.Violet,
                detail = "已启用 VPN 隧道内网规则与私有网段最先命中",
            ),
            RoutingFlowStep(
                stepNumber = 2,
                title = "AI 专用与流媒体域名",
                actionLabel = "专属分组",
                actionTone = SemanticTone.Emerald,
                detail = "AI 默认锁定非中港澳节点，流媒体默认跟随「节点选择」",
            ),
            RoutingFlowStep(
                stepNumber = 3,
                title = "常见海外主流域名",
                actionLabel = "节点选择",
                actionTone = SemanticTone.Accent,
                detail = "Google / GitHub / Telegram / X 等直走代理防 DNS 污染",
            ),
            RoutingFlowStep(
                stepNumber = 4,
                title = "中国高频域名与中国 IP",
                actionLabel = "直连",
                actionTone = SemanticTone.Emerald,
                detail = "内置国内高频域名 + .cn 与 GEOIP,CN 离线库精准直连",
            ),
            RoutingFlowStep(
                stepNumber = 5,
                title = "其余未命中流量兜底",
                actionLabel = "漏网之鱼",
                actionTone = SemanticTone.Accent,
                detail = "默认走「节点选择」代理，可在代理页随时一键切直连",
            ),
        ),
    ),
    GroupStrategySpec(
        id = GROUP_STRATEGY_FINE_GRAINED,
        title = "精细场景分流",
        shortLabel = "精细场景",
        badgeText = "多场景可控",
        badgeTone = SemanticTone.Accent,
        summary = "拆出开发谷歌 / 海外社交 / 苹果微软 / 国内直连 / 漏网之鱼独立策略组",
        description = "在绕过大陆白名单基础上提供更细粒度的纯手动 select 场景组，可单独指定开发谷歌、海外社交、苹果与微软及国内直连的出口，严格防跳 IP。",
        usesGeoIP = true,
        groupBadges = listOf(
            GroupBadgeSpec("节点选择", SemanticTone.Accent),
            GroupBadgeSpec("VPN 出口", SemanticTone.Violet),
            GroupBadgeSpec("AI 专用", SemanticTone.Emerald),
            GroupBadgeSpec("流媒体解锁", SemanticTone.Amber),
            GroupBadgeSpec("国际开发与谷歌", SemanticTone.Accent),
            GroupBadgeSpec("海外社交", SemanticTone.Violet),
            GroupBadgeSpec("苹果与微软", SemanticTone.Neutral),
            GroupBadgeSpec("国内直连", SemanticTone.Emerald),
            GroupBadgeSpec("漏网之鱼", SemanticTone.Accent),
            GroupBadgeSpec("中文地区节点", SemanticTone.Neutral),
        ),
        routingSteps = listOf(
            RoutingFlowStep(
                stepNumber = 1,
                title = "VPN 内网与局域网",
                actionLabel = "优先路由",
                actionTone = SemanticTone.Violet,
                detail = "已启用 VPN 隧道内网规则与私有网段最先命中",
            ),
            RoutingFlowStep(
                stepNumber = 2,
                title = "AI / 流媒体 / 社交 / 开发谷歌",
                actionLabel = "独立场景组",
                actionTone = SemanticTone.Accent,
                detail = "AI 默认锁定非中港澳节点，其余默认联动「节点选择」且可单独改选",
            ),
            RoutingFlowStep(
                stepNumber = 3,
                title = "苹果与微软服务",
                actionLabel = "默认直连",
                actionTone = SemanticTone.Neutral,
                detail = "Apple / iCloud / Microsoft / OneDrive 默认直连，遇慢可一键切代理",
            ),
            RoutingFlowStep(
                stepNumber = 4,
                title = "其他海外常见域名",
                actionLabel = "节点选择",
                actionTone = SemanticTone.Accent,
                detail = "Wikipedia、海外资讯与常用工具站优先直走主代理出口",
            ),
            RoutingFlowStep(
                stepNumber = 5,
                title = "中国高频域名与中国 IP",
                actionLabel = "国内直连",
                actionTone = SemanticTone.Emerald,
                detail = "国内高频域名 + .cn 与 GEOIP,CN 统一归入「国内直连」（默认 DIRECT）",
            ),
            RoutingFlowStep(
                stepNumber = 6,
                title = "其余未命中流量兜底",
                actionLabel = "漏网之鱼",
                actionTone = SemanticTone.Accent,
                detail = "默认走「节点选择」兜底代理，可在代理页自由切换直连或指定节点",
            ),
        ),
    ),
    GroupStrategySpec(
        id = GROUP_STRATEGY_OVERSEAS_ONLY,
        title = "仅代理海外（黑名单）",
        shortLabel = "仅海外",
        badgeText = "省流黑名单",
        badgeTone = SemanticTone.Amber,
        summary = "仅 AI / 流媒体与常见海外主流域名走代理，其余全部兜底直连",
        description = "全员纯手动 select 黑名单分流：仅对明确收录的 AI、流媒体与常见海外主流域名启用代理，其余所有流量直接直连，最省节点流量且零误伤小众国内应用。",
        usesGeoIP = false,
        groupBadges = listOf(
            GroupBadgeSpec("节点选择", SemanticTone.Accent),
            GroupBadgeSpec("VPN 出口", SemanticTone.Violet),
            GroupBadgeSpec("AI 专用", SemanticTone.Emerald),
            GroupBadgeSpec("流媒体解锁", SemanticTone.Amber),
            GroupBadgeSpec("中文地区节点", SemanticTone.Neutral),
        ),
        routingSteps = listOf(
            RoutingFlowStep(
                stepNumber = 1,
                title = "VPN 内网与局域网",
                actionLabel = "优先路由",
                actionTone = SemanticTone.Violet,
                detail = "已启用 VPN 隧道内网规则与私有网段最先命中",
            ),
            RoutingFlowStep(
                stepNumber = 2,
                title = "AI 专用与流媒体域名",
                actionLabel = "专属分组",
                actionTone = SemanticTone.Emerald,
                detail = "AI 平台与国际流媒体命中专属纯手动分组",
            ),
            RoutingFlowStep(
                stepNumber = 3,
                title = "常见海外主流域名",
                actionLabel = "节点选择",
                actionTone = SemanticTone.Accent,
                detail = "Google / GitHub / Telegram / X / Reddit / Wikipedia 等走主出口",
            ),
            RoutingFlowStep(
                stepNumber = 4,
                title = "其余全部未命中流量",
                actionLabel = "兜底直连",
                actionTone = SemanticTone.Emerald,
                detail = "免 GeoIP 触发解析，其余国内与未知流量一律由本地网络直连",
            ),
        ),
    ),
    GroupStrategySpec(
        id = GROUP_STRATEGY_MINIMAL,
        title = "精简绕过大陆",
        shortLabel = "精简分流",
        badgeText = "极简胶囊",
        badgeTone = SemanticTone.Neutral,
        summary = "仅保留节点选择与地区组，后台自动国内直连、海外与兜底代理",
        description = "面向追求极致简洁界面的纯手动 select 策略：代理页仅展示「节点选择」与中文地区组，后台仍完整保留常见海外防污染、国内域名与 GEOIP,CN 直连和兜底代理。",
        usesGeoIP = true,
        groupBadges = listOf(
            GroupBadgeSpec("节点选择", SemanticTone.Accent),
            GroupBadgeSpec("VPN 出口", SemanticTone.Violet),
            GroupBadgeSpec("中文地区节点", SemanticTone.Neutral),
        ),
        routingSteps = listOf(
            RoutingFlowStep(
                stepNumber = 1,
                title = "VPN 内网与局域网",
                actionLabel = "优先路由",
                actionTone = SemanticTone.Violet,
                detail = "已启用 VPN 隧道内网规则与私有网段最先命中",
            ),
            RoutingFlowStep(
                stepNumber = 2,
                title = "常见海外必代理域名",
                actionLabel = "节点选择",
                actionTone = SemanticTone.Accent,
                detail = "AI / 流媒体 / 社媒与开发谷歌等主流海外站直走主出口防污染",
            ),
            RoutingFlowStep(
                stepNumber = 3,
                title = "中国高频域名与中国 IP",
                actionLabel = "直连",
                actionTone = SemanticTone.Emerald,
                detail = "内置国内高频域名 + .cn 与 GEOIP,CN 离线库自动直连",
            ),
            RoutingFlowStep(
                stepNumber = 4,
                title = "其余未命中流量兜底",
                actionLabel = "节点选择",
                actionTone = SemanticTone.Accent,
                detail = "所有海外长尾与未匹配流量统一由「节点选择」代理",
            ),
        ),
    ),
    GroupStrategySpec(
        id = GROUP_STRATEGY_SUBSCRIPTION,
        title = "订阅原始分组",
        shortLabel = "订阅原分组",
        badgeText = "保留模板",
        badgeTone = SemanticTone.Accent,
        summary = "保留订阅 YAML 原有策略组与离线安全规则，并前置注入 VPN 路由",
        description = "保留所选订阅源原有的分组结构（含自动测速组）与离线安全规则，并自动前置注入已启用的 VPN 内网分流规则与「VPN 出口」。",
        usesGeoIP = true,
        groupBadges = emptyList(),
        routingSteps = emptyList(),
    ),
)

private val GroupStrategySpecById: Map<String, GroupStrategySpec> =
    AllGroupStrategySpecs.associateBy { it.id }

fun normalizeGroupStrategy(raw: String): String {
    val norm = raw.trim().lowercase()
    return if (norm in GroupStrategySpecById) norm else GROUP_STRATEGY_SMART
}

fun groupStrategySpecOf(raw: String): GroupStrategySpec {
    return GroupStrategySpecById[normalizeGroupStrategy(raw)] ?: AllGroupStrategySpecs.first()
}
