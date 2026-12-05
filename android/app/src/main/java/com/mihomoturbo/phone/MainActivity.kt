package com.mihomoturbo.phone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomoturbo.phone.data.AppStateHolder
import com.mihomoturbo.phone.data.AppUiState
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoIconButton
import com.mihomoturbo.phone.ui.components.MihomoToastBanner
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.components.formatBytes
import com.mihomoturbo.phone.ui.components.formatMemoryBytes
import com.mihomoturbo.phone.ui.components.formatSpeedBps
import com.mihomoturbo.phone.ui.diagnostics.DiagnosticsScreen
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.proxy.ProxyScreen
import com.mihomoturbo.phone.ui.settings.SettingsScreen
import com.mihomoturbo.phone.ui.subscriptions.SubscriptionTab
import com.mihomoturbo.phone.ui.subscriptions.SubscriptionsScreen
import com.mihomoturbo.phone.ui.theme.MihomoSkinBackdrop
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import com.mihomoturbo.phone.ui.vpn.VpnCenterScreen
import com.mihomoturbo.phone.update.AppInstaller
import kotlinx.coroutines.delay
import java.io.File

/**
 * MihomoTurbo 手机版单 Activity 主入口。
 * 采用 Edge-to-Edge 沉浸布局、共享简洁顶栏、5 标签极简底栏与底部实时遥测条。
 */
class MainActivity : ComponentActivity() {

