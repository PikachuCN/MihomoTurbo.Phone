package com.mihomoturbo.phone.ui.proxy

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mihomoturbo.phone.core.ProxyGroupView
import com.mihomoturbo.phone.core.ProxyItemView
import com.mihomoturbo.phone.data.AppStateHolder
import com.mihomoturbo.phone.data.AppUiState
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoDelayBadge
import com.mihomoturbo.phone.ui.components.MihomoEmptyState
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSearchBar
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.components.cleanNodeDisplayName
import com.mihomoturbo.phone.ui.components.formatMbps
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlinx.coroutines.launch

/**
 * 代理节点列表排序方式：默认序 / 按地区 / 按延迟 / 按速度。
 */
enum class ProxySortMode(val label: String) {
    DEFAULT("默认序"),
    REGION("按地区"),
    DELAY("按延迟"),
    SPEED("按速度"),
    ;

    fun next(): ProxySortMode = when (this) {
        DEFAULT -> REGION
        REGION -> DELAY
        DELAY -> SPEED
        SPEED -> DEFAULT
    }
}

/**
 * 「按地区」排序下的可折叠地区分组模型。
 */
internal data class ProxyRegionSection(
    val key: String,
    val title: String,
    val priority: Int,
    val items: List<ProxyItemView>,
    val hasSelected: Boolean,
    val flagEmoji: String = "",
)

private data class RegionCountryMeta(
    val code: String,
    val nameZh: String,
    val priority: Int,
)

private data class RegionBucketKey(
    val key: String,
    val title: String,
    val priority: Int,
)

private const val PRIORITY_UNKNOWN_COUNTRY = 100
private const val PRIORITY_GROUP = 950
private const val PRIORITY_VPN = 960
private const val PRIORITY_OTHER = 980
private const val PRIORITY_BUILTIN = 990

private const val SECTION_KEY_GROUP = "__GROUP__"
private const val SECTION_KEY_VPN = "__VPN__"
private const val SECTION_KEY_OTHER = "__OTHER__"
private const val SECTION_KEY_BUILTIN = "__BUILTIN__"

// 与 Go core/model/types.go 完全一致的常用国家地区中文名与显示优先序
private val KNOWN_COUNTRIES: Map<String, RegionCountryMeta> = listOf(
    RegionCountryMeta("HK", "香港", 1),
    RegionCountryMeta("TW", "台湾", 2),
    RegionCountryMeta("JP", "日本", 3),
    RegionCountryMeta("SG", "新加坡", 4),
    RegionCountryMeta("US", "美国", 5),
    RegionCountryMeta("KR", "韩国", 6),
    RegionCountryMeta("GB", "英国", 7),
    RegionCountryMeta("DE", "德国", 8),
    RegionCountryMeta("FR", "法国", 9),
    RegionCountryMeta("NL", "荷兰", 10),
    RegionCountryMeta("CA", "加拿大", 11),
    RegionCountryMeta("AU", "澳大利亚", 12),
    RegionCountryMeta("MO", "澳门", 13),
    RegionCountryMeta("MY", "马来西亚", 14),
    RegionCountryMeta("TH", "泰国", 15),
    RegionCountryMeta("VN", "越南", 16),
    RegionCountryMeta("PH", "菲律宾", 17),
    RegionCountryMeta("ID", "印度尼西亚", 18),
    RegionCountryMeta("IN", "印度", 19),
    RegionCountryMeta("CH", "瑞士", 20),
    RegionCountryMeta("SE", "瑞典", 21),
    RegionCountryMeta("FI", "芬兰", 22),
    RegionCountryMeta("NO", "挪威", 23),
    RegionCountryMeta("IE", "爱尔兰", 24),
    RegionCountryMeta("IT", "意大利", 25),
    RegionCountryMeta("ES", "西班牙", 26),
    RegionCountryMeta("PT", "葡萄牙", 27),
    RegionCountryMeta("PL", "波兰", 28),
    RegionCountryMeta("AT", "奥地利", 29),
    RegionCountryMeta("BE", "比利时", 30),
    RegionCountryMeta("CZ", "捷克", 31),
    RegionCountryMeta("HU", "匈牙利", 32),
    RegionCountryMeta("RO", "罗马尼亚", 33),
    RegionCountryMeta("DK", "丹麦", 34),
    RegionCountryMeta("TR", "土耳其", 35),
    RegionCountryMeta("RU", "俄罗斯", 36),
    RegionCountryMeta("UA", "乌克兰", 37),
    RegionCountryMeta("AE", "阿联酋", 38),
    RegionCountryMeta("IL", "以色列", 39),
    RegionCountryMeta("SA", "沙特阿拉伯", 40),
    RegionCountryMeta("NZ", "新西兰", 41),
    RegionCountryMeta("MX", "墨西哥", 42),
    RegionCountryMeta("BR", "巴西", 43),
    RegionCountryMeta("AR", "阿根廷", 44),
    RegionCountryMeta("CL", "智利", 45),
    RegionCountryMeta("CO", "哥伦比亚", 46),
    RegionCountryMeta("ZA", "南非", 47),
    RegionCountryMeta("NG", "尼日利亚", 48),
    RegionCountryMeta("EG", "埃及", 49),
    RegionCountryMeta("LU", "卢森堡", 50),
    RegionCountryMeta("IS", "冰岛", 51),
    RegionCountryMeta("GR", "希腊", 52),
    RegionCountryMeta("BG", "保加利亚", 53),
    RegionCountryMeta("EE", "爱沙尼亚", 54),
    RegionCountryMeta("LV", "拉脱维亚", 55),
    RegionCountryMeta("LT", "立陶宛", 56),
    RegionCountryMeta("SK", "斯洛伐克", 57),
    RegionCountryMeta("SI", "斯洛文尼亚", 58),
    RegionCountryMeta("HR", "克罗地亚", 59),
    RegionCountryMeta("RS", "塞尔维亚", 60),
    RegionCountryMeta("KZ", "哈萨克斯坦", 61),
    RegionCountryMeta("KH", "柬埔寨", 62),
    RegionCountryMeta("PK", "巴基斯坦", 63),
    RegionCountryMeta("AQ", "南极洲", 80),
    RegionCountryMeta("CN", "中国", 90),
).associateBy { it.code }

private val KNOWN_COUNTRIES_BY_NAME: Map<String, RegionCountryMeta> =
    KNOWN_COUNTRIES.values.associateBy { it.nameZh }

private val VPN_PROTOCOL_TYPES = setOf(
    "wireguard",
    "tailscale",
    "easytier",
    "zerotier",
    "openvpn",
    "ssh",
    "masque",
    "trusttunnel",
)

