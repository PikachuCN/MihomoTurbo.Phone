package com.mihomoturbo.phone.ui.settings

import android.content.Context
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val ThemeOptions = listOf(
    SegmentOption("system", "跟随系统"),
    SegmentOption("light", "浅色"),
    SegmentOption("dark", "深色"),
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
 * 设置与轻量诊断主界面：覆盖分应用代理入口、网络内核参数、外观主题、GeoIP 离线库、连接/日志诊断与内存释放。
 */
@Composable
fun SettingsScreen(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    modifier: Modifier = Modifier,
    initialOpenPerApp: Boolean = false,
    onConsumedInitialPerApp: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors
    val scope = rememberCoroutineScope()
    val config = uiState.config

    var showPerAppScreen by remember { mutableStateOf(false) }
    var showConnectionsSheet by remember { mutableStateOf(false) }
    var showLogsSheet by remember { mutableStateOf(false) }

    var showPortDialog by remember { mutableStateOf(false) }
    var portDraft by remember { mutableStateOf(config.mixedPort.toString()) }
    var portError by remember { mutableStateOf<String?>(null) }
    var importingGeo by remember { mutableStateOf(false) }

    LaunchedEffect(initialOpenPerApp) {
        if (initialOpenPerApp) {
            showPerAppScreen = true
            onConsumedInitialPerApp()
        }
    }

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

    val rssBytes = uiState.status.memoryStats.processRssBytes
        .takeIf { it > 0L } ?: uiState.latestTraffic.memoryRssBytes
    val limitBytes = (config.memoryLimitMb.coerceAtLeast(32)) * 1024L * 1024L
    val memRatio = if (rssBytes > 0L && limitBytes > 0L) {
        (rssBytes.toFloat() / limitBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.rootBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. 分应用代理入口卡片
        MihomoSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(0.dp),
        ) {
            MihomoSettingRow(
                title = "分应用代理",
                subtitle = perAppSummary,
                leadingIcon = MihomoIcons.Smartphone,
                leadingTint = colors.emerald,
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
        }

        // 2. 网络与内核设置卡片
        MihomoSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(0.dp),
        ) {
            MihomoSectionHeader(
                title = "网络与内核",
                subtitle = "混合监听端口、局域网策略、省内存软上限与日志级别",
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
                title = "允许局域网共享",
                subtitle = "允许同一 Wi-Fi 下其他设备通过本机混合端口接入代理",
                leadingIcon = MihomoIcons.Wifi,
                showDivider = true,
                trailing = {
                    MihomoSwitch(
                        checked = config.allowLan,
                        onCheckedChange = { stateHolder.setAllowLan(it) },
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

        // 3. 外观与主题卡片
        MihomoSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
        ) {
            MihomoSectionHeader(
                title = "外观与主题",
                subtitle = "支持浅色与深色双主题实时切换",
            )
            Spacer(modifier = Modifier.height(10.dp))
            MihomoSegmentedControl(
                options = ThemeOptions,
                selectedValue = config.themeMode.lowercase().takeIf { it in setOf("system", "light", "dark") } ?: "system",
                onSelect = { stateHolder.setThemeMode(it) },
                equalWidth = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // 4. GeoIP 离线库卡片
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

        // 5. 诊断工具卡片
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

        // 6. 关于与内存卡片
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
                    label = "当前进程内存",
                    value = "${formatMemoryBytes(rssBytes)} / 软上限 ${config.memoryLimitMb} MB",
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

        Spacer(modifier = Modifier.height(12.dp))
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