    private var pendingVpnPermissionIsReload: Boolean = false
    private var notificationPermissionRequested: Boolean = false
    private var pendingInstallApkFile: File? = null

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val isReload = pendingVpnPermissionIsReload
        pendingVpnPermissionIsReload = false
        val granted = result.resultCode == Activity.RESULT_OK
        MihomoApplication.from(this).stateHolder.onVpnPermissionResult(
            granted = granted,
            isReload = isReload,
        )
    }

    private val unknownSourcesPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val apkFile = pendingInstallApkFile
        pendingInstallApkFile = null
        if (apkFile == null || !apkFile.isFile) return@registerForActivityResult
        val stateHolder = MihomoApplication.from(this).stateHolder
        if (AppInstaller.canRequestPackageInstalls(this)) {
            launchApkInstaller(apkFile)
        } else {
            stateHolder.showToast("尚未开启「允许安装未知应用」权限，请授权后重试安装", isError = true)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        // 拒绝通知权限不影响代理内核与 TUN 接管，仅系统不展示前台常驻通知
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val stateHolder = MihomoApplication.from(this).stateHolder
        stateHolder.initialize()

        setContent {
            val uiState by stateHolder.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(uiState.status.running, uiState.status.starting) {
                if (uiState.status.running || uiState.status.starting) {
                    ensureNotificationPermissionIfNeeded()
                }
            }

            MihomoTheme(
                themeMode = uiState.config.themeMode,
                appearance = uiState.config.appearance,
            ) {
                MihomoMainShell(
                    uiState = uiState,
                    stateHolder = stateHolder,
                    onRequestVpnPermission = ::launchVpnPermission,
                    onInstallUpdateApk = ::handleInstallUpdateApk,
                )
            }
        }
    }

    private fun launchVpnPermission(intent: Intent, isReload: Boolean) {
        ensureNotificationPermissionIfNeeded()
        pendingVpnPermissionIsReload = isReload
        vpnPermissionLauncher.launch(intent)
    }

    private fun handleInstallUpdateApk(apkFile: File) {
        val stateHolder = MihomoApplication.from(this).stateHolder
        if (!apkFile.isFile) {
            stateHolder.showToast("安装包文件不存在，请重新下载", isError = true)
            return
        }
        if (!AppInstaller.canRequestPackageInstalls(this)) {
            pendingInstallApkFile = apkFile
            stateHolder.showToast("请先开启「允许安装未知应用」权限")
            runCatching {
                unknownSourcesPermissionLauncher.launch(AppInstaller.createInstallPermissionIntent(this))
            }.onFailure { err ->
                pendingInstallApkFile = null
                stateHolder.showToast("无法打开安装权限设置：${err.message ?: "未知错误"}", isError = true)
            }
            return
        }
        launchApkInstaller(apkFile)
    }

    private fun launchApkInstaller(apkFile: File) {
        val stateHolder = MihomoApplication.from(this).stateHolder
        runCatching {
            startActivity(AppInstaller.createInstallApkIntent(this, apkFile))
        }.onFailure { err ->
            stateHolder.showToast("拉起系统安装器失败：${err.message ?: "未知错误"}", isError = true)
        }
    }

    private fun ensureNotificationPermissionIfNeeded() {
        if (notificationPermissionRequested) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionRequested = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

private enum class MainTab(
    val label: String,
    val icon: ImageVector,
) {
    PROXY("代理", MihomoIcons.Globe),
    VPN("VPN", MihomoIcons.Shield),
    SUBSCRIPTIONS("订阅", MihomoIcons.Layers),
    DIAGNOSTICS("诊断", MihomoIcons.Radar),
    SETTINGS("设置", MihomoIcons.Settings),
}

@Composable
private fun MihomoMainShell(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    onRequestVpnPermission: (intent: Intent, isReload: Boolean) -> Unit,
    onInstallUpdateApk: (File) -> Unit,
) {
    val colors = MihomoTheme.colors

    var selectedTabName by rememberSaveable { mutableStateOf(MainTab.PROXY.name) }
    val selectedTab = remember(selectedTabName) {
        runCatching { MainTab.valueOf(selectedTabName) }.getOrDefault(MainTab.PROXY)
    }
    var requestedProxyGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var requestedSubTabName by rememberSaveable { mutableStateOf<String?>(null) }

    val enabledVpnCount = remember(uiState.vpns) { uiState.vpns.count { it.enabled } }
    val vpnAuthNeeded = remember(uiState.vpns) {
        uiState.vpns.any { vpn ->
            vpn.enabled && (
                vpn.runtime.state.equals("auth_required", ignoreCase = true) ||
                    vpn.runtime.authUrl.isNotBlank()
                )
        }
    }
    val vpnHasError = remember(uiState.vpns) {
        uiState.vpns.any { vpn ->
            vpn.enabled && vpn.runtime.state.equals("error", ignoreCase = true)
        }
    }

    // 悬浮 Toast 定时自动消失
    val activeToast = uiState.toastEvent
    LaunchedEffect(activeToast?.id) {
        if (activeToast != null) {
            delay(2800L)
            stateHolder.dismissToast(activeToast.id)
        }
    }

    MihomoSkinBackdrop(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            // 1. 顶部共享简洁栏（48dp + 状态栏安全内边距）
            val activeModeMeta = remember(uiState.status.mode, uiState.config.mode) {
                resolveTopBarProxyMode(uiState.status.mode, uiState.config.mode)
            }
            MihomoTopBar(
                running = uiState.status.running,
                starting = uiState.status.starting,
                modeMeta = activeModeMeta,
                enabledVpnCount = enabledVpnCount,
                vpnAuthNeeded = vpnAuthNeeded,
                onSelectMode = { mode -> stateHolder.setMode(mode) },
                onToggleTheme = {
                    val nextMode = if (colors.isDark) "light" else "dark"
                    stateHolder.setThemeMode(nextMode)
                },
                onOpenVpnTab = {
                    selectedTabName = MainTab.VPN.name
                },
            )

            // 2. 主内容区 + 悬浮轻提示
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when (selectedTab) {
                    MainTab.PROXY -> {
                        ProxyScreen(
                            uiState = uiState,
                            stateHolder = stateHolder,
                            requestedGroupName = requestedProxyGroup,
                            onConsumedRequestedGroup = { requestedProxyGroup = null },
                            onRequestVpnPermission = onRequestVpnPermission,
                            onOpenSubscriptions = {
                                requestedSubTabName = SubscriptionTab.IMPORT.name
                                selectedTabName = MainTab.SUBSCRIPTIONS.name
                            },
                            onOpenVpnCenter = { selectedTabName = MainTab.VPN.name },
                        )
                    }

                    MainTab.VPN -> {
                        VpnCenterScreen(
                            uiState = uiState,
                            stateHolder = stateHolder,
                            onOpenVpnGroup = {
                                requestedProxyGroup = "VPN 出口"
                                selectedTabName = MainTab.PROXY.name
                            },
                        )
                    }

                    MainTab.SUBSCRIPTIONS -> {
                        val requestedSubTab = remember(requestedSubTabName) {
                            requestedSubTabName?.let { name ->
                                SubscriptionTab.entries.firstOrNull { it.name == name }
                            }
                        }
                        SubscriptionsScreen(
                            uiState = uiState,
                            stateHolder = stateHolder,
                            requestedTab = requestedSubTab,
                            onConsumedRequestedTab = { requestedSubTabName = null },
                        )
                    }

                    MainTab.DIAGNOSTICS -> {
                        DiagnosticsScreen(
                            uiState = uiState,
                            stateHolder = stateHolder,
                            onOpenProxyTab = { selectedTabName = MainTab.PROXY.name },
                        )
                    }

                    MainTab.SETTINGS -> {
                        SettingsScreen(
                            uiState = uiState,
                            stateHolder = stateHolder,
                            onRequestVpnPermission = onRequestVpnPermission,
                            onInstallUpdateApk = onInstallUpdateApk,
                            onOpenGroupStrategy = {
                                requestedSubTabName = SubscriptionTab.STRATEGY.name
                                selectedTabName = MainTab.SUBSCRIPTIONS.name
                            },
                        )
                    }
                }

                val toastBottomPadding = if (selectedTab == MainTab.PROXY) 70.dp else 10.dp
                androidx.compose.animation.AnimatedVisibility(
                    visible = activeToast != null,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = toastBottomPadding),
                ) {
                    if (activeToast != null) {
                        MihomoToastBanner(
                            message = activeToast.message,
                            tone = if (activeToast.isError) SemanticTone.Rose else SemanticTone.Emerald,
                            modifier = Modifier.clickable {
                                stateHolder.dismissToast(activeToast.id)
                            },
                        )
                    }
                }
            }

            // 3. 底部紧凑实时遥测条（首屏代理页紧贴底栏上方，展示实时速率与 Go 内核内存）
            if (selectedTab == MainTab.PROXY) {
                val goMemoryBytes = uiState.latestTraffic.memoryGoBytes.takeIf { it > 0L }
                    ?: uiState.status.memoryStats.goRuntimeBytes.takeIf { it > 0L }
                    ?: uiState.status.memoryStats.goHeapInuseBytes.takeIf { it > 0L }
                    ?: uiState.latestTraffic.memoryPssBytes.takeIf { it > 0L }
                    ?: uiState.status.memoryStats.processPssBytes.takeIf { it > 0L }
                    ?: uiState.latestTraffic.memoryRssBytes.takeIf { it > 0L }
                    ?: uiState.status.memoryStats.processRssBytes
                ProxyTelemetryBar(
                    running = uiState.status.running,
                    upBps = uiState.latestTraffic.upBps,
                    downBps = uiState.latestTraffic.downBps,
                    upTotalBytes = uiState.latestTraffic.upTotal,
                    downTotalBytes = uiState.latestTraffic.downTotal,
                    memoryBytes = goMemoryBytes,
                    onOptimizeMemory = { stateHolder.optimizeMemory("manual") },
                )
            }

            // 4. 极简 5 标签底部导航栏（代理 / VPN / 订阅 / 诊断 / 设置）
            val diagHighRisk = uiState.diagnostics.exitRiskReport?.verdict.equals("high_risk", ignoreCase = true)
            val diagHasWarn = (uiState.diagnostics.siteReport?.warnCount ?: 0) > 0
            MihomoBottomNavBar(
                selectedTab = selectedTab,
                enabledVpnCount = enabledVpnCount,
                vpnAuthNeeded = vpnAuthNeeded,
                vpnHasError = vpnHasError,
                subscriptionCount = uiState.subscriptions.size,
                diagHighRisk = diagHighRisk,
                diagHasWarn = diagHasWarn,
                hasUpdateAvailable = uiState.update.hasUpdate,
                onSelectTab = { tab -> selectedTabName = tab.name },
            )
        }
    }
}

