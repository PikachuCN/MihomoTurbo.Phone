package com.mihomoturbo.phone.ui.diagnostics

import com.mihomoturbo.phone.core.AIUnlock
import com.mihomoturbo.phone.core.ExitIPInfo
import com.mihomoturbo.phone.core.ExitIPProfileSlot
import com.mihomoturbo.phone.core.ExitRiskReport
import com.mihomoturbo.phone.core.ProxyGroupView
import com.mihomoturbo.phone.core.RouteMatchInfo
import com.mihomoturbo.phone.core.SiteConnectivityReport
import com.mihomoturbo.phone.core.SiteRouteItem
import com.mihomoturbo.phone.core.StreamingReport
import com.mihomoturbo.phone.core.StreamingUnlock
import com.mihomoturbo.phone.core.UnlockStatus
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.components.cleanNodeDisplayName
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 语义标签与色调配对（纯数据模型，便于 JVM 单元测试）。
 */
data class LabelTone(
    val label: String,
    val tone: SemanticTone,
)

/**
 * 网站分流分类元数据。
 */
data class SiteCategoryMeta(
    val key: String,
    val label: String,
    val order: Int,
)

val SITE_CATEGORY_METAS: List<SiteCategoryMeta> = listOf(
    SiteCategoryMeta("domestic", "国内直连", 1),
    SiteCategoryMeta("overseas", "海外通用", 2),
    SiteCategoryMeta("social_dev", "开发与社交", 3),
    SiteCategoryMeta("ai", "AI 服务", 4),
    SiteCategoryMeta("streaming", "流媒体", 5),
    SiteCategoryMeta("custom", "自定义", 6),
)

private val SITE_CATEGORY_MAP: Map<String, SiteCategoryMeta> =
    SITE_CATEGORY_METAS.associateBy { it.key }

fun formatSiteCategoryLabel(category: String): String {
    return SITE_CATEGORY_MAP[category.trim().lowercase()]?.label ?: "其他"
}

fun siteCategoryOrder(category: String): Int {
    return SITE_CATEGORY_MAP[category.trim().lowercase()]?.order ?: 99
}

private val ISO_COUNTRY_NAMES_ZH: Map<String, String> = mapOf(
    "HK" to "香港",
    "TW" to "台湾",
    "MO" to "澳门",
    "CN" to "中国",
    "JP" to "日本",
    "SG" to "新加坡",
    "US" to "美国",
    "KR" to "韩国",
    "GB" to "英国",
    "UK" to "英国",
    "DE" to "德国",
    "FR" to "法国",
    "NL" to "荷兰",
    "CA" to "加拿大",
    "AU" to "澳大利亚",
    "NZ" to "新西兰",
    "MY" to "马来西亚",
    "TH" to "泰国",
    "VN" to "越南",
    "PH" to "菲律宾",
    "ID" to "印度尼西亚",
    "IN" to "印度",
    "CH" to "瑞士",
    "SE" to "瑞典",
    "FI" to "芬兰",
    "NO" to "挪威",
    "IE" to "爱尔兰",
    "IT" to "意大利",
    "ES" to "西班牙",
    "PT" to "葡萄牙",
    "PL" to "波兰",
    "AT" to "奥地利",
    "BE" to "比利时",
    "CZ" to "捷克",
    "HU" to "匈牙利",
    "RO" to "罗马尼亚",
    "DK" to "丹麦",
    "TR" to "土耳其",
    "RU" to "俄罗斯",
    "UA" to "乌克兰",
    "AE" to "阿联酋",
    "IL" to "以色列",
    "SA" to "沙特阿拉伯",
    "MX" to "墨西哥",
    "BR" to "巴西",
    "AR" to "阿根廷",
    "CL" to "智利",
    "CO" to "哥伦比亚",
    "ZA" to "南非",
    "NG" to "尼日利亚",
    "EG" to "埃及",
    "LU" to "卢森堡",
    "IS" to "冰岛",
    "GR" to "希腊",
    "BG" to "保加利亚",
    "EE" to "爱沙尼亚",
    "LV" to "拉脱维亚",
    "LT" to "立陶宛",
    "SK" to "斯洛伐克",
    "SI" to "斯洛文尼亚",
    "HR" to "克罗地亚",
    "RS" to "塞尔维亚",
    "KZ" to "哈萨克斯坦",
    "KH" to "柬埔寨",
    "PK" to "巴基斯坦",
)

