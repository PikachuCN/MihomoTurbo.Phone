package com.mihomoturbo.phone.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mihomoturbo.phone.BuildConfig
import com.mihomoturbo.phone.data.AppStateHolder
import com.mihomoturbo.phone.data.AppUiState
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSectionHeader
import com.mihomoturbo.phone.ui.components.MihomoSegmentedControl
import com.mihomoturbo.phone.ui.components.MihomoSettingRow
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.MihomoSwitch
import com.mihomoturbo.phone.ui.components.MihomoTextField
import com.mihomoturbo.phone.ui.components.SegmentOption
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.components.formatBytes
import com.mihomoturbo.phone.ui.components.formatMemoryBytes
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.subscriptions.formatIsoTimeCompact
import com.mihomoturbo.phone.ui.subscriptions.groupStrategySpecOf
import com.mihomoturbo.phone.ui.theme.DEFAULT_SKIN_ID
import com.mihomoturbo.phone.ui.theme.MihomoSkins
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import com.mihomoturbo.phone.update.AppUpdateUiState
import com.mihomoturbo.phone.update.UpdateTokenAction
import com.mihomoturbo.phone.update.normalizeUpdateServerUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class SettingsTab(val label: String) {
    PROXY("代理"),
    CORE("内核"),
    APPEARANCE("外观"),
    SYSTEM("系统"),
}

private val SettingsTabOptions = SettingsTab.entries.map { tab ->
    SegmentOption(tab, tab.label)
}

private val ProxyModeOptions = listOf(
    SegmentOption("rule", "规则"),
    SegmentOption("global", "全局"),
    SegmentOption("direct", "直连"),
)

private val ThemeOptions = listOf(
    SegmentOption("system", "跟随系统"),
    SegmentOption("light", "浅色"),
    SegmentOption("dark", "深色"),
)

private val SettingsSurfaceMaterialOptions = listOf(
    SegmentOption("glass", "液态玻璃"),
    SegmentOption("mica", "云母"),
    SegmentOption("solid", "纯色"),
)

private val MemoryLimitOptions = listOf(
    SegmentOption(32, "32 MB"),
    SegmentOption(48, "48 MB"),
    SegmentOption(64, "64 MB"),
    SegmentOption(96, "96 MB"),
)

private val LogLevelOptions = listOf(
    "debug" to "Debug",
    "info" to "Info",
    "warning" to "Warn",
    "error" to "Error",
    "silent" to "Silent",
)

/**
 * 设置与轻量诊断主界面：采用 4 选项卡分区（代理、内核、外观、系统），覆盖代理模式、接管与分享、网络内核参数、GeoIP 离线库、外观与皮肤、连接/日志诊断及内存释放。
 */