private val PROTOCOL_SEARCH_ALIASES = mapOf(
    "HY2" to "hy2 hysteria2 hysteria",
    "HY" to "hy hysteria",
    "SS" to "ss shadowsocks",
    "SSR" to "ssr shadowsocksr",
    "WG" to "wg wireguard vpn",
    "VLESS" to "vless reality vision",
    "VMESS" to "vmess",
    "TROJAN" to "trojan",
    "TUIC" to "tuic",
    "ANYTLS" to "anytls",
    "TAILSCALE" to "tailscale ts vpn",
    "EASYTIER" to "easytier et vpn",
    "ZEROTIER" to "zerotier zt vpn",
    "OPENVPN" to "openvpn ovpn vpn",
    "SSH" to "ssh vpn",
    "MASQUE" to "masque warp vpn",
    "TRUSTTUNNEL" to "trusttunnel vpn",
    "链式" to "chain dialer 链式 中转",
)

internal fun isSelectorGroup(group: ProxyGroupView): Boolean {
    val type = group.type.trim().lowercase()
    return type.isEmpty() || type == "selector" || type == "select"
}

internal fun resolveItemDisplayName(item: ProxyItemView): String {
    val preferred = item.displayName.trim().ifEmpty { item.name }
    return cleanNodeDisplayName(preferred)
}

private fun normalizeCountryCode(code: String): String {
    val c = code.trim().uppercase()
    return when (c) {
        "", "UN", "UNKNOWN", "ZZ", "XX", "PRIVATE", "LAN", "--", "N/A" -> ""
        "UK" -> "GB"
        else -> c
    }
}

internal fun resolveCountryLabelZh(item: ProxyItemView): String {
    val kind = item.kind.trim().lowercase()
    if (kind == "builtin" || kind == "group") return ""
    val normalizedCode = normalizeCountryCode(item.countryCode)
    if (normalizedCode.isNotEmpty()) {
        KNOWN_COUNTRIES[normalizedCode]?.let { return it.nameZh }
    }
    val name = cleanNodeDisplayName(item.countryName)
    if (name.isEmpty() || name == "未知" || name == "未识别" || name == "其他地区") return ""
    // 避免裸露 2 位纯 ASCII 国家代码；若是已知 ISO 代码则转为中文地区名
    if (name.length == 2 && name.all { it.isLetter() && it.code < 128 }) {
        return KNOWN_COUNTRIES[normalizeCountryCode(name)]?.nameZh.orEmpty()
    }
    return name
}

internal fun resolveCountryCode(item: ProxyItemView): String {
    val kind = item.kind.trim().lowercase()
    if (kind == "builtin" || kind == "group") return ""
    val normalizedCode = normalizeCountryCode(item.countryCode)
    if (normalizedCode.isNotEmpty()) return normalizedCode
    val zhLabel = resolveCountryLabelZh(item)
    if (zhLabel.isNotEmpty()) {
        KNOWN_COUNTRIES_BY_NAME[zhLabel]?.let { return it.code }
    }
    val rawName = cleanNodeDisplayName(item.countryName)
    if (rawName.length == 2 && rawName.all { it.isLetter() && it.code < 128 }) {
        return normalizeCountryCode(rawName)
    }
    return ""
}

internal fun countryCodeToFlagEmoji(code: String): String {
    val normalized = normalizeCountryCode(code)
    if (normalized.length != 2 || !normalized.all { it in 'A'..'Z' }) return ""
    val first = 0x1F1E6 + (normalized[0].code - 'A'.code)
    val second = 0x1F1E6 + (normalized[1].code - 'A'.code)
    return String(Character.toChars(first)) + String(Character.toChars(second))
}

internal fun resolveCountryFlagEmoji(item: ProxyItemView): String {
    return countryCodeToFlagEmoji(resolveCountryCode(item))
}

internal fun resolveShortProtocol(item: ProxyItemView): String {
    val explicit = item.shortProtocol.trim()
    if (explicit.isNotEmpty()) return explicit
    val kind = item.kind.trim().lowercase()
    if (kind == "chain") return "链式"
    if (kind == "group") return "策略组"
    if (kind == "builtin") return "内置"
    return when (val raw = item.type.trim().uppercase()) {
        "HYSTERIA2" -> "HY2"
        "HYSTERIA" -> "HY"
        "SHADOWSOCKS" -> "SS"
        "SHADOWSOCKSR" -> "SSR"
        "WIREGUARD" -> "WG"
        "SELECTOR" -> "策略组"
        "URLTEST" -> "自动"
        "DIRECT" -> "直连"
        "REJECT" -> "拦截"
        "" -> if (kind == "vpn") "VPN" else ""
        else -> raw
    }
}

internal fun isVpnOrChainItem(item: ProxyItemView): Boolean {
    val kind = item.kind.trim().lowercase()
    val type = item.type.trim().lowercase()
    return kind == "vpn" || kind == "chain" || type in VPN_PROTOCOL_TYPES
}

internal fun effectiveSpeedMbps(item: ProxyItemView): Double {
    return when {
        item.downloadMbps > 0.0 -> item.downloadMbps
        item.realPeakDownloadMbps > 0.0 -> item.realPeakDownloadMbps
        else -> 0.0
    }
}

internal fun effectiveDelayForSort(item: ProxyItemView): Int {
    if (item.delayMs > 0) return item.delayMs
    if (item.kind.equals("builtin", ignoreCase = true)) return 999_998
    if (item.delayMs < 0) return 999_999
    return 999_997
}

private fun classifyRegionBucket(item: ProxyItemView): RegionBucketKey {
    val kind = item.kind.trim().lowercase()
    if (kind == "group") {
        return RegionBucketKey(SECTION_KEY_GROUP, "策略组", PRIORITY_GROUP)
    }
    if (kind == "builtin") {
        return RegionBucketKey(SECTION_KEY_BUILTIN, "内置选项", PRIORITY_BUILTIN)
    }

    val normalizedCode = normalizeCountryCode(item.countryCode)
    if (normalizedCode.isNotEmpty()) {
        KNOWN_COUNTRIES[normalizedCode]?.let { meta ->
            return RegionBucketKey(meta.code, meta.nameZh, meta.priority)
        }
    }

    val zhLabel = resolveCountryLabelZh(item)
    if (zhLabel.isNotEmpty()) {
        KNOWN_COUNTRIES_BY_NAME[zhLabel]?.let { meta ->
            return RegionBucketKey(meta.code, meta.nameZh, meta.priority)
        }
        return RegionBucketKey(
            key = normalizedCode.ifEmpty { zhLabel },
            title = zhLabel,
            priority = PRIORITY_UNKNOWN_COUNTRY,
        )
    }

    if (normalizedCode.isNotEmpty()) {
        return RegionBucketKey(
            key = normalizedCode,
            title = normalizedCode,
            priority = PRIORITY_UNKNOWN_COUNTRY,
        )
    }

    if (kind == "vpn") {
        return RegionBucketKey(SECTION_KEY_VPN, "VPN 隧道", PRIORITY_VPN)
    }
    return RegionBucketKey(SECTION_KEY_OTHER, "其他地区", PRIORITY_OTHER)
}