private val IPV4_INLINE_REGEX = Regex("""\b(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})\b""")

/**
 * 出口 IP 隐私打码：
 * - IPv4 隐藏后两段（如 104.28.12.34 -> 104.28.*.*）
 * - IPv6 隐藏中后段（如 2606:4700:4700::1111 -> 2606:4700:****:****）
 * - 支持带 CIDR 后缀的地址（保留 /prefix）
 */
fun maskIpAddress(ip: String, masked: Boolean): String {
    val clean = ip.trim()
    if (clean.isEmpty()) return "--"
    if (!masked) return clean

    val slashIdx = clean.indexOf('/')
    val hostPart = if (slashIdx > 0) clean.substring(0, slashIdx) else clean
    val suffixPart = if (slashIdx > 0) clean.substring(slashIdx) else ""

    val ipv4Parts = hostPart.split('.')
    if (ipv4Parts.size == 4 && ipv4Parts.all { part ->
            val n = part.toIntOrNull()
            n != null && n in 0..255
        }
    ) {
        return "${ipv4Parts[0]}.${ipv4Parts[1]}.*.*$suffixPart"
    }

    if (hostPart.contains(':')) {
        val segments = hostPart.split(':')
        val firstNonEmpty = segments.filter { it.isNotEmpty() }
        val maskedHost = when {
            segments.size >= 2 && segments[0].isNotEmpty() && segments[1].isNotEmpty() ->
                "${segments[0]}:${segments[1]}:****:****"
            firstNonEmpty.size >= 2 ->
                "${firstNonEmpty[0]}:${firstNonEmpty[1]}:****:****"
            firstNonEmpty.size == 1 ->
                "${firstNonEmpty[0]}:****"
            else ->
                "****:****"
        }
        return "$maskedHost$suffixPart"
    }

    if (hostPart.length <= 4) return "****$suffixPart"
    val visible = (hostPart.length / 2).coerceAtMost(6)
    return "${hostPart.substring(0, visible)}****$suffixPart"
}

/**
 * 对一段中文提示文本中内嵌的 IPv4 地址进行隐私打码。
 */
fun maskIpInText(text: String, masked: Boolean): String {
    if (!masked || text.isBlank()) return text
    return IPV4_INLINE_REGEX.replace(text) { m ->
        val a = m.groupValues[1].toIntOrNull() ?: return@replace m.value
        val b = m.groupValues[2].toIntOrNull() ?: return@replace m.value
        val c = m.groupValues[3].toIntOrNull() ?: return@replace m.value
        val d = m.groupValues[4].toIntOrNull() ?: return@replace m.value
        if (a in 0..255 && b in 0..255 && c in 0..255 && d in 0..255) {
            "$a.$b.*.*"
        } else {
            m.value
        }
    }
}

/**
 * 解析中文国家/地区名称（优先 countryNameZh，其次 ISO 二位码查表，最后英文回退）。
 */
fun resolveCountryNameZh(
    countryCode: String,
    countryNameZh: String = "",
    fallbackName: String = "",
): String {
    val directZh = countryNameZh.trim()
    if (directZh.isNotEmpty()) return directZh
    val cc = countryCode.trim().uppercase(Locale.US)
    if (cc.isNotEmpty()) {
        ISO_COUNTRY_NAMES_ZH[cc]?.let { return it }
    }
    val fb = fallbackName.trim()
    if (fb.isNotEmpty()) return fb
    return cc.ifEmpty { "未知地区" }
}

/**
 * 格式化「国家/地区 · 城市」展示文本，避免重复前缀。
 */
fun formatCountryWithCity(
    countryCode: String,
    countryNameZh: String = "",
    countryName: String = "",
    city: String = "",
): String {
    val base = resolveCountryNameZh(countryCode, countryNameZh, countryName)
    val cleanCity = city.trim()
    if (cleanCity.isEmpty()) return base
    val cc = countryCode.trim().uppercase(Locale.US)
    if (cc == "CN") {
        val stripped = cleanCity.removePrefix("中国").trimStart(' ', '·', '-', '/')
        return if (stripped.isNotEmpty()) "中国 · $stripped" else "中国"
    }
    if (cleanCity.equals(base, ignoreCase = true)) return base
    return "$base · $cleanCity"
}