@Composable
fun SettingsScreen(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    onRequestVpnPermission: (intent: Intent, isReload: Boolean) -> Unit,
    onInstallUpdateApk: (File) -> Unit,
    modifier: Modifier = Modifier,
    onOpenGroupStrategy: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors
    val scope = rememberCoroutineScope()
    val config = uiState.config

    var showPerAppScreen by remember { mutableStateOf(false) }
    var showSkinManager by remember { mutableStateOf(false) }
    var showConnectionsSheet by remember { mutableStateOf(false) }
    var showLogsSheet by remember { mutableStateOf(false) }

    var showPortDialog by remember { mutableStateOf(false) }
    var portDraft by remember { mutableStateOf(config.mixedPort.toString()) }
    var portError by remember { mutableStateOf<String?>(null) }
    var showUpdateServerDialog by remember { mutableStateOf(false) }
    var updateServerUrlDraft by remember { mutableStateOf(config.updateServerUrl) }
    var updateServerUrlError by remember { mutableStateOf<String?>(null) }
    var updateTokenDraft by remember { mutableStateOf("") }
    var clearSavedUpdateToken by remember { mutableStateOf(false) }
    var importingGeo by remember { mutableStateOf(false) }

    val openGeoMmdbLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            importingGeo = true
            val copiedPath = withContext(Dispatchers.IO) {
                copyUriToCacheFile(context, uri, "import_country.mmdb")
            }
            importingGeo = false
            if (copiedPath != null) {
                stateHolder.importGeoDb(copiedPath)
            } else {
                stateHolder.showToast("无法读取所选 MMDB 文件", isError = true)
            }
        }
    }

    val perAppSummary = when (config.perAppMode.lowercase()) {
        "allow" -> "仅选中 ${config.perAppPackages.size} 个应用走代理"
        "disallow" -> "绕过选中的 ${config.perAppPackages.size} 个应用"
        else -> "全部代理（应用自身已自动排除）"
    }

    val perAppBadgeText = when (config.perAppMode.lowercase()) {
        "allow" -> "白名单 ${config.perAppPackages.size}"
        "disallow" -> "绕过 ${config.perAppPackages.size}"
        else -> "全部"
    }

    val currentMemoryLimit = when (config.memoryLimitMb) {
        32, 48, 64, 96 -> config.memoryLimitMb
        else -> 64
    }

    val currentLogLevel = when (config.logLevel.trim().lowercase()) {
        "debug" -> "debug"
        "warn", "warning" -> "warning"
        "error" -> "error"
        "silent" -> "silent"
        else -> "info"
    }

    val goMemBytes = uiState.latestTraffic.memoryGoBytes.takeIf { it > 0L }
        ?: uiState.status.memoryStats.goRuntimeBytes.takeIf { it > 0L }
        ?: uiState.status.memoryStats.goHeapInuseBytes.takeIf { it > 0L }
        ?: uiState.latestTraffic.memoryPssBytes.takeIf { it > 0L }
        ?: uiState.status.memoryStats.processPssBytes.takeIf { it > 0L }
        ?: uiState.latestTraffic.memoryRssBytes.takeIf { it > 0L }
        ?: uiState.status.memoryStats.processRssBytes
    val pssBytes = uiState.status.memoryStats.processPssBytes.takeIf { it > 0L }
        ?: uiState.latestTraffic.memoryPssBytes.takeIf { it > 0L }
        ?: uiState.status.memoryStats.processRssBytes.takeIf { it > 0L }
        ?: uiState.latestTraffic.memoryRssBytes
    val limitBytes = (config.memoryLimitMb.coerceAtLeast(32)) * 1024L * 1024L
    val memRatio = if (goMemBytes > 0L && limitBytes > 0L) {
        (goMemBytes.toFloat() / limitBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    var selectedTabName by rememberSaveable { mutableStateOf(SettingsTab.PROXY.name) }
    val selectedTab = remember(selectedTabName) {
        SettingsTab.entries.firstOrNull { it.name == selectedTabName } ?: SettingsTab.PROXY
    }
    val proxyScrollState = rememberScrollState()
    val coreScrollState = rememberScrollState()
    val appearanceScrollState = rememberScrollState()
    val systemScrollState = rememberScrollState()
    val currentScrollState = when (selectedTab) {
        SettingsTab.PROXY -> proxyScrollState
        SettingsTab.CORE -> coreScrollState
        SettingsTab.APPEARANCE -> appearanceScrollState
        SettingsTab.SYSTEM -> systemScrollState
    }

    val currentProxyMode = (uiState.status.mode.ifBlank { config.mode })
        .trim()
        .lowercase()
        .ifBlank { "rule" }
        .takeIf { it in setOf("rule", "global", "direct") }
        ?: "rule"
    val (proxyModeSubtitle, proxyModeBadgeLabel, proxyModeTone) = when (currentProxyMode) {
        "global" -> Triple(
            "所有应用与连接统一经由代理出口",
            "全局",
            SemanticTone.Violet,
        )
        "direct" -> Triple(
            "全部流量直连，仅保留本地监听",
            "直连",
            SemanticTone.Emerald,
        )
        else -> Triple(
            "按分流规则智能路由，国内直连、海外代理",
            "规则",
            SemanticTone.Accent,
        )
    }

    val tunBusy = uiState.busyAction?.contains("虚拟网卡") == true
    val tunSubtitle = when {
        tunBusy -> "正在重建虚拟网卡接口..."
        config.tunEnabled -> "通过系统 VPN 虚拟网卡接管全机应用流量"
        else -> "已关闭，仅开放本地混合代理端口 :${config.mixedPort}"
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部固定 4 等宽功能选项卡栏（不随下方内容滚走）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.barBg)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            MihomoSegmentedControl(
                options = SettingsTabOptions,
                selectedValue = selectedTab,
                onSelect = { selectedTabName = it.name },
                equalWidth = true,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        MihomoHairlineDivider()

        // 各选项卡独立滚动区（无 rootBg 遮挡，自然透出全局光学光场）
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(currentScrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (selectedTab) {
                SettingsTab.PROXY -> {
                    // 代理模式与分组策略快捷卡片
                    MihomoSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                        ) {
                            MihomoSectionHeader(
                                title = "代理模式",
                                subtitle = proxyModeSubtitle,
                                trailing = {
                                    MihomoBadge(
                                        text = proxyModeBadgeLabel,
                                        tone = proxyModeTone,
                                        showDot = true,
                                    )
                                },
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            MihomoSegmentedControl(
                                options = ProxyModeOptions,
                                selectedValue = currentProxyMode,
                                onSelect = { stateHolder.setMode(it) },
                                equalWidth = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        MihomoHairlineDivider()

                        val activeStrategySpec = groupStrategySpecOf(config.groupStrategy)
                        MihomoSettingRow(
                            title = "分组与分流策略",
                            subtitle = activeStrategySpec.summary,
                            leadingIcon = MihomoIcons.Layers,
                            leadingTint = colors.accent,
                            showDivider = false,
                            onClick = onOpenGroupStrategy,
                            trailing = {
                                MihomoBadge(
                                    text = activeStrategySpec.shortLabel,
                                    tone = activeStrategySpec.badgeTone,
                                    showDot = true,
                                )
                                Icon(
                                    imageVector = MihomoIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier
                                        .padding(start = 2.dp)
                                        .size(16.dp),
                                )
                            },
                        )
                    }

                    // 接管与分享卡片
                    MihomoSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        MihomoSectionHeader(
                            title = "接管与分享",
                            subtitle = "虚拟网卡接管、分应用策略与局域网代理共享",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                        MihomoHairlineDivider()

                        MihomoSettingRow(
                            title = "虚拟网卡 (TUN)",
                            subtitle = tunSubtitle,
                            leadingIcon = MihomoIcons.Shield,
                            leadingTint = colors.violet,
                            showDivider = true,
                            trailing = {
                                MihomoSwitch(
                                    checked = config.tunEnabled,
                                    enabled = !tunBusy,
                                    checkedColor = colors.violet,
                                    onCheckedChange = { enabled ->
                                        stateHolder.setTunEnabled(enabled) { intent ->
                                            onRequestVpnPermission(intent, true)
                                        }
                                    },
                                )
                            },
                        )

                        MihomoSettingRow(
                            title = "分应用代理",
                            subtitle = perAppSummary,
                            leadingIcon = MihomoIcons.Smartphone,
                            leadingTint = colors.emerald,
                            showDivider = true,
                            onClick = { showPerAppScreen = true },
                            trailing = {
                                MihomoBadge(
                                    text = perAppBadgeText,
                                    tone = if (config.perAppMode == "all") SemanticTone.Neutral else SemanticTone.Emerald,
                                )
                                Icon(
                                    imageVector = MihomoIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier
                                        .padding(start = 2.dp)
                                        .size(16.dp),
                                )
                            },
                        )

                        MihomoSettingRow(
                            title = "允许局域网共享",
                            subtitle = "允许同一 Wi-Fi 下其他设备通过本机混合端口接入代理",
                            leadingIcon = MihomoIcons.Wifi,
                            leadingTint = colors.emerald,
                            showDivider = false,
                            trailing = {
                                MihomoSwitch(
                                    checked = config.allowLan,
                                    onCheckedChange = { stateHolder.setAllowLan(it) },
                                )
                            },
                        )
                    }
                }

                SettingsTab.CORE -> {
                    // 网络与内核设置卡片
                    MihomoSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        MihomoSectionHeader(
                            title = "网络与内核",
                            subtitle = "混合监听端口、局域网绕过、省内存软上限与日志级别",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                        MihomoHairlineDivider()

                        MihomoSettingRow(
                            title = "混合代理端口",
                            subtitle = "本地 HTTP / SOCKS5 混合监听端口（1024-65535）",
                            leadingIcon = MihomoIcons.Network,
                            showDivider = true,
                            onClick = {
                                portDraft = config.mixedPort.toString()
                                portError = null
                                showPortDialog = true
                            },
                            trailing = {
                                Text(
                                    text = ":${config.mixedPort}",
                                    color = colors.accent,
                                    style = MihomoTextStyles.tabularBody.copy(fontWeight = FontWeight.SemiBold),
                                )
                            },
                        )

                        MihomoSettingRow(
                            title = "绕过局域网地址",
                            subtitle = "私有网段与本地设备流量直连，避免影响局域网服务",
                            leadingIcon = MihomoIcons.Shield,
                            showDivider = true,
                            trailing = {
                                MihomoSwitch(
                                    checked = config.bypassLan,
                                    onCheckedChange = { stateHolder.setBypassLan(it) },
                                )
                            },
                        )

                        MihomoSettingRow(
                            title = "启用 IPv6",
                            subtitle = "开启 TUN 与内核 IPv6 协议栈支持（按实际网络环境开启）",
                            leadingIcon = MihomoIcons.Globe,
                            showDivider = true,
                            trailing = {
                                MihomoSwitch(
                                    checked = config.ipv6,
                                    onCheckedChange = { stateHolder.setIPv6(it) },
                                )
                            },
                        )

                        MihomoSettingRow(
                            title = "被动实测峰值网速",
                            subtitle = "自动记录节点日常传输时的真实峰值吞吐（零额外流量消耗）",
                            leadingIcon = MihomoIcons.Gauge,
                            showDivider = false,
                            trailing = {
                                MihomoSwitch(
                                    checked = config.recordRealSpeedPeak,
                                    onCheckedChange = { stateHolder.setRecordRealSpeedPeak(it) },
                                )
                            },
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 50.dp, end = 12.dp, bottom = 10.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            MihomoButton(
                                text = "清空实测峰值",
                                onClick = { stateHolder.resetRealSpeeds() },
                                variant = MihomoButtonVariant.Secondary,
                                leadingIcon = MihomoIcons.RotateCcw,
                                compact = true,
                            )
                        }

                        MihomoHairlineDivider()

                        MihomoSettingRow(
                            title = "低内存模式",
                            subtitle = "启用更激进的 Go GC 回收与内存软上限约束，适配后台长驻",
                            leadingIcon = MihomoIcons.Cpu,
                            showDivider = false,
                            trailing = {
                                MihomoSwitch(
                                    checked = config.lowMemoryMode,
                                    onCheckedChange = { stateHolder.setLowMemoryMode(it, config.memoryLimitMb) },
                                )
                            },
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "内存软上限（GOMEMLIMIT）",
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            MihomoSegmentedControl(
                                options = MemoryLimitOptions,
                                selectedValue = currentMemoryLimit,
                                onSelect = { limit -> stateHolder.setLowMemoryMode(config.lowMemoryMode, limit) },
                                equalWidth = true,
                                compact = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        MihomoHairlineDivider()

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "内核日志级别",
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LogLevelOptions.forEach { (value, label) ->
                                    val active = currentLogLevel == value
                                    val shape = RoundedCornerShape(8.dp)
                                    Box(
                                        modifier = Modifier
                                            .clip(shape)
                                            .background(if (active) colors.accentBg else colors.insetBg, shape)
                                            .border(
                                                1.dp,
                                                if (active) colors.accentBorder else colors.border,
                                                shape,
                                            )
                                            .clickable(role = Role.RadioButton) { stateHolder.setLogLevel(value) }
                                            .padding(horizontal = 11.dp, vertical = 6.dp),
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (active) colors.accent else colors.textSecondary,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // GeoIP 离线地理库卡片
                    MihomoSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        val geo = uiState.geoStatus
                        val (geoBadgeLabel, geoTone) = when {
                            geo.ready && geo.isFullDb -> "完整库" to SemanticTone.Emerald
                            geo.ready -> "内置轻量 CN 库" to SemanticTone.Accent
                            else -> "未就绪" to SemanticTone.Amber
                        }
                        MihomoSectionHeader(
                            title = "GeoIP 离线地理库",
                            subtitle = buildString {
                                append(if (geo.sizeBytes > 0L) formatBytes(geo.sizeBytes) else "大小未知")
                                val ts = formatIsoTimeCompact(geo.updatedAt)
                                if (ts.isNotEmpty()) {
                                    append(" · 更新于 ")
                                    append(ts)
                                }
                            },
                            trailing = {
                                MihomoBadge(text = geoBadgeLabel, tone = geoTone, showDot = true)
                            },
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "安装包已内置约 200 KB 轻量 CN+Private 库支持开箱即用 GEOIP,CN,DIRECT；如需全球地区识别可按需联网更新完整版或本地导入 MMDB。",
                            color = colors.textMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MihomoButton(
                                text = "联网更新完整库",
                                onClick = { stateHolder.updateGeoDb() },
                                variant = MihomoButtonVariant.Primary,
                                leadingIcon = MihomoIcons.RefreshCw,
                                loading = uiState.busyAction == "正在更新 GeoIP 数据库",
                                enabled = uiState.busyAction == null && !importingGeo,
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                            MihomoButton(
                                text = "导入本地 MMDB",
                                onClick = { openGeoMmdbLauncher.launch(arrayOf("*/*")) },
                                variant = MihomoButtonVariant.Secondary,
                                leadingIcon = MihomoIcons.FileUp,
                                loading = importingGeo || uiState.busyAction == "正在导入本地 GeoIP 数据库",
                                enabled = uiState.busyAction == null && !importingGeo,
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                SettingsTab.APPEARANCE -> {
                    // 外观与皮肤卡片
                    MihomoSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        val appearance = MihomoTheme.appearance
                        val appearanceConfig = appearance.config
                        val activeSkin = appearance.skin
                        val isCustomSkin = activeSkin.id != DEFAULT_SKIN_ID
                        val skinAccent = if (colors.isDark) activeSkin.darkAccent else activeSkin.lightAccent
                        val materialLabel = MihomoSkins.surfaceMaterialLabel(appearanceConfig.surfaceMaterial)
                        val presetLabel = if (appearanceConfig.glassPreset == "custom") {
                            "自定义"
                        } else {
                            MihomoSkins.presetById(appearanceConfig.glassPreset).label
                        }
                        val appearanceSummary = if (isCustomSkin) {
                            "$materialLabel · $presetLabel · 圆角 ${appearanceConfig.cardRadiusDp}dp"
                        } else {
                            "默认极简纯色 · 内置 ${MihomoSkins.all.size} 套双主题光学皮肤"
                        }

                        MihomoSectionHeader(
                            title = "外观与皮肤",
                            trailing = {
                                MihomoBadge(
                                    text = activeSkin.name,
                                    tone = if (isCustomSkin) SemanticTone.Accent else SemanticTone.Neutral,
                                    showDot = isCustomSkin,
                                )
                            },
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        // 紧凑实时预览状态卡（整行可点击进入全屏皮肤管理）
                        val previewBannerShape = RoundedCornerShape(10.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(previewBannerShape)
                                .background(colors.insetBg, previewBannerShape)
                                .border(1.dp, colors.border, previewBannerShape)
                                .clickable(role = Role.Button) { showSkinManager = true }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // 左侧 76x48dp 实时缩略图
                            val thumbShape = RoundedCornerShape(8.dp)
                            Box(
                                modifier = Modifier
                                    .size(width = 76.dp, height = 48.dp)
                                    .clip(thumbShape)
                                    .border(
                                        width = 1.dp,
                                        color = if (isCustomSkin) colors.accentBorder else colors.borderStrong,
                                        shape = thumbShape,
                                    ),
                            ) {
                                SkinBackdropThumbnailSurface(
                                    skin = activeSkin,
                                    isDark = colors.isDark,
                                    scrimOpacity = appearanceConfig.scrimOpacity,
                                    iconSize = 15.dp,
                                    iconOffsetY = (-6).dp,
                                    modifier = Modifier.fillMaxSize(),
                                )

                                // 底部迷你模拟玻璃条与强调色圆点
                                val miniStripShape = RoundedCornerShape(4.dp)
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .padding(horizontal = 5.dp, vertical = 4.dp)
                                        .height(13.dp)
                                        .clip(miniStripShape)
                                        .background(
                                            color = if (colors.isDark) {
                                                Color(0xFF09090B).copy(alpha = 0.58f)
                                            } else {
                                                Color.White.copy(alpha = 0.74f)
                                            },
                                            shape = miniStripShape,
                                        )
                                        .border(
                                            width = 0.75.dp,
                                            color = if (colors.isDark) {
                                                Color.White.copy(alpha = 0.20f)
                                            } else {
                                                Color.White.copy(alpha = 0.78f)
                                            },
                                            shape = miniStripShape,
                                        )
                                        .padding(horizontal = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(22.dp)
                                            .height(3.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (colors.isDark) {
                                                    Color.White.copy(alpha = 0.42f)
                                                } else {
                                                    Color(0xFF3F3F46).copy(alpha = 0.42f)
                                                },
                                            ),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(skinAccent),
                                    )
                                }
                            }

                            // 中间当前皮肤标题与简洁摘要
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = activeSkin.name,
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = appearanceSummary,
                                    color = colors.textMuted,
                                    fontSize = 11.sp,
                                    lineHeight = 14.5.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            // 右侧紧凑皮肤管理入口按钮
                            MihomoButton(
                                text = "皮肤管理",
                                onClick = { showSkinManager = true },
                                variant = MihomoButtonVariant.Secondary,
                                compact = true,
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        MihomoHairlineDivider()
                        Spacer(modifier = Modifier.height(10.dp))

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "界面主题",
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            MihomoSegmentedControl(
                                options = ThemeOptions,
                                selectedValue = config.themeMode.lowercase().takeIf { it in setOf("system", "light", "dark") } ?: "system",
                                onSelect = { stateHolder.setThemeMode(it) },
                                equalWidth = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        MihomoHairlineDivider()
                        Spacer(modifier = Modifier.height(10.dp))

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "表面材质",
                                    color = colors.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (!isCustomSkin) {
                                    Text(
                                        text = "切换光学皮肤后生效",
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                            MihomoSegmentedControl(
                                options = SettingsSurfaceMaterialOptions,
                                selectedValue = appearanceConfig.surfaceMaterial,
                                onSelect = { stateHolder.setSurfaceMaterial(it) },
                                equalWidth = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                SettingsTab.SYSTEM -> {
                    // 诊断工具卡片
                    MihomoSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        MihomoSectionHeader(
                            title = "诊断工具",
                            subtitle = "按需查看内核实时连接与运行日志，不占用主界面空间",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                        MihomoHairlineDivider()

                        MihomoSettingRow(
                            title = "活跃连接",
                            subtitle = "查看当前代理转发连接、命中规则与上下行流量",
                            leadingIcon = MihomoIcons.Activity,
                            leadingTint = colors.accent,
                            showDivider = true,
                            onClick = { showConnectionsSheet = true },
                            trailing = {
                                MihomoBadge(
                                    text = "${uiState.status.activeConnections}",
                                    tone = if (uiState.status.activeConnections > 0) SemanticTone.Accent else SemanticTone.Neutral,
                                )
                                Icon(
                                    imageVector = MihomoIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )

                        MihomoSettingRow(
                            title = "运行日志",
                            subtitle = "按级别与关键词检索内核与 VPN 握手日志",
                            leadingIcon = MihomoIcons.Terminal,
                            leadingTint = colors.violet,
                            showDivider = false,
                            onClick = { showLogsSheet = true },
                            trailing = {
                                MihomoBadge(
                                    text = "${uiState.logs.size} 条",
                                    tone = SemanticTone.Neutral,
                                )
                                Icon(
                                    imageVector = MihomoIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }

                    // 在线升级卡片
                    OnlineUpdateCard(
                        serverUrl = config.updateServerUrl,
                        update = uiState.update,
                        onOpenServerConfig = {
                            updateServerUrlDraft = config.updateServerUrl
                            updateServerUrlError = null
                            updateTokenDraft = ""
                            clearSavedUpdateToken = false
                            showUpdateServerDialog = true
                        },
                        onCheckUpdates = { stateHolder.checkForUpdates(silent = false) },
                        onDownloadAndInstall = {
                            stateHolder.downloadAvailableUpdate(onReadyToInstall = onInstallUpdateApk)
                        },
                        onCancelDownload = { stateHolder.cancelUpdateDownload() },
                        onInstallReadyApk = { path -> onInstallUpdateApk(File(path)) },
                    )

                    // 关于与内存卡片
                    MihomoSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        MihomoSectionHeader(
                            title = "关于与内存",
                            trailing = {
                                MihomoBadge(
                                    text = "v${BuildConfig.VERSION_NAME}",
                                    tone = SemanticTone.Neutral,
                                )
                            },
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            AboutInfoRow(label = "代理内核", value = "Mihomo v1.19.34（8 协议纯 Go 单进程）")
                            AboutInfoRow(
                                label = "凭据密库",
                                value = if (uiState.usingKeystoreVault) "Android Keystore AES-256-GCM" else "标准加密模式",
                            )
                            AboutInfoRow(
                                label = "Go 内核内存",
                                value = "${formatMemoryBytes(goMemBytes)} / 软上限 ${config.memoryLimitMb} MB",
                            )
                            AboutInfoRow(
                                label = "进程实际内存 (PSS)",
                                value = formatMemoryBytes(pssBytes),
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // 细微内存占用进度条
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(colors.insetBg),
                        ) {
                            val barColor = when {
                                memRatio >= 0.90f -> colors.rose
                                memRatio >= 0.72f -> colors.amber
                                else -> colors.emerald
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(memRatio.coerceAtLeast(0.03f))
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(barColor),
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        MihomoButton(
                            text = "立即释放内存",
                            onClick = { stateHolder.optimizeMemory("manual") },
                            variant = MihomoButtonVariant.Secondary,
                            leadingIcon = MihomoIcons.Cpu,
                            compact = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    // 在线升级服务器配置弹窗
    if (showUpdateServerDialog) {
        val hasSavedToken = uiState.update.hasToken
        AlertDialog(
            onDismissRequest = { showUpdateServerDialog = false },
            containerColor = colors.modalSurface,
            title = {
                Text(
                    text = "配置在线升级服务器",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MihomoTextField(
                        value = updateServerUrlDraft,
                        onValueChange = {
                            updateServerUrlDraft = it
                            updateServerUrlError = null
                        },
                        label = "升级服务器地址（HTTPS）",
                        placeholder = "https://updates.example.com",
                        isError = updateServerUrlError != null,
                        supportingText = updateServerUrlError
                            ?: "支持 R2 公开根域名、子路径或完整 latest.json 地址；留空将清空配置",
                        monospace = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        trailingContent = if (updateServerUrlDraft.isNotEmpty()) {
                            {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .clickable(role = Role.Button) {
                                            updateServerUrlDraft = ""
                                            updateServerUrlError = null
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = MihomoIcons.Close,
                                        contentDescription = "清空服务器地址",
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                    )

                    MihomoTextField(
                        value = updateTokenDraft,
                        onValueChange = {
                            updateTokenDraft = it
                            if (it.isNotBlank()) {
                                clearSavedUpdateToken = false
                            }
                        },
                        label = "访问令牌（可选，Bearer 鉴权）",
                        placeholder = when {
                            hasSavedToken && !clearSavedUpdateToken -> "已加密保存，留空则保持不变"
                            else -> "公开 R2 无需填写"
                        },
                        supportingText = when {
                            clearSavedUpdateToken -> "保存后将从 Keystore 密库清除已存访问令牌"
                            hasSavedToken -> "已使用 Android Keystore AES-256-GCM 加密存储，输入新值可替换"
                            else -> "仅对同源 HTTPS 请求附加 Authorization: Bearer 头，跨源自动剥离"
                        },
                        isSecret = true,
                        monospace = true,
                    )

                    if (hasSavedToken) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MihomoBadge(
                                text = if (clearSavedUpdateToken) "待清除已存令牌" else "已配置访问令牌",
                                tone = if (clearSavedUpdateToken) SemanticTone.Amber else SemanticTone.Violet,
                                showDot = true,
                            )
                            MihomoButton(
                                text = if (clearSavedUpdateToken) "撤销清除" else "清除已存令牌",
                                onClick = {
                                    clearSavedUpdateToken = !clearSavedUpdateToken
                                    if (clearSavedUpdateToken) {
                                        updateTokenDraft = ""
                                    }
                                },
                                variant = if (clearSavedUpdateToken) {
                                    MihomoButtonVariant.Secondary
                                } else {
                                    MihomoButtonVariant.Danger
                                },
                                compact = true,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val normalized = normalizeUpdateServerUrl(updateServerUrlDraft).getOrElse { err ->
                            updateServerUrlError = err.message ?: "升级服务器地址格式无效"
                            return@TextButton
                        }
                        val tokenAction = when {
                            normalized.isEmpty() -> UpdateTokenAction.Clear
                            updateTokenDraft.isNotBlank() -> UpdateTokenAction.Replace(updateTokenDraft.trim())
                            clearSavedUpdateToken -> UpdateTokenAction.Clear
                            else -> UpdateTokenAction.Keep
                        }
                        showUpdateServerDialog = false
                        stateHolder.saveUpdateServerConfig(
                            serverUrl = normalized,
                            tokenAction = tokenAction,
                        )
                    },
                ) {
                    Text("保存", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showUpdateServerDialog = false }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }

    // 混合代理端口修改弹窗
    if (showPortDialog) {
        AlertDialog(
            onDismissRequest = { showPortDialog = false },
            containerColor = colors.modalSurface,
            title = {
                Text(
                    text = "修改混合代理端口",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MihomoTextField(
                        value = portDraft,
                        onValueChange = {
                            portDraft = it.filter(Char::isDigit).take(5)
                            portError = null
                        },
                        label = "端口号（1024 - 65535）",
                        placeholder = "7890",
                        isError = portError != null,
                        supportingText = portError ?: "修改后将自动持久化并在核心运行时生效",
                        monospace = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val port = portDraft.toIntOrNull()
                        if (port == null || port !in 1024..65535) {
                            portError = "请输入 1024 到 65535 之间的有效端口号"
                            return@TextButton
                        }
                        showPortDialog = false
                        stateHolder.setMixedPort(port)
                    },
                ) {
                    Text("确定", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPortDialog = false }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }

    // 全屏分应用代理页
    if (showPerAppScreen) {
        Dialog(
            onDismissRequest = { showPerAppScreen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            PerAppProxyScreen(
                initialMode = config.perAppMode,
                initialPackages = config.perAppPackages.toSet(),
                onSave = { mode, packages ->
                    showPerAppScreen = false
                    stateHolder.setPerAppConfig(mode, packages.toList())
                },
                onBack = { showPerAppScreen = false },
            )
        }
    }

    // 全屏皮肤管理页
    if (showSkinManager) {
        Dialog(
            onDismissRequest = { showSkinManager = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            SkinManagerScreen(
                uiState = uiState,
                stateHolder = stateHolder,
                onBack = { showSkinManager = false },
            )
        }
    }

    // 全屏活跃连接抽屉
    if (showConnectionsSheet) {
        Dialog(
            onDismissRequest = { showConnectionsSheet = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            ActiveConnectionsSheet(
                uiState = uiState,
                stateHolder = stateHolder,
                onDismiss = { showConnectionsSheet = false },
            )
        }
    }

    // 全屏运行日志抽屉
    if (showLogsSheet) {
        Dialog(
            onDismissRequest = { showLogsSheet = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            RuntimeLogsSheet(
                uiState = uiState,
                stateHolder = stateHolder,
                onDismiss = { showLogsSheet = false },
            )
        }
    }
}

@Composable
private fun OnlineUpdateCard(
    serverUrl: String,
    update: AppUpdateUiState,
    onOpenServerConfig: () -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallReadyApk: (String) -> Unit,
) {
    val colors = MihomoTheme.colors
    val trimmedServer = serverUrl.trim()
    val isConfigured = trimmedServer.isNotEmpty()
    val manifest = update.manifest
    val matchedAsset = update.matchedAsset
    val remoteVersion = manifest?.version?.trim()
        ?.ifEmpty { manifest.tag.trim().removePrefix("v").removePrefix("V") }
        .orEmpty()
    val progressPercent = (update.downloadProgress * 100f).toInt().coerceIn(0, 100)

    val (badgeText, badgeTone, showBadgeDot) = when {
        !isConfigured -> Triple("未配置", SemanticTone.Neutral, false)
        update.downloading -> Triple("下载中 $progressPercent%", SemanticTone.Accent, true)
        update.checking -> Triple("检查中", SemanticTone.Accent, true)
        update.hasUpdate && update.downloadedApkPath != null -> Triple("已就绪", SemanticTone.Emerald, true)
        update.hasUpdate && remoteVersion.isNotEmpty() -> Triple("发现 v$remoteVersion", SemanticTone.Accent, true)
        manifest != null && !update.hasUpdate -> Triple("已是最新", SemanticTone.Emerald, true)
        else -> Triple("已配置", SemanticTone.Neutral, false)
    }

    val headerSubtitle = buildString {
        append("当前版本 v")
        append(BuildConfig.VERSION_NAME)
        val checkedAt = formatIsoTimeCompact(update.lastCheckedAt)
        if (isConfigured && checkedAt.isNotEmpty()) {
            append(" · 检查于 ")
            append(checkedAt)
        }
    }

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp),
    ) {
        MihomoSectionHeader(
            title = "在线升级",
            subtitle = headerSubtitle,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            trailing = {
                MihomoBadge(
                    text = badgeText,
                    tone = badgeTone,
                    showDot = showBadgeDot,
                )
            },
        )
        MihomoHairlineDivider()

        MihomoSettingRow(
            title = "升级服务器",
            subtitle = if (isConfigured) trimmedServer else "未配置，点击填写 HTTPS 升级源地址",
            leadingIcon = MihomoIcons.Server,
            leadingTint = if (isConfigured) colors.accent else colors.textMuted,
            showDivider = false,
            onClick = onOpenServerConfig,
            trailing = {
                if (update.hasToken) {
                    MihomoBadge(
                        text = "Bearer 令牌",
                        tone = SemanticTone.Violet,
                    )
                }
                Icon(
                    imageVector = MihomoIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp),
                )
            },
        )

        MihomoHairlineDivider()

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!isConfigured) {
                MihomoInlineBanner(
                    text = "必须先配置在线升级服务器地址，未配置时无法检查或下载更新。",
                    tone = SemanticTone.Neutral,
                    icon = MihomoIcons.Info,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MihomoButton(
                        text = "配置服务器",
                        onClick = onOpenServerConfig,
                        variant = MihomoButtonVariant.Primary,
                        leadingIcon = MihomoIcons.Server,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                    MihomoButton(
                        text = "检查更新",
                        onClick = {},
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.RefreshCw,
                        enabled = false,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                if (!update.errorMessage.isNullOrBlank()) {
                    MihomoInlineBanner(
                        text = update.errorMessage,
                        tone = SemanticTone.Rose,
                        icon = MihomoIcons.AlertCircle,
                        maxLines = 4,
                    )
                } else if (!update.statusMessage.isNullOrBlank() && !update.hasUpdate && !update.downloading) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = update.statusMessage,
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (manifest != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            MihomoBadge(
                                text = if (update.viaProxy) "本地代理回退" else "HTTPS 直连",
                                tone = if (update.viaProxy) SemanticTone.Amber else SemanticTone.Neutral,
                            )
                        }
                    }
                }

                if (update.hasUpdate && manifest != null && matchedAsset != null) {
                    val detailShape = RoundedCornerShape(8.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(detailShape)
                            .background(colors.insetBg, detailShape)
                            .border(1.dp, colors.border, detailShape)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "新版本 v$remoteVersion",
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (matchedAsset.abi.isNotBlank()) {
                                MihomoBadge(
                                    text = matchedAsset.abi,
                                    tone = SemanticTone.Accent,
                                )
                            }
                            if (matchedAsset.sizeBytes > 0L) {
                                MihomoBadge(
                                    text = formatBytes(matchedAsset.sizeBytes),
                                    tone = SemanticTone.Neutral,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val publishedLabel = formatIsoTimeCompact(manifest.publishedAt)
                            Text(
                                text = if (publishedLabel.isNotEmpty()) {
                                    "发布于 $publishedLabel"
                                } else {
                                    matchedAsset.fileName.ifBlank { "已匹配设备架构安装包" }
                                },
                                color = colors.textMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            MihomoBadge(
                                text = if (update.viaProxy) "本地代理回退" else "HTTPS 直连",
                                tone = if (update.viaProxy) SemanticTone.Amber else SemanticTone.Neutral,
                            )
                        }

                        if (manifest.signingMode.isNotBlank() &&
                            !manifest.signingMode.equals("release", ignoreCase = true)
                        ) {
                            MihomoInlineBanner(
                                text = "当前版本使用临时签名，覆盖安装失败时需先卸载旧版。",
                                tone = SemanticTone.Amber,
                                icon = MihomoIcons.AlertCircle,
                            )
                        }

                        val notesText = manifest.notes.trim()
                        if (notesText.isNotEmpty()) {
                            MihomoHairlineDivider()
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 136.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    text = notesText,
                                    color = colors.textSecondary,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.5.sp,
                                )
                            }
                        }
                    }
                }

                if (update.downloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = buildString {
                                    append("正在下载 · ")
                                    append(formatBytes(update.downloadedBytes))
                                    if (update.totalBytes > 0L) {
                                        append(" / ")
                                        append(formatBytes(update.totalBytes))
                                    }
                                },
                                color = colors.textSecondary,
                                style = MihomoTextStyles.tabularSmall.copy(fontSize = 11.5.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "$progressPercent%",
                                color = colors.accent,
                                style = MihomoTextStyles.tabularSmall.copy(
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(colors.insetBg),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(update.downloadProgress.coerceIn(0.03f, 1f))
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(colors.accent),
                            )
                        }
                    }
                }

                when {
                    update.downloading -> {
                        MihomoButton(
                            text = "取消下载",
                            onClick = onCancelDownload,
                            variant = MihomoButtonVariant.Danger,
                            leadingIcon = MihomoIcons.Close,
                            compact = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    update.hasUpdate && matchedAsset != null && update.downloadedApkPath != null -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MihomoButton(
                                text = "立即安装",
                                onClick = { onInstallReadyApk(update.downloadedApkPath) },
                                variant = MihomoButtonVariant.Primary,
                                leadingIcon = MihomoIcons.Download,
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                            MihomoButton(
                                text = "重新检查",
                                onClick = onCheckUpdates,
                                variant = MihomoButtonVariant.Secondary,
                                leadingIcon = MihomoIcons.RefreshCw,
                                loading = update.checking,
                                enabled = !update.checking,
                                compact = true,
                            )
                        }
                    }

                    update.hasUpdate && matchedAsset != null -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MihomoButton(
                                text = "下载并安装",
                                onClick = onDownloadAndInstall,
                                variant = MihomoButtonVariant.Primary,
                                leadingIcon = MihomoIcons.Download,
                                enabled = !update.checking,
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                            MihomoButton(
                                text = "重新检查",
                                onClick = onCheckUpdates,
                                variant = MihomoButtonVariant.Secondary,
                                leadingIcon = MihomoIcons.RefreshCw,
                                loading = update.checking,
                                enabled = !update.checking,
                                compact = true,
                            )
                        }
                    }

                    else -> {
                        MihomoButton(
                            text = if (update.checking) "正在检查更新..." else "检查更新",
                            onClick = onCheckUpdates,
                            variant = MihomoButtonVariant.Primary,
                            leadingIcon = MihomoIcons.RefreshCw,
                            loading = update.checking,
                            enabled = !update.checking,
                            compact = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
) {
    val colors = MihomoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = colors.textMuted,
            fontSize = 12.sp,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            color = colors.textPrimary,
            style = MihomoTextStyles.tabularBody,
        )
    }
}

private fun copyUriToCacheFile(context: Context, uri: Uri, targetName: String): String? {
    return runCatching {
        val target = File(context.cacheDir, targetName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: return null
        if (target.length() <= 0L) return null
        target.absolutePath
    }.getOrNull()
}