/**
 * 将代理节点按国家/地区（以及策略组 / VPN 隧道 / 其他地区 / 内置选项）分组：
 * - 包含已选中节点的分组置顶，其余分组按常用地区优先序升序、其次标题排序。
 * - 分组内已选中节点置顶，其余按延迟从低到高排序（已测速升序 -> 未测速保持原序 -> 内置 -> 超时沉底）。
 */
internal fun groupProxyItemsByRegion(items: List<ProxyItemView>): List<ProxyRegionSection> {
    if (items.isEmpty()) return emptyList()

    class MutableBucket(
        val key: String,
        var title: String,
        val priority: Int,
        val list: MutableList<ProxyItemView> = mutableListOf(),
    )

    val buckets = LinkedHashMap<String, MutableBucket>()
    for (item in items) {
        val bucketKey = classifyRegionBucket(item)
        val bucket = buckets.getOrPut(bucketKey.key) {
            MutableBucket(
                key = bucketKey.key,
                title = bucketKey.title,
                priority = bucketKey.priority,
            )
        }
        // 同键下若后续条目带有中文地区名，则优先替代 2 位国家代码标题
        if (bucket.title == bucket.key && bucketKey.title != bucketKey.key) {
            bucket.title = bucketKey.title
        }
        bucket.list.add(item)
    }

    return buckets.values
        .map { bucket ->
            val sortedItems = bucket.list.sortedWith(
                compareByDescending<ProxyItemView> { it.selected }
                    .thenBy { effectiveDelayForSort(it) },
            )
            ProxyRegionSection(
                key = bucket.key,
                title = bucket.title,
                priority = bucket.priority,
                items = sortedItems,
                hasSelected = sortedItems.any { it.selected },
                flagEmoji = countryCodeToFlagEmoji(bucket.key),
            )
        }
        .sortedWith(
            compareByDescending<ProxyRegionSection> { it.hasSelected }
                .thenBy { it.priority }
                .thenBy { it.title },
        )
}

private fun filterProxyItems(
    items: List<ProxyItemView>,
    query: String,
): List<ProxyItemView> {
    val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return items
    return items.filter { item ->
        val proto = resolveShortProtocol(item)
        val alias = PROTOCOL_SEARCH_ALIASES[proto.uppercase()].orEmpty()
        val haystack = buildString {
            append(item.name).append(' ')
            append(item.displayName).append(' ')
            append(resolveItemDisplayName(item)).append(' ')
            append(item.type).append(' ')
            append(proto).append(' ')
            append(alias).append(' ')
            append(item.countryCode).append(' ')
            append(item.countryName).append(' ')
            append(resolveCountryLabelZh(item))
        }.lowercase()
        tokens.all { token -> haystack.contains(token) }
    }
}

private fun sortProxyItems(
    filtered: List<ProxyItemView>,
    sortMode: ProxySortMode,
): List<ProxyItemView> {
    return when (sortMode) {
        ProxySortMode.DEFAULT -> filtered.sortedByDescending { it.selected }
        ProxySortMode.REGION -> groupProxyItemsByRegion(filtered).flatMap { it.items }
        ProxySortMode.DELAY -> filtered.sortedWith(
            compareByDescending<ProxyItemView> { it.selected }
                .thenBy { effectiveDelayForSort(it) },
        )
        ProxySortMode.SPEED -> filtered.sortedWith(
            compareByDescending<ProxyItemView> { it.selected }
                .thenByDescending { effectiveSpeedMbps(it) }
                .thenBy { effectiveDelayForSort(it) },
        )
    }
}

internal fun filterAndSortProxyItems(
    items: List<ProxyItemView>,
    query: String,
    sortMode: ProxySortMode,
): List<ProxyItemView> {
    val filtered = filterProxyItems(items, query)
    return sortProxyItems(filtered, sortMode)
}

/**
 * 地区分组一键折叠状态判断：仅当当前全部可见地区均处于折叠态时返回 true。
 */
internal fun areAllRegionSectionsCollapsed(
    sections: List<ProxyRegionSection>,
    collapsedKeys: Set<String>,
): Boolean {
    if (sections.isEmpty()) return false
    return sections.all { it.key in collapsedKeys }
}

/**
 * 一键切换当前所有可见地区分组的折叠/展开状态。
 */
internal fun toggleAllRegionSectionsCollapsed(
    sections: List<ProxyRegionSection>,
    collapsedKeys: List<String>,
): List<String> {
    if (sections.isEmpty()) return emptyList()
    return if (areAllRegionSectionsCollapsed(sections, collapsedKeys.toSet())) {
        emptyList()
    } else {
        sections.map { it.key }
    }
}

/**
 * 首页搜索框 Suggest 建议条目模型。
 */
internal data class ProxySearchSuggestion(
    val label: String,
    val insertQuery: String,
    val category: String,
    val count: Int? = null,
    val flag: String = "",
)

/**
 * 基于当前策略组节点构建搜索 Suggest 列表：
 * - 空词时按热门数量与地区优先级提取常用地区 + 常见协议快捷建议（最多 maxSuggestions 项）。
 * - 非空时按 地区（中文/ISO 码）-> 协议（简称/别名/全称）-> 节点展示名 顺序匹配并去重，排除与输入完全一致的项。
 */