/**
 * 格式化平台解锁区域（优先 regionZh，其次二位国家码查表）。
 */
fun formatUnlockRegion(region: String, regionZh: String = ""): String {
    val zh = regionZh.trim()
    if (zh.isNotEmpty()) return zh
    val raw = region.trim()
    if (raw.isEmpty()) return ""
    val upper = raw.uppercase(Locale.US)
    if (upper.length == 2) {
        ISO_COUNTRY_NAMES_ZH[upper]?.let { return it }
    }
    return upper
}

/**
 * 出口 IP 类型画像徽章映射。
 */
fun formatExitIpTypeBadge(info: ExitIPInfo): LabelTone {
    val t = info.ipType.trim().lowercase(Locale.US)
    return when {
        info.isResidential || t == "residential" -> LabelTone("家宽住宅", SemanticTone.Emerald)
        info.isNative && !info.isDatacenter -> LabelTone("原生 IP", SemanticTone.Emerald)
        t == "isp" -> LabelTone("ISP 商宽", SemanticTone.Accent)
        info.isBroadcast -> LabelTone("广播 IP", SemanticTone.Amber)
        info.isDatacenter || t == "datacenter" -> LabelTone("机房 IP", SemanticTone.Neutral)
        info.isMobile -> LabelTone("移动蜂窝", SemanticTone.Emerald)
        else -> LabelTone("常规 IP", SemanticTone.Neutral)
    }
}

/**
 * 综合风控判定视觉语义映射。
 */
fun formatVerdictVisual(verdict: String): LabelTone {
    return when (verdict.trim().lowercase(Locale.US)) {
        "safe" -> LabelTone("安全可用", SemanticTone.Emerald)
        "caution" -> LabelTone("谨慎使用", SemanticTone.Amber)
        "high_risk" -> LabelTone("高风险", SemanticTone.Rose)
        else -> LabelTone("待评估", SemanticTone.Neutral)
    }
}

/**
 * IP 风险等级中文映射（兼容 ExitRiskReport 的 low/medium/high 与 ExitIPInfo 的 very_low/low/elevated/high/very_high）。
 */
fun formatRiskLevelLabel(riskLevel: String): LabelTone {
    return when (riskLevel.trim().lowercase(Locale.US)) {
        "very_low" -> LabelTone("极低风险", SemanticTone.Emerald)
        "low" -> LabelTone("低风险", SemanticTone.Emerald)
        "medium", "elevated" -> LabelTone("中风险", SemanticTone.Amber)
        "high" -> LabelTone("高风险", SemanticTone.Rose)
        "very_high" -> LabelTone("极高风险", SemanticTone.Rose)
        else -> LabelTone("未知", SemanticTone.Neutral)
    }
}

/**
 * AI / 流媒体解锁状态文案与语义色调映射。
 */
fun formatUnlockStatus(status: UnlockStatus, isStreaming: Boolean = false): LabelTone {
    return when (status.status.trim().lowercase(Locale.US)) {
        "unlocked", "full", "available" -> LabelTone(
            label = if (isStreaming) "完整解锁" else "可用",
            tone = SemanticTone.Emerald,
        )
        "originals_only", "originals" -> LabelTone("仅自制剧", SemanticTone.Amber)
        "unsupported" -> LabelTone("地区受限", SemanticTone.Amber)
        "blocked", "denied" -> LabelTone("已封禁", SemanticTone.Rose)
        "error", "timeout" -> LabelTone("连接异常", SemanticTone.Rose)
        "skipped" -> LabelTone("已跳过", SemanticTone.Neutral)
        else -> LabelTone("未检测", SemanticTone.Neutral)
    }
}

/**
 * 格式化路由动作标签。
 */
fun formatRouteActionBadge(action: String): LabelTone {
    return when (action.trim().lowercase(Locale.US)) {
        "direct" -> LabelTone("直连", SemanticTone.Emerald)
        "proxy" -> LabelTone("代理", SemanticTone.Accent)
        "reject" -> LabelTone("拦截", SemanticTone.Rose)
        else -> LabelTone("未知", SemanticTone.Neutral)
    }
}