internal data class TopBarModeMeta(
    val value: String,
    val label: String,
    val tone: SemanticTone,
)

internal val TOP_BAR_PROXY_MODES = listOf(
    TopBarModeMeta("rule", "规则", SemanticTone.Accent),
    TopBarModeMeta("global", "全局", SemanticTone.Amber),
    TopBarModeMeta("direct", "直连", SemanticTone.Emerald),
)

internal fun resolveTopBarProxyMode(statusMode: String, configMode: String): TopBarModeMeta {
    val norm = statusMode.ifBlank { configMode }.trim().lowercase()
    return TOP_BAR_PROXY_MODES.firstOrNull { it.value == norm } ?: TOP_BAR_PROXY_MODES.first()
}

internal fun formatSessionTrafficSummary(
    running: Boolean,
    upTotalBytes: Long,
    downTotalBytes: Long,
): String {
    if (!running) return "本次累计 0 B"
    val safeUp = upTotalBytes.coerceAtLeast(0L)
    val safeDown = downTotalBytes.coerceAtLeast(0L)
    val total = safeUp + safeDown
    if (total <= 0L) return "本次累计 0 B"
    return "本次累计 ${formatBytes(total)} · ↑ ${formatBytes(safeUp)} · ↓ ${formatBytes(safeDown)}"
}

