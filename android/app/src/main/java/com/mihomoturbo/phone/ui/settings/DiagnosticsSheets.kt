package com.mihomoturbo.phone.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.mihomoturbo.phone.core.ProxyConnectionItem
import com.mihomoturbo.phone.core.ProxyLogEntry
import com.mihomoturbo.phone.data.AppStateHolder
import com.mihomoturbo.phone.data.AppUiState
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoEmptyState
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoIconButton
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSearchBar
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.components.formatBytes
import com.mihomoturbo.phone.ui.components.resolveColors
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoSkinBackdrop
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlinx.coroutines.delay

/**
 * 活跃连接轻量诊断全屏抽屉：展示总连接数、累计上下行与连接详情，支持单条关闭与全部断开。
 */
@Composable
fun ActiveConnectionsSheet(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    var searchQuery by remember { mutableStateOf("") }
    var paused by remember { mutableStateOf(false) }

    SyncSettingsFullscreenDialogSystemBars(isDark = colors.isDark)
    BackHandler(onBack = onDismiss)

    LaunchedEffect(uiState.status.running, paused) {
        stateHolder.refreshConnections()
        while (uiState.status.running && !paused) {
            delay(2000L)
            stateHolder.refreshConnections()
        }
    }

    val snapshot = uiState.connections
    val filteredConnections = remember(snapshot.connections, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            snapshot.connections
        } else {
            snapshot.connections.filter { conn ->
                conn.host.lowercase().contains(q) ||
                    conn.dstIp.lowercase().contains(q) ||
                    conn.rule.lowercase().contains(q) ||
                    conn.rulePayload.lowercase().contains(q) ||
                    conn.chains.any { it.lowercase().contains(q) } ||
                    conn.network.lowercase().contains(q)
            }
        }
    }

    MihomoSkinBackdrop(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
        ) {
            // 顶栏
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.barBg)
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MihomoIconButton(
                        icon = MihomoIcons.ChevronLeft,
                        contentDescription = "返回",
                        onClick = onDismiss,
                        size = 34.dp,
                    )

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "活跃连接",
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = if (paused) "已暂停自动刷新" else "每 2 秒自动同步",
                            color = colors.textMuted,
                            fontSize = 11.sp,
                        )
                    }

                    MihomoIconButton(
                        icon = if (paused) MihomoIcons.Play else MihomoIcons.Pause,
                        contentDescription = if (paused) "恢复自动刷新" else "暂停自动刷新",
                        onClick = { paused = !paused },
                        tone = if (paused) SemanticTone.Amber else SemanticTone.Neutral,
                        active = paused,
                        size = 32.dp,
                    )

                    MihomoIconButton(
                        icon = MihomoIcons.RefreshCw,
                        contentDescription = "立即刷新连接",
                        onClick = { stateHolder.refreshConnections() },
                        size = 32.dp,
                    )

                    MihomoButton(
                        text = "全部断开",
                        onClick = { stateHolder.closeAllConnections() },
                        variant = MihomoButtonVariant.Danger,
                        enabled = snapshot.connections.isNotEmpty(),
                        compact = true,
                    )
                }

                MihomoHairlineDivider()
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 累计流量与连接总数概览卡
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ConnectionMetricCard(
                        label = "活跃连接",
                        value = snapshot.activeCount.toString(),
                        modifier = Modifier.weight(1f),
                    )
                    ConnectionMetricCard(
                        label = "累计下载",
                        value = formatBytes(snapshot.downloadTotal),
                        modifier = Modifier.weight(1f),
                    )
                    ConnectionMetricCard(
                        label = "累计上传",
                        value = formatBytes(snapshot.uploadTotal),
                        modifier = Modifier.weight(1f),
                    )
                }

                MihomoSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "按域名、目标 IP、命中规则或代理链筛选...",
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (filteredConnections.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    MihomoEmptyState(
                        title = if (!uiState.status.running) "代理内核未运行" else "暂无活跃连接",
                        description = if (!uiState.status.running) {
                            "启动代理后将在此展示通过内核转发的实时 TCP / UDP 连接"
                        } else if (searchQuery.isNotBlank()) {
                            "没有匹配当前关键词的活跃连接"
                        } else {
                            "当前没有正在传输的网络连接"
                        },
                        icon = MihomoIcons.Activity,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        items = filteredConnections,
                        key = { it.id.ifBlank { "${it.host}:${it.dstPort}:${it.start}" } },
                    ) { conn ->
                        ConnectionRowCard(
                            item = conn,
                            onClose = { stateHolder.closeConnection(conn.id) },
                        )
                    }
                    item(key = "conn_bottom_spacer") {
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionMetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val cardRadius = (MihomoTheme.appearance.cardCornerRadius - 2.dp).coerceAtLeast(6.dp)
    MihomoSurfaceCard(
        modifier = modifier,
        cornerRadius = cardRadius,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = colors.textMuted,
            fontSize = 11.sp,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            color = colors.textPrimary,
            style = MihomoTextStyles.tabularBody.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ConnectionRowCard(
    item: ProxyConnectionItem,
    onClose: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val targetHost = item.host.ifBlank { item.dstIp.ifBlank { "未知目标" } }
    val targetText = if (item.dstPort.isNotBlank()) "$targetHost:${item.dstPort}" else targetHost
    val ruleText = buildString {
        append(item.rule.ifBlank { "MATCH" })
        if (item.rulePayload.isNotBlank()) {
            append(" (")
            append(item.rulePayload)
            append(")")
        }
    }
    val chainText = if (item.chains.isNotEmpty()) {
        item.chains.asReversed().joinToString(" -> ")
    } else {
        "DIRECT"
    }

    val cardRadius = (MihomoTheme.appearance.cardCornerRadius - 2.dp).coerceAtLeast(6.dp)
    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = cardRadius,
        contentPadding = PaddingValues(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (item.network.isNotBlank()) {
                        MihomoBadge(
                            text = item.network.uppercase(),
                            tone = if (item.network.equals("udp", ignoreCase = true)) {
                                SemanticTone.Violet
                            } else {
                                SemanticTone.Accent
                            },
                        )
                    }
                    Text(
                        text = targetText,
                        color = colors.textPrimary,
                        style = MihomoTextStyles.monoCode.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }

                Text(
                    text = "规则：$ruleText",
                    color = colors.textSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Text(
                    text = "链路：$chainText",
                    color = colors.accent,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "下行 ${formatBytes(item.download)}",
                        color = colors.emerald,
                        style = MihomoTextStyles.tabularSmall,
                    )
                    Text(
                        text = "上行 ${formatBytes(item.upload)}",
                        color = colors.textMuted,
                        style = MihomoTextStyles.tabularSmall,
                    )
                }
            }

            if (item.id.isNotBlank()) {
                MihomoIconButton(
                    icon = MihomoIcons.Close,
                    contentDescription = "关闭该连接",
                    onClick = onClose,
                    tone = SemanticTone.Rose,
                    size = 30.dp,
                    iconSize = 14.dp,
                )
            }
        }
    }
}

private data class LogLevelFilterOption(
    val key: String,
    val label: String,
    val tone: SemanticTone,
)

private val LogLevelFilterOptions = listOf(
    LogLevelFilterOption("all", "全部", SemanticTone.Accent),
    LogLevelFilterOption("info", "Info", SemanticTone.Emerald),
    LogLevelFilterOption("warning", "Warn", SemanticTone.Amber),
    LogLevelFilterOption("error", "Error", SemanticTone.Rose),
    LogLevelFilterOption("debug", "Debug", SemanticTone.Violet),
)

/**
 * 实时运行日志诊断全屏抽屉：支持级别筛选、关键词搜索、暂停/恢复实时滚动、复制与清空日志。
 */
@Composable
fun RuntimeLogsSheet(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors
    val listState = rememberLazyListState()

    var selectedLevel by remember { mutableStateOf("all") }
    var searchQuery by remember { mutableStateOf("") }
    var paused by remember { mutableStateOf(false) }
    var frozenLogs by remember { mutableStateOf<List<ProxyLogEntry>>(emptyList()) }

    SyncSettingsFullscreenDialogSystemBars(isDark = colors.isDark)
    BackHandler(onBack = onDismiss)

    LaunchedEffect(Unit) {
        stateHolder.refreshLogs(300)
    }

    val activeSourceLogs = if (paused) frozenLogs else uiState.logs

    val filteredLogs = remember(activeSourceLogs, selectedLevel, searchQuery) {
        val q = searchQuery.trim().lowercase()
        activeSourceLogs.filter { entry ->
            val normLevel = normalizeLogLevel(entry.level)
            if (selectedLevel != "all" && normLevel != selectedLevel) return@filter false
            if (q.isEmpty()) return@filter true
            entry.payload.lowercase().contains(q) || entry.timestamp.lowercase().contains(q)
        }
    }

    LaunchedEffect(filteredLogs.lastOrNull()?.id, paused) {
        if (!paused && filteredLogs.isNotEmpty()) {
            listState.scrollToItem(filteredLogs.lastIndex)
        }
    }

    MihomoSkinBackdrop(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
        ) {
            // 顶栏
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.barBg)
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MihomoIconButton(
                        icon = MihomoIcons.ChevronLeft,
                        contentDescription = "返回",
                        onClick = onDismiss,
                        size = 34.dp,
                    )

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "运行日志",
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "已显示 ${filteredLogs.size} / ${activeSourceLogs.size} 条",
                            color = colors.textMuted,
                            style = MihomoTextStyles.tabularSmall,
                        )
                    }

                    MihomoIconButton(
                        icon = if (paused) MihomoIcons.Play else MihomoIcons.Pause,
                        contentDescription = if (paused) "恢复实时滚动" else "暂停实时滚动",
                        onClick = {
                            if (!paused) {
                                frozenLogs = uiState.logs
                                paused = true
                            } else {
                                paused = false
                            }
                        },
                        tone = if (paused) SemanticTone.Amber else SemanticTone.Neutral,
                        active = paused,
                        size = 32.dp,
                    )

                    MihomoIconButton(
                        icon = MihomoIcons.Copy,
                        contentDescription = "复制日志",
                        onClick = {
                            if (filteredLogs.isEmpty()) {
                                stateHolder.showToast("当前没有可复制的日志", isError = true)
                            } else {
                                val content = filteredLogs.joinToString("\n") { entry ->
                                    "[${formatLogClock(entry.timestamp)}] [${entry.level.uppercase()}] ${entry.payload}"
                                }
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("MihomoTurbo 运行日志", content))
                                stateHolder.showToast("已复制 ${filteredLogs.size} 条日志")
                            }
                        },
                        size = 32.dp,
                    )

                    MihomoIconButton(
                        icon = MihomoIcons.Trash2,
                        contentDescription = "清空日志",
                        onClick = {
                            frozenLogs = emptyList()
                            stateHolder.clearLogs()
                        },
                        tone = SemanticTone.Rose,
                        size = 32.dp,
                    )
                }

                MihomoHairlineDivider()
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 级别筛选胶囊行
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LogLevelFilterOptions.forEach { opt ->
                        val active = selectedLevel == opt.key
                        val toneColors = opt.tone.resolveColors()
                        val shape = RoundedCornerShape(8.dp)
                        Box(
                            modifier = Modifier
                                .clip(shape)
                                .background(colors.cardBg, shape)
                                .then(if (active) Modifier.background(toneColors.background, shape) else Modifier)
                                .border(1.dp, if (active) toneColors.border else colors.cardSpecularBorder, shape)
                                .clickable(role = Role.Tab) { selectedLevel = opt.key }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = opt.label,
                                color = if (active) toneColors.foreground else colors.textSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }

                MihomoSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "按关键词过滤日志内容...",
                    modifier = Modifier.fillMaxWidth(),
                )

                if (paused) {
                    MihomoInlineBanner(
                        text = "已暂停实时刷新与自动滚动，点击右上角播放图标恢复",
                        tone = SemanticTone.Amber,
                        icon = MihomoIcons.Pause,
                    )
                }
            }

            if (filteredLogs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    MihomoEmptyState(
                        title = "暂无日志记录",
                        description = if (searchQuery.isNotBlank() || selectedLevel != "all") {
                            "当前筛选条件下没有匹配的日志"
                        } else {
                            "内核启动或 VPN 握手时产生的运行日志将实时显示在此"
                        },
                        icon = MihomoIcons.Terminal,
                    )
                }
            } else {
                MihomoSurfaceCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 12.dp),
                    contentPadding = PaddingValues(0.dp),
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        items(
                            items = filteredLogs,
                            key = { entry -> "${entry.id}_${entry.timestamp}" },
                        ) { entry ->
                            LogEntryRow(entry = entry)
                            MihomoHairlineDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogEntryRow(entry: ProxyLogEntry) {
    val colors = MihomoTheme.colors
    val normLevel = normalizeLogLevel(entry.level)
    val (levelLabel, tone) = when (normLevel) {
        "error" -> "ERR" to SemanticTone.Rose
        "warning" -> "WRN" to SemanticTone.Amber
        "debug" -> "DBG" to SemanticTone.Violet
        else -> "INF" to SemanticTone.Emerald
    }
    val clock = formatLogClock(entry.timestamp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MihomoBadge(text = levelLabel, tone = tone)
            if (clock.isNotEmpty()) {
                Text(
                    text = clock,
                    color = colors.textMuted,
                    style = MihomoTextStyles.monoCode,
                )
            }
        }
        Text(
            text = entry.payload,
            color = colors.textPrimary,
            style = MihomoTextStyles.monoCode,
        )
    }
}