/**
 * 格式化代理模式中文名。
 */
fun formatProxyModeLabel(mode: String): String {
    return when (mode.trim().lowercase(Locale.US)) {
        "rule" -> "规则模式"
        "global" -> "全局模式"
        "direct" -> "直连模式"
        else -> "未运行"
    }
}

/**
 * 格式化延迟（毫秒 / 秒）。
 */
fun formatDiagLatencyMs(latencyMs: Double): String {
    if (!latencyMs.isFinite() || latencyMs <= 0.0) return ""
    return if (latencyMs < 1000.0) {
        "${latencyMs.roundToInt()} ms"
    } else {
        String.format(Locale.US, "%.2f s", latencyMs / 1000.0)
    }
}

/**
 * 格式化检测总耗时。
 */
fun formatDiagDurationMs(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    return if (durationMs < 1000L) {
        "$durationMs ms"
    } else {
        String.format(Locale.US, "%.1f s", durationMs / 1000.0)
    }
}

/**
 * 找出所有类型为手动 select 且包含指定节点的可一键应用策略组，
 * 优先排序「节点选择」「AI 专用」「流媒体解锁」「VPN 出口」。
 */
fun resolveApplicableGroupsForNode(
    groups: List<ProxyGroupView>,
    proxyName: String,
): List<ProxyGroupView> {
    val target = proxyName.trim()
    if (target.isEmpty() || groups.isEmpty()) return emptyList()

    val priorityOrder = mapOf(
        "节点选择" to 0,
        "AI 专用" to 1,
        "流媒体解锁" to 2,
        "VPN 出口" to 3,
    )

    return groups
        .withIndex()
        .filter { (_, group) ->
            val type = group.type.trim().lowercase(Locale.US)
            val isManualSelect = type.isEmpty() || type == "selector" || type == "select"
            val containsNode = group.all.any { it == target } ||
                group.items.any { it.name == target }
            isManualSelect && containsNode
        }
        .sortedWith(
            compareBy<IndexedValue<ProxyGroupView>>(
                { priorityOrder[it.value.name] ?: 100 },
                { it.index },
            ),
        )
        .map { it.value }
}

/**
 * 当 active 模式下单站复测通过自定义探测接口返回后，依据预置站点的分流预期重新判定分流健康度，
 * 与 Go core/diagnostics/sites.go 的 evaluateSiteRouteHealth 保持 100% 一致。
 */
fun evaluatePresetRouteHealth(
    expectedRoute: String,
    route: RouteMatchInfo,
): Pair<String, String> {
    val mode = route.mode.trim().lowercase(Locale.US)
    val action = route.action.trim().lowercase(Locale.US)
    val expected = expectedRoute.trim().lowercase(Locale.US)

    if (action == "reject") {
        return "warn" to "命中拦截规则 (REJECT)"
    }
    return when (mode) {
        "global" -> when {
            expected == "direct" && action == "proxy" -> "info" to "全局模式走代理"
            action == "direct" -> "info" to "全局模式直连"
            else -> "normal" to "全局代理访问"
        }

        "direct" -> if (expected == "proxy") {
            "warn" to "当前处于直连模式"
        } else {
            "info" to "直连模式访问"
        }

        else -> when (expected) {
            "direct" -> if (action == "proxy") {
                "warn" to "提醒：国内站点走代理"
            } else {
                "normal" to "国内直连正常"
            }

            "proxy" -> if (action == "direct") {
                "warn" to "提醒：海外未走代理"
            } else {
                "normal" to "海外代理分流正常"
            }

            else -> "info" to if (action == "direct") "规则匹配直连" else "规则匹配代理"
        }
    }
}

/**
 * 选取出口报告当前默认展示的槽位（优先 aiSlotKey，其次 primarySlotKey，再次首个槽位）。
 */