internal fun buildProxySearchSuggestions(
    items: List<ProxyItemView>,
    query: String,
    maxSuggestions: Int = 6,
): List<ProxySearchSuggestion> {
    if (items.isEmpty() || maxSuggestions <= 0) return emptyList()

    class RegionStat(
        val nameZh: String,
        var code: String,
        val priority: Int,
        var count: Int = 0,
    )

    class ProtoStat(
        val label: String,
        val rawTypes: MutableSet<String> = LinkedHashSet(),
        var count: Int = 0,
    )

    val regionMap = LinkedHashMap<String, RegionStat>()
    val protoMap = LinkedHashMap<String, ProtoStat>()

    for (item in items) {
        val countryZh = resolveCountryLabelZh(item)
        val normalizedCode = normalizeCountryCode(item.countryCode)
        if (countryZh.isNotEmpty()) {
            val knownMeta = KNOWN_COUNTRIES[normalizedCode] ?: KNOWN_COUNTRIES_BY_NAME[countryZh]
            val stat = regionMap.getOrPut(countryZh) {
                RegionStat(
                    nameZh = countryZh,
                    code = knownMeta?.code ?: normalizedCode,
                    priority = knownMeta?.priority ?: PRIORITY_UNKNOWN_COUNTRY,
                )
            }
            if (stat.code.isEmpty() && normalizedCode.isNotEmpty()) {
                stat.code = normalizedCode
            }
            stat.count += 1
        }

        val kind = item.kind.trim().lowercase()
        if (kind != "builtin" && kind != "group") {
            val proto = resolveShortProtocol(item)
            if (proto.isNotEmpty()) {
                val stat = protoMap.getOrPut(proto.uppercase()) { ProtoStat(label = proto) }
                val rawType = item.type.trim().lowercase()
                if (rawType.isNotEmpty()) {
                    stat.rawTypes.add(rawType)
                }
                stat.count += 1
            }
        }
    }

    val sortedRegions = regionMap.values.sortedWith(
        compareByDescending<RegionStat> { it.count }
            .thenBy { it.priority }
            .thenBy { it.nameZh },
    )
    val sortedProtos = protoMap.values.sortedWith(
        compareByDescending<ProtoStat> { it.count }
            .thenBy { it.label },
    )

    val trimmed = query.trim()
    val qLower = trimmed.lowercase()
    val results = mutableListOf<ProxySearchSuggestion>()
    val seenKeys = mutableSetOf<String>()

    fun tryAdd(suggestion: ProxySearchSuggestion): Boolean {
        if (results.size >= maxSuggestions) return false
        val dedupKey = suggestion.insertQuery.trim().lowercase()
        if (dedupKey.isEmpty() || dedupKey == qLower || !seenKeys.add(dedupKey)) return false
        results.add(suggestion)
        return true
    }

    if (qLower.isEmpty()) {
        val regionQuota = if (sortedProtos.isEmpty()) {
            maxSuggestions
        } else {
            minOf(4, maxOf(1, maxSuggestions - 2))
        }
        sortedRegions.take(regionQuota).forEach { r ->
            tryAdd(
                ProxySearchSuggestion(
                    label = r.nameZh,
                    insertQuery = r.nameZh,
                    category = "地区",
                    count = r.count,
                    flag = countryCodeToFlagEmoji(r.code),
                ),
            )
        }
        for (p in sortedProtos) {
            if (results.size >= maxSuggestions) break
            tryAdd(
                ProxySearchSuggestion(
                    label = p.label,
                    insertQuery = p.label,
                    category = "协议",
                    count = p.count,
                ),
            )
        }
        if (results.size < maxSuggestions) {
            for (r in sortedRegions.drop(regionQuota)) {
                if (results.size >= maxSuggestions) break
                tryAdd(
                    ProxySearchSuggestion(
                        label = r.nameZh,
                        insertQuery = r.nameZh,
                        category = "地区",
                        count = r.count,
                        flag = countryCodeToFlagEmoji(r.code),
                    ),
                )
            }
        }
        return results
    }

    // 1. 优先匹配地区中文名与 ISO 国家码（含 UK -> GB）
    val matchedRegions = sortedRegions.mapNotNull { r ->
        val zhLower = r.nameZh.lowercase()
        val codeLower = r.code.lowercase()
        val ukPrefix = r.code == "GB" && "uk".startsWith(qLower)
        val rank = when {
            zhLower.startsWith(qLower) || (codeLower.isNotEmpty() && codeLower.startsWith(qLower)) || ukPrefix -> 0
            zhLower.contains(qLower) || (codeLower.isNotEmpty() && codeLower.contains(qLower)) -> 1
            else -> -1
        }
        if (rank >= 0) r to rank else null
    }.sortedWith(
        compareBy<Pair<RegionStat, Int>> { it.second }
            .thenByDescending { it.first.count }
            .thenBy { it.first.priority }
            .thenBy { it.first.nameZh },
    )
    for ((r, _) in matchedRegions) {
        if (results.size >= maxSuggestions) break
        tryAdd(
            ProxySearchSuggestion(
                label = r.nameZh,
                insertQuery = r.nameZh,
                category = "地区",
                count = r.count,
                flag = countryCodeToFlagEmoji(r.code),
            ),
        )
    }

    // 2. 其次匹配协议简称、原始协议类型与别名
    val matchedProtos = sortedProtos.mapNotNull { p ->
        val labelLower = p.label.lowercase()
        val aliasTokens = PROTOCOL_SEARCH_ALIASES[p.label.uppercase()]
            .orEmpty()
            .lowercase()
            .split(' ')
            .filter { it.isNotEmpty() }
        val allTerms = buildList {
            add(labelLower)
            addAll(p.rawTypes)
            addAll(aliasTokens)
        }
        val rank = when {
            allTerms.any { it.startsWith(qLower) } -> 0
            allTerms.any { it.contains(qLower) } -> 1
            else -> -1
        }
        if (rank >= 0) p to rank else null
    }.sortedWith(
        compareBy<Pair<ProtoStat, Int>> { it.second }
            .thenByDescending { it.first.count }
            .thenBy { it.first.label },
    )
    for ((p, _) in matchedProtos) {
        if (results.size >= maxSuggestions) break
        tryAdd(
            ProxySearchSuggestion(
                label = p.label,
                insertQuery = p.label,
                category = "协议",
                count = p.count,
            ),
        )
    }

    // 3. 最后补充匹配的节点展示名
    if (results.size < maxSuggestions) {
        val matchedNodes = filterProxyItems(items, trimmed)
            .mapNotNull { item ->
                val displayName = resolveItemDisplayName(item)
                if (displayName.isEmpty()) return@mapNotNull null
                val lower = displayName.lowercase()
                val rank = when {
                    lower.startsWith(qLower) -> 0
                    lower.contains(qLower) -> 1
                    else -> 2
                }
                Triple(item, displayName, rank)
            }
            .sortedWith(
                compareBy<Triple<ProxyItemView, String, Int>> { it.third }
                    .thenByDescending { it.first.selected }
                    .thenBy { effectiveDelayForSort(it.first) }
                    .thenBy { it.second },
            )
        for ((item, displayName, _) in matchedNodes) {
            if (results.size >= maxSuggestions) break
            tryAdd(
                ProxySearchSuggestion(
                    label = displayName,
                    insertQuery = displayName,
                    category = "节点",
                    count = null,
                    flag = resolveCountryFlagEmoji(item),
                ),
            )
        }
    }

    return results
}