@Composable
private fun MihomoTopBar(
    running: Boolean,
    starting: Boolean,
    modeMeta: TopBarModeMeta,
    enabledVpnCount: Int,
    vpnAuthNeeded: Boolean,
    onSelectMode: (String) -> Unit,
    onToggleTheme: () -> Unit,
    onOpenVpnTab: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val statusDotColor = when {
        starting -> colors.amber
        running -> colors.emerald
        else -> colors.accent
    }
    var modeMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.barBg)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(statusDotColor),
            )

            Text(
                text = "MihomoTurbo",
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.weight(1f))

            Box {
                MihomoBadge(
                    text = modeMeta.label,
                    tone = modeMeta.tone,
                    modifier = Modifier.clickable(
                        role = Role.Button,
                        onClick = { modeMenuExpanded = true },
                    ),
                )

                DropdownMenu(
                    expanded = modeMenuExpanded,
                    onDismissRequest = { modeMenuExpanded = false },
                    shape = RoundedCornerShape(10.dp),
                    containerColor = colors.modalSurface,
                    tonalElevation = 0.dp,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, colors.border),
                ) {
                    TOP_BAR_PROXY_MODES.forEach { option ->
                        val selected = option.value == modeMeta.value
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label,
                                    color = if (selected) colors.accent else colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            },
                            trailingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = MihomoIcons.Check,
                                        contentDescription = "当前模式",
                                        tint = colors.accent,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp),
                            onClick = {
                                modeMenuExpanded = false
                                if (!selected) {
                                    onSelectMode(option.value)
                                }
                            },
                        )
                    }
                }
            }

            if (vpnAuthNeeded) {
                MihomoBadge(
                    text = "VPN 待授权",
                    tone = SemanticTone.Amber,
                    showDot = true,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onOpenVpnTab),
                )
            } else if (enabledVpnCount > 0) {
                MihomoBadge(
                    text = "VPN $enabledVpnCount",
                    tone = SemanticTone.Violet,
                    showDot = running,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onOpenVpnTab),
                )
            }

            MihomoIconButton(
                icon = if (colors.isDark) MihomoIcons.Sun else MihomoIcons.Moon,
                contentDescription = if (colors.isDark) "切换为浅色主题" else "切换为深色主题",
                onClick = onToggleTheme,
                size = 32.dp,
                iconSize = 15.dp,
            )
        }

        MihomoHairlineDivider()
    }
}