fun resolveDefaultExitSlot(report: ExitRiskReport): ExitIPProfileSlot? {
    if (report.exitSlots.isEmpty()) return null
    if (report.aiSlotKey.isNotBlank()) {
        report.exitSlots.firstOrNull { it.slotKey == report.aiSlotKey }?.let { return it }
    }
    if (report.primarySlotKey.isNotBlank()) {
        report.exitSlots.firstOrNull { it.slotKey == report.primarySlotKey }?.let { return it }
    }
    return report.exitSlots.first()
}

/**
 * 格式化多槽位胶囊的简洁显示名。
 */
fun formatSlotPillLabel(slot: ExitIPProfileSlot): String {
    val roleLabel = slot.roles
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" / ")
    if (roleLabel.isNotEmpty()) return roleLabel
    return when (slot.slotKey.trim().lowercase(Locale.US)) {
        "main", "primary" -> "主出口"
        "ai" -> "AI 专用"
        "streaming" -> "流媒体解锁"
        "direct" -> "本机直连"
        else -> cleanNodeDisplayName(slot.proxyName).ifBlank { "当前出口" }
    }
}

data class PlatformStatusEntry(
    val key: String,
    val label: String,
    val status: UnlockStatus,
)

fun AIUnlock.asOrderedEntries(): List<PlatformStatusEntry> = listOf(
    PlatformStatusEntry("chatgpt", "ChatGPT", chatgpt),
    PlatformStatusEntry("claude", "Claude", claude),
    PlatformStatusEntry("gemini", "Gemini", gemini),
    PlatformStatusEntry("perplexity", "Perplexity", perplexity),
    PlatformStatusEntry("copilot", "Copilot", copilot),
)

fun StreamingUnlock.asOrderedEntries(): List<PlatformStatusEntry> = listOf(
    PlatformStatusEntry("netflix", "Netflix", netflix),
    PlatformStatusEntry("disneyPlus", "Disney+", disneyPlus),
    PlatformStatusEntry("youtube", "YouTube", youtube),
    PlatformStatusEntry("tiktok", "TikTok", tiktok),
    PlatformStatusEntry("spotify", "Spotify", spotify),
    PlatformStatusEntry("bilibiliHkmotw", "B站港澳台", bilibiliHkmotw),
)

/**
 * 生成干净无表情符号的结构化纯文本诊断报告，供一键复制分享；严格尊重隐私打码开关。
 */