private fun normalizeLogLevel(raw: String): String {
    return when (raw.trim().lowercase()) {
        "warn", "warning" -> "warning"
        "err", "error" -> "error"
        "debug" -> "debug"
        else -> "info"
    }
}

private fun formatLogClock(timestamp: String): String {
    val clean = timestamp.trim()
    val tIdx = clean.indexOf('T')
    if (tIdx >= 0 && clean.length >= tIdx + 9) {
        return clean.substring(tIdx + 1, tIdx + 9)
    }
    return clean.takeLast(8)
}

@Composable
internal fun SyncSettingsFullscreenDialogSystemBars(isDark: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        dialogWindow.setDimAmount(0f)
        dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        dialogWindow.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        dialogWindow.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
        )
        WindowCompat.setDecorFitsSystemWindows(dialogWindow, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attrs = dialogWindow.attributes
            attrs.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            dialogWindow.attributes = attrs
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            dialogWindow.isStatusBarContrastEnforced = false
            dialogWindow.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            dialogWindow.statusBarColor = AndroidColor.TRANSPARENT
            @Suppress("DEPRECATION")
            dialogWindow.navigationBarColor = AndroidColor.TRANSPARENT
        }
        val controller = WindowCompat.getInsetsController(dialogWindow, view)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark
    }
}