@Composable
private fun ProxyTelemetryBar(
    running: Boolean,
    upBps: Long,
    downBps: Long,
    upTotalBytes: Long,
    downTotalBytes: Long,
    memoryBytes: Long,
    onOptimizeMemory: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val upText = formatSpeedBps(if (running) upBps else 0L)
    val downText = formatSpeedBps(if (running) downBps else 0L)
    val sessionTotalText = formatSessionTrafficSummary(running, upTotalBytes, downTotalBytes)
    val memText = formatMemoryBytes(memoryBytes)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.barBg),
    ) {
        MihomoHairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = MihomoIcons.ArrowUp,
                            contentDescription = "上行速率",
                            tint = colors.emerald,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = upText,
                            color = colors.textSecondary,
                            style = MihomoTextStyles.tabularSmall.copy(fontSize = 11.5.sp),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = MihomoIcons.ArrowDown,
                            contentDescription = "下行速率",
                            tint = colors.accent,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = downText,
                            color = colors.textSecondary,
                            style = MihomoTextStyles.tabularSmall.copy(fontSize = 11.5.sp),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                Text(
                    text = sessionTotalText,
                    color = colors.textMuted,
                    style = MihomoTextStyles.tabularSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val memShape = RoundedCornerShape(6.dp)
            Row(
                modifier = Modifier
                    .height(24.dp)
                    .clip(memShape)
                    .background(colors.insetBg, memShape)
                    .border(1.dp, colors.border, memShape)
                    .clickable(role = Role.Button, onClick = onOptimizeMemory)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = MihomoIcons.Cpu,
                    contentDescription = "Go 内核内存，点击释放",
                    tint = colors.textMuted,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = memText,
                    color = colors.textSecondary,
                    style = MihomoTextStyles.tabularSmall.copy(fontSize = 11.sp),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun MihomoBottomNavBar(
    selectedTab: MainTab,
    enabledVpnCount: Int,
    vpnAuthNeeded: Boolean,
    vpnHasError: Boolean,
    subscriptionCount: Int,
    diagHighRisk: Boolean,
    diagHasWarn: Boolean,
    hasUpdateAvailable: Boolean,
    onSelectTab: (MainTab) -> Unit,
) {
    val colors = MihomoTheme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.barBg),
    ) {
        MihomoHairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            MainTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val badgeText: String? = when (tab) {
                    MainTab.VPN -> formatNavBadgeCount(enabledVpnCount)
                    MainTab.SUBSCRIPTIONS -> formatNavBadgeCount(subscriptionCount)
                    else -> null
                }
                val badgeTone: SemanticTone = when (tab) {
                    MainTab.VPN -> when {
                        vpnAuthNeeded -> SemanticTone.Amber
                        vpnHasError -> SemanticTone.Rose
                        else -> SemanticTone.Violet
                    }
                    MainTab.DIAGNOSTICS -> when {
                        diagHighRisk -> SemanticTone.Rose
                        diagHasWarn -> SemanticTone.Amber
                        else -> SemanticTone.Neutral
                    }
                    MainTab.SUBSCRIPTIONS -> SemanticTone.Neutral
                    MainTab.SETTINGS -> if (hasUpdateAvailable) SemanticTone.Accent else SemanticTone.Neutral
                    else -> SemanticTone.Neutral
                }
                val showAlertDot = (tab == MainTab.VPN && (vpnAuthNeeded || vpnHasError)) ||
                    (tab == MainTab.DIAGNOSTICS && (diagHighRisk || diagHasWarn)) ||
                    (tab == MainTab.SETTINGS && hasUpdateAvailable)

                BottomNavItem(
                    tab = tab,
                    selected = selected,
                    badgeText = badgeText,
                    badgeTone = badgeTone,
                    showAlertDot = showAlertDot,
                    onClick = { onSelectTab(tab) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private fun formatNavBadgeCount(count: Int): String? = when {
    count <= 0 -> null
    count > 99 -> "99+"
    else -> count.toString()
}

@Composable
private fun BottomNavItem(
    tab: MainTab,
    selected: Boolean,
    badgeText: String?,
    badgeTone: SemanticTone,
    showAlertDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val tint = if (selected) colors.accent else colors.textMuted
    val pillBg = if (selected) colors.accentBg else Color.Transparent
    val interactionSource = remember { MutableInteractionSource() }

    val barBase = colors.barBg.copy(alpha = 1f)
    val (badgeBg, badgeFg) = when (badgeTone) {
        SemanticTone.Amber -> {
            val fg = if (colors.amber.luminance() > 0.27f) Color(0xFF09090B) else Color.White
            colors.amber to fg
        }
        SemanticTone.Rose -> {
            val fg = if (colors.rose.luminance() > 0.27f) Color(0xFF09090B) else Color.White
            colors.rose to fg
        }
        SemanticTone.Violet -> {
            val accentRef = if (selected) colors.accent else colors.violet
            val bg = lerp(barBase, accentRef, if (colors.isDark) 0.34f else 0.16f)
            bg to accentRef
        }
        else -> {
            if (selected) {
                val bg = lerp(barBase, colors.accent, if (colors.isDark) 0.32f else 0.16f)
                bg to colors.accent
            } else {
                val bg = lerp(barBase, colors.textMuted, if (colors.isDark) 0.28f else 0.14f)
                bg to colors.textSecondary
            }
        }
    }

    Column(
        modifier = modifier
            .height(52.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(26.dp),
            contentAlignment = Alignment.Center,
        ) {
            // 选中态底胶囊：5 标签窄屏下收窄至 44dp，居中稳固且不随角标偏移
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(8.dp))
                    .background(pillBg),
            )

            // 严格居中的 18dp 图标
            Icon(
                imageVector = tab.icon,
                contentDescription = tab.label,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )

            // 锚定于居中图标右上角向右自然伸展的微角标，避免窄屏 360dp 夹紧与裁切
            if (badgeText != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 26.dp, y = (-2).dp)
                        .wrapContentSize(align = Alignment.TopStart, unbounded = true)
                        .defaultMinSize(minWidth = 14.dp, minHeight = 14.dp)
                        .clip(CircleShape)
                        .background(badgeBg, CircleShape)
                        .border(1.5.dp, barBase, CircleShape)
                        .padding(
                            horizontal = if (badgeText.length > 1) 3.5.dp else 1.5.dp,
                            vertical = 1.dp,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = badgeText,
                        color = badgeFg,
                        style = MihomoTextStyles.tabularSmall.copy(
                            fontSize = 8.5.sp,
                            lineHeight = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else if (showAlertDot) {
                val dotColor = when (badgeTone) {
                    SemanticTone.Rose -> colors.rose
                    SemanticTone.Accent -> colors.accent
                    else -> colors.amber
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 27.dp, y = 1.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor, CircleShape)
                        .border(1.5.dp, barBase, CircleShape),
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = tab.label,
            color = tint,
            fontSize = 10.5.sp,
            lineHeight = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