fun buildDiagnosticsSummaryText(
    exitRiskReport: ExitRiskReport?,
    streamingReport: StreamingReport?,
    siteReport: SiteConnectivityReport?,
    maskIp: Boolean,
): String {
    if (exitRiskReport == null && streamingReport == null && siteReport == null) {
        return ""
    }

    val sb = StringBuilder()
    sb.appendLine("MihomoTurbo 出口与分流诊断报告")

    val targetLabel = exitRiskReport?.targetName?.ifBlank { null }
        ?: streamingReport?.targetName?.ifBlank { null }
        ?: siteReport?.targetName?.ifBlank { null }
        ?: "当前出口"
    sb.appendLine("检测目标: ${cleanNodeDisplayName(targetLabel)}")

    val generatedAt = exitRiskReport?.generatedAt?.ifBlank { null }
        ?: streamingReport?.generatedAt?.ifBlank { null }
        ?: siteReport?.generatedAt?.ifBlank { null }
    if (!generatedAt.isNullOrBlank()) {
        sb.appendLine("检测时间: $generatedAt")
    }

    if (exitRiskReport != null) {
        sb.appendLine()
        sb.appendLine("[出口 IP 与风险画像]")
        val verdict = formatVerdictVisual(exitRiskReport.verdict).label
        val score = exitRiskReport.purityScore.roundToInt().coerceIn(0, 100)
        val ipInfo = exitRiskReport.exitIp
        val ipDisplay = maskIpAddress(ipInfo.ip, maskIp)
        val locDisplay = formatCountryWithCity(
            countryCode = ipInfo.countryCode,
            countryNameZh = ipInfo.countryNameZh,
            countryName = ipInfo.countryName,
            city = ipInfo.city,
        )
        val ipType = formatExitIpTypeBadge(ipInfo).label
        val asnText = if (ipInfo.asn > 0L) "AS${ipInfo.asn}" else "--"
        val ispText = ipInfo.isp.ifBlank { ipInfo.org }.ifBlank { "--" }
        val antiJump = if (exitRiskReport.manualSelectSafe) "防跳 IP 稳定" else "存在跳 IP 风险"

        sb.appendLine("综合判定: $verdict (纯净度 $score/100) | $antiJump")
        sb.appendLine("出口 IP: $ipDisplay | 地区: $locDisplay | 类型: $ipType")
        sb.appendLine("自治域/运营商: $asnText · $ispText")

        if (exitRiskReport.exitSlots.size > 1) {
            sb.appendLine("多分组出口:")
            for (slot in exitRiskReport.exitSlots) {
                val role = formatSlotPillLabel(slot)
                val slotIp = maskIpAddress(slot.exitIp.ip, maskIp)
                val slotScore = slot.purityScore.roundToInt().coerceIn(0, 100)
                val slotNode = cleanNodeDisplayName(slot.proxyName)
                sb.appendLine("  - $role ($slotNode): $slotIp | 纯净度 $slotScore")
            }
        }

        if (exitRiskReport.riskTags.isNotEmpty()) {
            sb.appendLine("风控标签: ${exitRiskReport.riskTags.joinToString(", ")}")
        }
        if (exitRiskReport.positiveTags.isNotEmpty()) {
            sb.appendLine("正面特征: ${exitRiskReport.positiveTags.joinToString(", ")}")
        }

        sb.appendLine()
        sb.appendLine("[AI 平台解锁 (${exitRiskReport.aiUnlockedCount}/${exitRiskReport.aiTotalCount})]")
        for (entry in exitRiskReport.ai.asOrderedEntries()) {
            sb.appendLine("  - ${formatPlatformSummaryLine(entry, isStreaming = false)}")
        }

        if (exitRiskReport.suggestions.isNotEmpty()) {
            sb.appendLine("防风控建议:")
            for (tip in exitRiskReport.suggestions) {
                sb.appendLine("  - ${maskIpInText(tip, maskIp)}")
            }
        }
    }

    if (streamingReport != null) {
        sb.appendLine()
        sb.appendLine("[流媒体解锁 (${streamingReport.unlockedCount}/${streamingReport.totalCount})]")
        for (entry in streamingReport.streaming.asOrderedEntries()) {
            sb.appendLine("  - ${formatPlatformSummaryLine(entry, isStreaming = true)}")
        }
    }

    if (siteReport != null) {
        sb.appendLine()
        val modeLabel = formatProxyModeLabel(siteReport.proxyMode)
        sb.appendLine("[网站分流连通性 ($modeLabel)]")
        sb.appendLine(
            "总计 ${siteReport.totalCount} | 可达 ${siteReport.reachableCount} | 直连 ${siteReport.directCount} | 代理 ${siteReport.proxyCount} | 分流提醒 ${siteReport.warnCount}",
        )
        val abnormalItems = siteReport.items.filter { it.routeHealth == "warn" || !it.reachable }
        if (abnormalItems.isNotEmpty()) {
            sb.appendLine("重点关注站点:")
            for (item in abnormalItems) {
                val state = if (item.reachable) "可达" else "不可达"
                val action = formatRouteActionBadge(item.route.action).label
                val outbound = cleanNodeDisplayName(item.route.outbound).ifBlank { action }
                val note = item.routeNote.ifBlank { item.error }
                val suffix = if (note.isNotBlank()) " (${maskIpInText(note, maskIp)})" else ""
                sb.appendLine("  - ${item.name} [${item.host}]: $state | $action -> $outbound$suffix")
            }
        }
    }

    return sb.toString().trimEnd()
}

private fun formatPlatformSummaryLine(
    entry: PlatformStatusEntry,
    isStreaming: Boolean,
): String {
    val st = entry.status
    val statusLabel = formatUnlockStatus(st, isStreaming = isStreaming).label
    val region = formatUnlockRegion(st.region, st.regionZh)
    val latency = formatDiagLatencyMs(st.latencyMs)
    val parts = buildList {
        add(statusLabel)
        if (region.isNotEmpty()) add(region)
        if (latency.isNotEmpty()) add(latency)
        if (st.outbound.isNotBlank()) add("出口:${cleanNodeDisplayName(st.outbound)}")
    }
    return "${entry.label}: ${parts.joinToString(" · ")}"
}