/**
 * 首屏「代理」页：策略组横向胶囊、搜索（含 Suggest 提示） / 4 项下拉排序 / 测速工具栏、
 * 按地区可一键折叠展开的双列小卡片节点网格，以及右下角悬浮运行/停止按钮。
 */
@Composable
fun ProxyScreen(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    requestedGroupName: String?,
    onConsumedRequestedGroup: () -> Unit,
    onRequestVpnPermission: (intent: Intent, isReload: Boolean) -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenVpnCenter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val visibleGroups = remember(uiState.groups) {
        val nonHidden = uiState.groups.filter { !it.hidden }
        nonHidden.ifEmpty { uiState.groups }
    }

    var selectedGroupName by rememberSaveable { mutableStateOf("") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    var sortModeName by rememberSaveable { mutableStateOf(ProxySortMode.DEFAULT.name) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    val sortMode = remember(sortModeName) {
        runCatching { ProxySortMode.valueOf(sortModeName) }.getOrDefault(ProxySortMode.DEFAULT)
    }

    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()
    val groupRowState = rememberLazyListState()
    val nodeGridState = rememberLazyGridState()

    // 响应外部请求聚焦指定策略组（例如从 VPN 中心跳转到「VPN 出口」）
    LaunchedEffect(requestedGroupName, visibleGroups) {
        val req = requestedGroupName?.trim().orEmpty()
        if (req.isNotEmpty() && visibleGroups.isNotEmpty()) {
            val targetIdx = visibleGroups.indexOfFirst { it.name == req }
                .takeIf { it >= 0 }
                ?: visibleGroups.indexOfFirst { it.name.contains("VPN", ignoreCase = true) }
            if (targetIdx >= 0) {
                selectedGroupName = visibleGroups[targetIdx].name
                groupRowState.animateScrollToItem(targetIdx)
            }
            onConsumedRequestedGroup()
        } else if (req.isNotEmpty()) {
            onConsumedRequestedGroup()
        }
    }

    val activeGroup = remember(visibleGroups, selectedGroupName) {
        visibleGroups.firstOrNull { it.name == selectedGroupName } ?: visibleGroups.firstOrNull()
    }

    LaunchedEffect(activeGroup?.name) {
        if (activeGroup != null && selectedGroupName != activeGroup.name) {
            selectedGroupName = activeGroup.name
        }
        if (nodeGridState.firstVisibleItemIndex > 0 || nodeGridState.firstVisibleItemScrollOffset > 0) {
            nodeGridState.scrollToItem(0)
        }
    }

    // 按当前策略组持久化折叠的地区分组键列表（默认全部展开）
    var collapsedRegionKeys by rememberSaveable(activeGroup?.name) {
        mutableStateOf(emptyList<String>())
    }
    val collapsedRegionSet = remember(collapsedRegionKeys) { collapsedRegionKeys.toSet() }

    val baseFilteredItems = remember(activeGroup?.items, searchQuery) {
        if (activeGroup == null) {
            emptyList()
        } else {
            filterProxyItems(activeGroup.items, searchQuery)
        }
    }

    val searchSuggestions = remember(activeGroup?.items, searchQuery) {
        if (activeGroup == null) {
            emptyList()
        } else {
            buildProxySearchSuggestions(activeGroup.items, searchQuery)
        }
    }

    val regionSections = remember(baseFilteredItems, sortMode) {
        if (sortMode == ProxySortMode.REGION) {
            groupProxyItemsByRegion(baseFilteredItems)
        } else {
            emptyList()
        }
    }

    val displayedItems = remember(baseFilteredItems, sortMode, regionSections) {
        if (sortMode == ProxySortMode.REGION) {
            regionSections.flatMap { it.items }
        } else {
            sortProxyItems(baseFilteredItems, sortMode)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 初始化异常或运行错误提示条
            val errorBannerText = uiState.initError?.takeIf { it.isNotBlank() }
                ?: uiState.status.lastError.takeIf { it.isNotBlank() }
            if (errorBannerText != null) {
                MihomoInlineBanner(
                    text = errorBannerText,
                    tone = SemanticTone.Rose,
                    icon = MihomoIcons.AlertCircle,
                    maxLines = 2,
                )
            }

            // 节点区（无分组时展示双入口空状态）
            if (activeGroup == null) {
                ProxyEmptyGroupsCard(
                    initializing = uiState.initializing,
                    onOpenSubscriptions = onOpenSubscriptions,
                    onOpenVpnCenter = onOpenVpnCenter,
                    modifier = Modifier
                        .weight(1f)
                        .padding(bottom = 64.dp),
                )
                return@Column
            }

            // 2a. 横向策略组胶囊条
            LazyRow(
                state = groupRowState,
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(items = visibleGroups, key = { it.name }) { group ->
                    val isSelected = group.name == activeGroup.name
                    GroupTabChip(
                        name = group.name,
                        count = group.items.size,
                        selected = isSelected,
                        onClick = {
                            if (!isSelected) {
                                selectedGroupName = group.name
                            }
                        },
                    )
                }
            }

            // 2b. 搜索 + 4 项下拉排序 + 整组延迟测速工具栏
            val colors = MihomoTheme.colors
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MihomoSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "搜索节点、地区、协议...",
                    height = 34.dp,
                    modifier = Modifier.weight(1f),
                    onFocusChange = { searchFocused = it },
                )

                Box {
                    ToolbarActionPill(
                        icon = MihomoIcons.ArrowUpDown,
                        label = sortMode.label,
                        active = sortMode != ProxySortMode.DEFAULT,
                        enabled = true,
                        trailingIcon = MihomoIcons.ChevronDown,
                        onClick = { sortMenuExpanded = true },
                    )

                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                        shape = RoundedCornerShape(10.dp),
                        containerColor = colors.modalSurface,
                        tonalElevation = 0.dp,
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.dp, colors.border),
                    ) {
                        ProxySortMode.entries.forEach { option ->
                            val selectedOption = option == sortMode
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = option.label,
                                        color = if (selectedOption) colors.accent else colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = if (selectedOption) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                    )
                                },
                                trailingIcon = if (selectedOption) {
                                    {
                                        Icon(
                                            imageVector = MihomoIcons.Check,
                                            contentDescription = "当前排序",
                                            tint = colors.accent,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(38.dp),
                                onClick = {
                                    sortModeName = option.name
                                    sortMenuExpanded = false
                                },
                            )
                        }
                    }
                }

                val isTestingGroup = uiState.testingGroup != null
                ToolbarActionPill(
                    icon = MihomoIcons.Gauge,
                    label = if (isTestingGroup) "测速中" else "测速",
                    active = isTestingGroup,
                    enabled = !isTestingGroup,
                    onClick = { stateHolder.testGroupDelay(activeGroup.name) },
                )
            }

            // 2b-suggest. 聚焦搜索框时的 Suggest 提示区（不抢夺输入法焦点）
            if (searchFocused && searchSuggestions.isNotEmpty()) {
                if (searchQuery.isBlank()) {
                    ProxySearchQuickSuggestRow(
                        suggestions = searchSuggestions,
                        onSelect = { suggestion ->
                            searchQuery = suggestion.insertQuery
                            focusManager.clearFocus()
                        },
                    )
                } else {
                    ProxySearchSuggestCard(
                        suggestions = searchSuggestions,
                        onSelect = { suggestion ->
                            searchQuery = suggestion.insertQuery
                            focusManager.clearFocus()
                        },
                    )
                }
            }

            // 2c. 仅在搜索筛选或按地区分组时展示计数与一键折叠展开条（已选节点已置顶，常态不展示「当前：xx」摘要行）
            val showSubToolbar = searchQuery.isNotBlank() ||
                (sortMode == ProxySortMode.REGION && regionSections.isNotEmpty())
            if (showSubToolbar) {
                val countLabel = when {
                    searchQuery.isNotBlank() && sortMode == ProxySortMode.REGION ->
                        "匹配 ${displayedItems.size} / ${activeGroup.items.size} · ${regionSections.size} 区"
                    searchQuery.isNotBlank() ->
                        "匹配 ${displayedItems.size} / ${activeGroup.items.size}"
                    else ->
                        "${regionSections.size} 区 · ${activeGroup.items.size} 项"
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = countLabel,
                        color = colors.textMuted,
                        style = MihomoTextStyles.tabularSmall.copy(fontSize = 11.5.sp),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1f),
                    )
                    if (sortMode == ProxySortMode.REGION && regionSections.isNotEmpty()) {
                        val allCollapsed = areAllRegionSectionsCollapsed(regionSections, collapsedRegionSet)
                        RegionCollapseAllPill(
                            allCollapsed = allCollapsed,
                            onClick = {
                                collapsedRegionKeys = toggleAllRegionSectionsCollapsed(
                                    sections = regionSections,
                                    collapsedKeys = collapsedRegionKeys,
                                )
                            },
                        )
                    }
                }
            }

            // 未启动或非手动策略组克制提示条
            val selectable = isSelectorGroup(activeGroup)
            if (!uiState.status.running) {
                MihomoInlineBanner(
                    text = "代理核心未启动，可提前预选节点，点击右下角开关立即连接",
                    tone = SemanticTone.Amber,
                    maxLines = 1,
                )
            } else if (!selectable) {
                MihomoInlineBanner(
                    text = "「${activeGroup.name}」为订阅自动测速组 (${activeGroup.type})，仅展示当前路由状态",
                    tone = SemanticTone.Neutral,
                    maxLines = 1,
                )
            }

            // 2d. 虚拟化双列小卡片网格（支持按地区可折叠跨列分组，底部留白避让右下角悬浮开关）
            if (displayedItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = 64.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    MihomoEmptyState(
                        title = "没有匹配的节点",
                        description = "当前筛选条件下未找到节点，可清除关键词重试",
                        icon = MihomoIcons.Search,
                        actionLabel = if (searchQuery.isNotBlank()) "清除搜索词" else null,
                        onAction = if (searchQuery.isNotBlank()) ({ searchQuery = "" }) else null,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    state = nodeGridState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 76.dp),
                ) {
                    if (sortMode == ProxySortMode.REGION) {
                        regionSections.forEachIndexed { sectionIndex, section ->
                            val collapsed = section.key in collapsedRegionSet
                            item(
                                key = "${activeGroup.name}::hdr::${section.key}",
                                span = { GridItemSpan(maxLineSpan) },
                                contentType = "region_header",
                            ) {
                                RegionSectionHeader(
                                    title = section.title,
                                    flagEmoji = section.flagEmoji,
                                    count = section.items.size,
                                    hasSelected = section.hasSelected,
                                    collapsed = collapsed,
                                    onToggleCollapse = {
                                        collapsedRegionKeys = if (collapsed) {
                                            collapsedRegionKeys - section.key
                                        } else {
                                            collapsedRegionKeys + section.key
                                        }
                                    },
                                    modifier = Modifier.padding(top = if (sectionIndex > 0) 4.dp else 0.dp),
                                )
                            }

                            if (!collapsed) {
                                items(
                                    items = section.items,
                                    key = { "${activeGroup.name}::node::${it.name}" },
                                    contentType = { "node_card" },
                                ) { item ->
                                    ProxyNodeGridCard(
                                        item = item,
                                        showCountry = false,
                                        testing = item.name in uiState.testingNodes,
                                        onSelect = {
                                            if (!selectable) {
                                                stateHolder.showToast("当前分组为自动策略组，不支持手动固定切换")
                                            } else if (!item.selected) {
                                                stateHolder.selectProxy(activeGroup.name, item.name)
                                                if (nodeGridState.firstVisibleItemIndex > 0 || nodeGridState.firstVisibleItemScrollOffset > 0) {
                                                    coroutineScope.launch {
                                                        nodeGridState.animateScrollToItem(0)
                                                    }
                                                }
                                            }
                                        },
                                        onPing = {
                                            stateHolder.testNodeDelay(item.name)
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        items(
                            items = displayedItems,
                            key = { "${activeGroup.name}::node::${it.name}" },
                            contentType = { "node_card" },
                        ) { item ->
                            ProxyNodeGridCard(
                                item = item,
                                showCountry = true,
                                testing = item.name in uiState.testingNodes,
                                onSelect = {
                                    if (!selectable) {
                                        stateHolder.showToast("当前分组为自动策略组，不支持手动固定切换")
                                    } else if (!item.selected) {
                                        stateHolder.selectProxy(activeGroup.name, item.name)
                                        if (nodeGridState.firstVisibleItemIndex > 0 || nodeGridState.firstVisibleItemScrollOffset > 0) {
                                            coroutineScope.launch {
                                                nodeGridState.animateScrollToItem(0)
                                            }
                                        }
                                    }
                                },
                                onPing = {
                                    stateHolder.testNodeDelay(item.name)
                                },
                            )
                        }
                    }
                }
            }
        }

        // 右下角悬浮代理启停胶囊按钮
        ProxyPowerFab(
            uiState = uiState,
            onToggleProxy = {
                stateHolder.toggleProxy { intent ->
                    onRequestVpnPermission(intent, false)
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 14.dp),
        )
    }
}

@Composable
private fun ProxyPowerFab(
    uiState: AppUiState,
    onToggleProxy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val status = uiState.status
    val busyTransition = status.starting ||
        uiState.busyAction?.let {
            it.contains("启动") || it.contains("停止") || it.contains("重建")
        } == true
    val running = status.running

    val shape = RoundedCornerShape(23.dp)
    val emeraldFg = if (colors.emerald.luminance() > 0.27f) Color(0xFF09090B) else Color.White
    val subtleBorder = if (colors.isDark) {
        Color.White.copy(alpha = 0.20f)
    } else {
        Color.Black.copy(alpha = 0.08f)
    }

    val fabBg = when {
        busyTransition -> colors.modalSurface
        running -> colors.emerald
        else -> colors.accent
    }
    val fabOverlay = if (busyTransition) colors.amberBg else Color.Transparent
    val fabBorder = if (busyTransition) colors.amberBorder else subtleBorder
    val fabFg = when {
        busyTransition -> colors.amber
        running -> emeraldFg
        else -> colors.accentText
    }
    val fabLabel = when {
        busyTransition -> "切换中"
        running -> "运行中"
        else -> "启动代理"
    }

    Surface(
        modifier = modifier,
        shape = shape,
        color = Color.Transparent,
        shadowElevation = 6.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .height(46.dp)
                .clip(shape)
                .background(fabBg, shape)
                .then(
                    if (fabOverlay.alpha > 0f) {
                        Modifier.background(fabOverlay, shape)
                    } else {
                        Modifier
                    },
                )
                .border(1.dp, fabBorder, shape)
                .clickable(
                    enabled = !busyTransition,
                    role = Role.Button,
                    onClick = onToggleProxy,
                )
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (busyTransition) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = fabFg,
                )
            } else {
                Icon(
                    imageVector = MihomoIcons.Power,
                    contentDescription = if (running) "停止代理" else "启动代理",
                    tint = fabFg,
                    modifier = Modifier.size(17.dp),
                )
            }
            Text(
                text = fabLabel,
                color = fabFg,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun RegionCollapseAllPill(
    allCollapsed: Boolean,
    onClick: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(6.dp)
    val borderColor = if (allCollapsed) colors.accentBorder else colors.cardSpecularBorder
    val fg = if (allCollapsed) colors.accent else colors.textSecondary

    Row(
        modifier = Modifier
            .height(22.dp)
            .clip(shape)
            .background(colors.cardBg, shape)
            .then(if (allCollapsed) Modifier.background(colors.accentBg, shape) else Modifier)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = if (allCollapsed) MihomoIcons.ChevronDown else MihomoIcons.ChevronRight,
            contentDescription = if (allCollapsed) "全部展开地区分组" else "全部折叠地区分组",
            tint = fg,
            modifier = Modifier.size(11.dp),
        )
        Text(
            text = if (allCollapsed) "全部展开" else "全部折叠",
            color = fg,
            fontSize = 10.5.sp,
            lineHeight = 12.sp,
            fontWeight = if (allCollapsed) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ProxySearchQuickSuggestRow(
    suggestions: List<ProxySearchSuggestion>,
    onSelect: (ProxySearchSuggestion) -> Unit,
) {
    val colors = MihomoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        suggestions.forEach { item ->
            val shape = RoundedCornerShape(7.dp)
            Row(
                modifier = Modifier
                    .height(26.dp)
                    .clip(shape)
                    .background(colors.cardBg, shape)
                    .border(1.dp, colors.cardSpecularBorder, shape)
                    .clickable(role = Role.Button, onClick = { onSelect(item) })
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = if (item.flag.isNotEmpty()) "${item.flag} ${item.label}" else item.label,
                    color = colors.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
                if (item.count != null) {
                    Text(
                        text = item.count.toString(),
                        color = colors.textMuted,
                        style = MihomoTextStyles.tabularSmall.copy(fontSize = 10.sp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProxySearchSuggestCard(
    suggestions: List<ProxySearchSuggestion>,
    onSelect: (ProxySearchSuggestion) -> Unit,
) {
    val colors = MihomoTheme.colors
    val cardRadius = (MihomoTheme.appearance.cardCornerRadius - 2.dp).coerceAtLeast(6.dp)

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = cardRadius,
        backgroundColor = colors.modalSurface,
        borderColor = colors.cardSpecularBorder,
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        suggestions.forEachIndexed { index, item ->
            val tone = when (item.category) {
                "地区" -> SemanticTone.Accent
                "协议" -> SemanticTone.Violet
                else -> SemanticTone.Neutral
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .clickable(role = Role.Button, onClick = { onSelect(item) })
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MihomoBadge(
                    text = item.category,
                    tone = tone,
                )
                Text(
                    text = if (item.flag.isNotEmpty()) "${item.flag} ${item.label}" else item.label,
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (item.count != null) {
                    Text(
                        text = "${item.count} 项",
                        color = colors.textMuted,
                        style = MihomoTextStyles.tabularSmall.copy(fontSize = 10.5.sp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (index < suggestions.lastIndex) {
                MihomoHairlineDivider(modifier = Modifier.padding(horizontal = 10.dp))
            }
        }
    }
}

@Composable
private fun GroupTabChip(
    name: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(7.dp)
    val borderColor = if (selected) colors.accentBorder else colors.cardSpecularBorder
    val textColor = if (selected) colors.accent else colors.textSecondary
    val countColor = if (selected) colors.accent.copy(alpha = 0.85f) else colors.textMuted

    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(shape)
            .background(colors.cardBg, shape)
            .then(if (selected) Modifier.background(colors.accentBg, shape) else Modifier)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = name,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = count.toString(),
            color = countColor,
            style = MihomoTextStyles.tabularSmall.copy(fontSize = 10.5.sp),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ToolbarActionPill(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    trailingIcon: ImageVector? = null,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(8.dp)
    val borderColor = if (active) colors.accentBorder else colors.cardSpecularBorder
    val fg = if (active) colors.accent else colors.textSecondary
    val iconCol = if (active) colors.accent else colors.textMuted

    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(colors.cardBg, shape)
            .then(if (active) Modifier.background(colors.accentBg, shape) else Modifier)
            .border(1.dp, borderColor, shape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp)
            .alpha(if (enabled) 1f else 0.7f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = iconCol,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = iconCol,
                modifier = Modifier.size(11.dp),
            )
        }
    }
}

@Composable
private fun RegionSectionHeader(
    title: String,
    flagEmoji: String,
    count: Int,
    hasSelected: Boolean,
    collapsed: Boolean,
    onToggleCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(7.dp)
    val highlightCollapsed = hasSelected && collapsed
    val borderColor = if (highlightCollapsed) colors.accentBorder else colors.cardSpecularBorder

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
            .clip(shape)
            .background(if (highlightCollapsed) colors.cardBg else colors.insetBg, shape)
            .then(if (highlightCollapsed) Modifier.background(colors.accentBg, shape) else Modifier)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onToggleCollapse)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = if (collapsed) MihomoIcons.ChevronRight else MihomoIcons.ChevronDown,
            contentDescription = if (collapsed) "展开地区分组" else "折叠地区分组",
            tint = if (highlightCollapsed) colors.accent else colors.textMuted,
            modifier = Modifier.size(13.dp),
        )

        if (flagEmoji.isNotEmpty()) {
            Text(
                text = flagEmoji,
                fontSize = 13.sp,
                maxLines = 1,
                softWrap = false,
            )
        }

        Text(
            text = title,
            color = if (highlightCollapsed) colors.accent else colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Text(
            text = count.toString(),
            color = if (highlightCollapsed) colors.accent.copy(alpha = 0.85f) else colors.textMuted,
            style = MihomoTextStyles.tabularSmall.copy(fontSize = 10.5.sp),
            maxLines = 1,
            softWrap = false,
        )

        Spacer(modifier = Modifier.weight(1f))

        if (hasSelected) {
            val pillShape = RoundedCornerShape(5.dp)
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(colors.accentBg, pillShape)
                    .border(1.dp, colors.accentBorder, pillShape)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(colors.accent),
                )
                Text(
                    text = "已选",
                    color = colors.accent,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun ProxyNodeGridCard(
    item: ProxyItemView,
    showCountry: Boolean,
    testing: Boolean,
    onSelect: () -> Unit,
    onPing: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val selected = item.selected
    val cardRadius = (MihomoTheme.appearance.cardCornerRadius - 2.dp).coerceAtLeast(6.dp)
    val shape = RoundedCornerShape(cardRadius)
    val cardBorder = if (selected) colors.accentBorder else colors.cardSpecularBorder

    val displayName = remember(item.name, item.displayName) { resolveItemDisplayName(item) }
    val countryZh = remember(item.kind, item.countryCode, item.countryName) {
        resolveCountryLabelZh(item)
    }
    val countryFlag = remember(item.kind, item.countryCode, item.countryName) {
        resolveCountryFlagEmoji(item)
    }
    val titleText = remember(countryFlag, displayName) {
        if (countryFlag.isNotEmpty()) "$countryFlag $displayName" else displayName
    }
    val proto = remember(item.kind, item.type, item.shortProtocol) { resolveShortProtocol(item) }
    val isVpnOrChain = remember(item.kind, item.type) { isVpnOrChainItem(item) }
    val speedLabel = remember(item.downloadMbps, item.realPeakDownloadMbps) {
        formatMbps(effectiveSpeedMbps(item))
    }

    val isBuiltin = item.kind.equals("builtin", ignoreCase = true)
    val canPing = !isBuiltin && !item.kind.equals("group", ignoreCase = true)
    val displayCountry = showCountry && countryZh.isNotEmpty()
    val displaySpeed = !displayCountry && speedLabel.isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(76.dp)
            .clip(shape)
            .background(colors.cardBg, shape)
            .then(if (selected) Modifier.background(colors.rowSelected, shape) else Modifier)
            .border(1.dp, cardBorder, shape)
            .clickable(role = Role.Button, onClick = onSelect)
            .padding(horizontal = 9.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // 顶部行：国家/地区旗帜 + 最多两行节点名称 + 选中态右上角 14dp 强调色勾选圆标
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = titleText,
                color = colors.textPrimary,
                fontSize = 12.5.sp,
                lineHeight = 15.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            if (selected) {
                Box(
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(colors.accent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = MihomoIcons.Check,
                        contentDescription = "已选中",
                        tint = colors.accentText,
                        modifier = Modifier.size(9.dp),
                    )
                }
            }
        }

        // 底部行：左侧紧凑元数据（地区 / 协议 / 峰值速度）+ 右侧紧凑延迟徽章（独立点击测速）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (displayCountry) {
                    Text(
                        text = countryZh,
                        color = colors.textMuted,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }

                if (proto.isNotEmpty()) {
                    val protoBg = if (isVpnOrChain) colors.violetBg else colors.insetBg
                    val protoFg = if (isVpnOrChain) colors.violet else colors.textMuted
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(protoBg)
                            .padding(horizontal = 4.5.dp, vertical = 1.5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = proto,
                            color = protoFg,
                            fontSize = 9.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                        )
                    }
                }

                if (displaySpeed) {
                    Text(
                        text = speedLabel,
                        color = colors.emerald,
                        style = MihomoTextStyles.tabularSmall.copy(
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }

            MihomoDelayBadge(
                delayMs = item.delayMs,
                alive = item.alive,
                testing = testing,
                clickable = canPing,
                isBuiltin = isBuiltin,
                compact = true,
                onClick = if (canPing) onPing else null,
            )
        }
    }
}

@Composable
private fun ProxyEmptyGroupsCard(
    initializing: Boolean,
    onOpenSubscriptions: () -> Unit,
    onOpenVpnCenter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    MihomoSurfaceCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(20.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(colors.insetBg)
                    .border(1.dp, colors.border, RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (initializing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 1.8.dp,
                        color = colors.accent,
                    )
                } else {
                    Icon(
                        imageVector = MihomoIcons.Globe,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = if (initializing) "正在初始化代理内核..." else "暂无可用代理策略组与节点",
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = if (initializing) {
                    "正在加载本地配置、GeoIP 与加密密库"
                } else {
                    "请先导入订阅链接或配置 8 协议 VPN 隧道，即可在此一键接管与手动切换节点"
                },
                color = colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )

            if (!initializing) {
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MihomoButton(
                        text = "前往导入订阅",
                        onClick = onOpenSubscriptions,
                        variant = MihomoButtonVariant.Primary,
                        leadingIcon = MihomoIcons.Layers,
                        compact = true,
                    )
                    MihomoButton(
                        text = "前往配置 VPN",
                        onClick = onOpenVpnCenter,
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.Shield,
                        compact = true,
                    )
                }
            }
        }
    }
}
