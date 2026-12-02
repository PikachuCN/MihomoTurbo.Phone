package com.mihomoturbo.phone.ui.proxy

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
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
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoDelayBadge
import com.mihomoturbo.phone.ui.components.MihomoEmptyState
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSearchBar
import com.mihomoturbo.phone.ui.components.MihomoSegmentedControl
import com.mihomoturbo.phone.ui.components.MihomoStatusChip
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.SegmentOption
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.components.cleanNodeDisplayName
import com.mihomoturbo.phone.ui.components.formatMbps
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme

/**
 * 代理节点列表排序方式，循环切换：默认序 -> 按延迟 -> 按速度。
 */
enum class ProxySortMode(val label: String) {
    DEFAULT("默认序"),
    DELAY("按延迟"),
    SPEED("按速度"),
    ;

    fun next(): ProxySortMode = when (this) {
        DEFAULT -> DELAY
        DELAY -> SPEED
        SPEED -> DEFAULT
    }
}

private val MODE_OPTIONS = listOf(
    SegmentOption("rule", "规则"),
    SegmentOption("global", "全局"),
    SegmentOption("direct", "直连"),
)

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

internal fun resolveCountryLabelZh(item: ProxyItemView): String {
    val kind = item.kind.trim().lowercase()
    if (kind == "builtin" || kind == "group") return ""
    val name = cleanNodeDisplayName(item.countryName)
    if (name.isEmpty() || name == "未知" || name == "未识别") return ""
    // 避免裸露 2 位纯 ASCII 国家代码
    if (name.length == 2 && name.all { it.isLetter() && it.code < 128 }) return ""
    return name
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

private fun effectiveDelayForSort(item: ProxyItemView): Int {
    if (item.delayMs > 0) return item.delayMs
    if (item.kind.equals("builtin", ignoreCase = true)) return 999_998
    return 999_999
}

internal fun filterAndSortProxyItems(
    items: List<ProxyItemView>,
    query: String,
    sortMode: ProxySortMode,
): List<ProxyItemView> {
    val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val filtered = if (tokens.isEmpty()) {
        items
    } else {
        items.filter { item ->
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

    return when (sortMode) {
        ProxySortMode.DEFAULT -> filtered
        ProxySortMode.DELAY -> filtered.sortedWith(
            compareBy<ProxyItemView> { effectiveDelayForSort(it) }
                .thenByDescending { it.selected },
        )
        ProxySortMode.SPEED -> filtered.sortedWith(
            compareByDescending<ProxyItemView> { effectiveSpeedMbps(it) }
                .thenBy { effectiveDelayForSort(it) },
        )
    }
}

/**
 * 首屏「代理」页：1:1 复刻桌面版精简模式清爽单列布局。
 * 包含核心控制卡（开关 + 模式分段 + 三态芯片）、策略组横向胶囊、搜索/排序/测速栏与虚拟化单列节点列表。
 */
@Composable
fun ProxyScreen(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    requestedGroupName: String?,
    onConsumedRequestedGroup: () -> Unit,
    onRequestVpnPermission: (intent: Intent, isReload: Boolean) -> Unit,
    onOpenPerApp: () -> Unit,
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
    var sortModeName by rememberSaveable { mutableStateOf(ProxySortMode.DEFAULT.name) }
    val sortMode = remember(sortModeName) {
        runCatching { ProxySortMode.valueOf(sortModeName) }.getOrDefault(ProxySortMode.DEFAULT)
    }

    val groupRowState = rememberLazyListState()
    val nodeListState = rememberLazyListState()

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
    }

    val filteredItems = remember(activeGroup?.items, searchQuery, sortMode) {
        if (activeGroup == null) {
            emptyList()
        } else {
            filterAndSortProxyItems(activeGroup.items, searchQuery, sortMode)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 1. 核心控制卡
        ProxyControlCard(
            uiState = uiState,
            onToggleProxy = {
                stateHolder.toggleProxy { intent ->
                    onRequestVpnPermission(intent, false)
                }
            },
            onSetMode = { mode -> stateHolder.setMode(mode) },
            onToggleTun = {
                stateHolder.setTunEnabled(!uiState.config.tunEnabled) { intent ->
                    onRequestVpnPermission(intent, true)
                }
            },
            onOpenPerApp = onOpenPerApp,
            onToggleAllowLan = {
                stateHolder.setAllowLan(!uiState.config.allowLan)
            },
        )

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

        // 2. 节点区（无分组时展示双入口空状态）
        if (activeGroup == null) {
            ProxyEmptyGroupsCard(
                initializing = uiState.initializing,
                onOpenSubscriptions = onOpenSubscriptions,
                onOpenVpnCenter = onOpenVpnCenter,
                modifier = Modifier.weight(1f),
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

        // 2b. 搜索 + 排序循环 + 整组延迟测速工具栏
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
            )

            ToolbarActionPill(
                icon = MihomoIcons.ArrowUpDown,
                label = sortMode.label,
                active = sortMode != ProxySortMode.DEFAULT,
                enabled = true,
                onClick = { sortModeName = sortMode.next().name },
            )

            val isTestingGroup = uiState.testingGroup != null
            ToolbarActionPill(
                icon = MihomoIcons.Gauge,
                label = if (isTestingGroup) "测速中" else "测速",
                active = isTestingGroup,
                enabled = !isTestingGroup,
                onClick = { stateHolder.testGroupDelay(activeGroup.name) },
            )
        }

        // 2c. 当前选中摘要与条目计数行
        val colors = MihomoTheme.colors
        val currentNowLabel = cleanNodeDisplayName(activeGroup.now).ifBlank { "未选择" }
        val countLabel = if (searchQuery.isNotBlank()) {
            "匹配 ${filteredItems.size} / ${activeGroup.items.size}"
        } else {
            "共 ${activeGroup.items.size} 项"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "当前：$currentNowLabel",
                color = colors.textMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = countLabel,
                color = colors.textMuted,
                style = MihomoTextStyles.tabularSmall.copy(fontSize = 11.5.sp),
                maxLines = 1,
            )
        }

        // 未启动或非手动策略组克制提示条
        val selectable = isSelectorGroup(activeGroup)
        if (!uiState.status.running) {
            MihomoInlineBanner(
                text = "代理核心未启动，可提前预选节点，点击顶部开关立即连接",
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

        // 2d. 虚拟化单列节点列表
        if (filteredItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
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
            LazyColumn(
                state = nodeListState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 6.dp),
            ) {
                items(
                    items = filteredItems,
                    key = { "${activeGroup.name}::${it.name}" },
                ) { item ->
                    ProxyNodeCard(
                        item = item,
                        selectable = selectable,
                        testing = item.name in uiState.testingNodes,
                        onSelect = {
                            if (!selectable) {
                                stateHolder.showToast("当前分组为自动策略组，不支持手动固定切换")
                            } else if (!item.selected) {
                                stateHolder.selectProxy(activeGroup.name, item.name)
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

@Composable
private fun ProxyControlCard(
    uiState: AppUiState,
    onToggleProxy: () -> Unit,
    onSetMode: (String) -> Unit,
    onToggleTun: () -> Unit,
    onOpenPerApp: () -> Unit,
    onToggleAllowLan: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val status = uiState.status
    val config = uiState.config

    val busyTransition = status.starting ||
        uiState.busyAction?.let {
            it.contains("启动") || it.contains("停止") || it.contains("重建")
        } == true
    val running = status.running

    val port = status.mixedPort.takeIf { it > 0 } ?: config.mixedPort
    val powerBg = when {
        busyTransition -> colors.amberBg
        running -> colors.emeraldBg
        else -> colors.insetBg
    }
    val powerBorder = when {
        busyTransition -> colors.amberBorder
        running -> colors.emeraldBorder
        else -> colors.borderStrong
    }
    val powerTextCol = when {
        busyTransition -> colors.amber
        running -> colors.emerald
        else -> colors.textPrimary
    }
    val powerIconCol = when {
        busyTransition -> colors.amber
        running -> colors.emerald
        else -> colors.textMuted
    }
    val powerLabel = when {
        busyTransition -> "切换中..."
        running -> "运行中 :$port"
        else -> "启动代理"
    }

    val currentMode = (status.mode.ifBlank { config.mode }).trim().lowercase().ifBlank { "rule" }

    val (perAppLabel, perAppActive) = when (config.perAppMode.trim().lowercase()) {
        "allow" -> "白名单 ${config.perAppPackages.size}" to true
        "disallow" -> "绕过 ${config.perAppPackages.size}" to true
        else -> "分应用代理" to false
    }

    val tunBusy = uiState.busyAction?.contains("虚拟网卡") == true

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 12.dp,
        contentPadding = PaddingValues(10.dp),
    ) {
        // 第一行：代理总开关胶囊 + 规则/全局/直连三态分段
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val powerShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .height(34.dp)
                    .clip(powerShape)
                    .background(powerBg, powerShape)
                    .border(1.dp, powerBorder, powerShape)
                    .clickable(
                        enabled = !busyTransition,
                        role = Role.Button,
                        onClick = onToggleProxy,
                    )
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (busyTransition) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.6.dp,
                        color = powerIconCol,
                    )
                } else {
                    Icon(
                        imageVector = MihomoIcons.Power,
                        contentDescription = "代理总开关",
                        tint = powerIconCol,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = powerLabel,
                    color = powerTextCol,
                    style = MihomoTextStyles.tabularBody.copy(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            MihomoSegmentedControl(
                options = MODE_OPTIONS,
                selectedValue = currentMode,
                onSelect = onSetMode,
                compact = true,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // 第二行：三个等宽接管与分享状态芯片
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MihomoStatusChip(
                label = "虚拟网卡 TUN",
                active = config.tunEnabled,
                activeTone = SemanticTone.Violet,
                busy = tunBusy,
                onClick = onToggleTun,
                modifier = Modifier.weight(1f),
            )
            MihomoStatusChip(
                label = perAppLabel,
                active = perAppActive,
                activeTone = SemanticTone.Emerald,
                onClick = onOpenPerApp,
                modifier = Modifier.weight(1f),
            )
            MihomoStatusChip(
                label = "局域网共享",
                active = config.allowLan,
                activeTone = SemanticTone.Emerald,
                onClick = onToggleAllowLan,
                modifier = Modifier.weight(1f),
            )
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
    val bg = if (selected) colors.accentBg else colors.cardBg
    val borderColor = if (selected) colors.accentBorder else colors.border
    val textColor = if (selected) colors.accent else colors.textSecondary
    val countColor = if (selected) colors.accent.copy(alpha = 0.85f) else colors.textMuted

    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(shape)
            .background(bg, shape)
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
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(8.dp)
    val bg = if (active) colors.accentBg else colors.cardBg
    val borderColor = if (active) colors.accentBorder else colors.border
    val fg = if (active) colors.accent else colors.textSecondary
    val iconCol = if (active) colors.accent else colors.textMuted

    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, borderColor, shape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp)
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
    }
}

@Composable
private fun ProxyNodeCard(
    item: ProxyItemView,
    selectable: Boolean,
    testing: Boolean,
    onSelect: () -> Unit,
    onPing: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val selected = item.selected
    val shape = RoundedCornerShape(10.dp)
    val cardBg = if (selected) colors.rowSelected else colors.cardBg
    val cardBorder = if (selected) colors.accentBorder else colors.border

    val displayName = remember(item.name, item.displayName) { resolveItemDisplayName(item) }
    val countryZh = remember(item.kind, item.countryName) { resolveCountryLabelZh(item) }
    val proto = remember(item.kind, item.type, item.shortProtocol) { resolveShortProtocol(item) }
    val isVpnOrChain = remember(item.kind, item.type) { isVpnOrChainItem(item) }
    val speedLabel = remember(item.downloadMbps, item.realPeakDownloadMbps) {
        formatMbps(effectiveSpeedMbps(item))
    }

    val isBuiltin = item.kind.equals("builtin", ignoreCase = true)
    val canPing = !isBuiltin && !item.kind.equals("group", ignoreCase = true)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(shape)
            .background(cardBg, shape)
            .border(1.dp, cardBorder, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左侧主体区：点击切换节点
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clickable(
                    role = Role.Button,
                    onClick = onSelect,
                )
                .padding(start = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            // 选中状态指示器（圆圈勾选 / 中性圆点）
            Box(
                modifier = Modifier.size(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(colors.accentBg, CircleShape)
                            .border(1.dp, colors.accentBorder, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MihomoIcons.Check,
                            contentDescription = "已选中",
                            tint = colors.accent,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (selectable) colors.borderStrong else colors.border),
                    )
                }
            }

            // 节点名 + 紧凑元数据副行（中文地区 / 协议徽章 / 实测峰值 Mbps）
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = displayName,
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (countryZh.isNotEmpty()) {
                        Text(
                            text = countryZh,
                            color = colors.textMuted,
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (proto.isNotEmpty()) {
                        val protoBg = if (isVpnOrChain) colors.violetBg else colors.insetBg
                        val protoFg = if (isVpnOrChain) colors.violet else colors.textMuted
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(protoBg)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = proto,
                                color = protoFg,
                                fontSize = 9.5.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }

                    if (speedLabel.isNotEmpty()) {
                        Text(
                            text = speedLabel,
                            color = colors.emerald,
                            style = MihomoTextStyles.tabularSmall.copy(
                                fontSize = 10.5.sp,
                                lineHeight = 13.sp,
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        // 右侧独立延迟徽章：单独测速，不触发切换
        Box(
            modifier = Modifier.padding(end = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            MihomoDelayBadge(
                delayMs = item.delayMs,
                alive = item.alive,
                testing = testing,
                clickable = canPing,
                isBuiltin = isBuiltin,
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
        cornerRadius = 12.dp,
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
