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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.mihomoturbo.phone.ui.components.formatMemoryBytes
import com.mihomoturbo.phone.ui.components.formatSpeedBps
import com.mihomoturbo.phone.ui.components.resolveColors
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.proxy.ProxyScreen
import com.mihomoturbo.phone.ui.settings.SettingsScreen
import com.mihomoturbo.phone.ui.subscriptions.SubscriptionsScreen
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import com.mihomoturbo.phone.ui.vpn.VpnCenterScreen
import kotlinx.coroutines.delay

/**
 * MihomoTurbo 手机版单 Activity 主入口。
 * 采用 Edge-to-Edge 沉浸布局、共享简洁顶栏、4 标签极简底栏与底部实时遥测条。
 */
class MainActivity : ComponentActivity() {

    private var pendingVpnPermissionIsReload: Boolean = false
    private var notificationPermissionRequested: Boolean = false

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

            MihomoTheme(themeMode = uiState.config.themeMode) {
                MihomoMainShell(
                    uiState = uiState,
                    stateHolder = stateHolder,
                    onRequestVpnPermission = ::launchVpnPermission,
                )
            }
        }
    }

    private fun launchVpnPermission(intent: Intent, isReload: Boolean) {
        ensureNotificationPermissionIfNeeded()
        pendingVpnPermissionIsReload = isReload
        vpnPermissionLauncher.launch(intent)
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
    SETTINGS("设置", MihomoIcons.Settings),
}

@Composable
private fun MihomoMainShell(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    onRequestVpnPermission: (intent: Intent, isReload: Boolean) -> Unit,
) {
    val colors = MihomoTheme.colors

    var selectedTabName by rememberSaveable { mutableStateOf(MainTab.PROXY.name) }
    val selectedTab = remember(selectedTabName) {
        runCatching { MainTab.valueOf(selectedTabName) }.getOrDefault(MainTab.PROXY)
    }
    var requestedProxyGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var openPerAppFlag by rememberSaveable { mutableStateOf(false) }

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.rootBg),
    ) {
        // 1. 顶部共享简洁栏（48dp + 状态栏安全内边距）
        MihomoTopBar(
            selectedTab = selectedTab,
            running = uiState.status.running,
            starting = uiState.status.starting,
            enabledVpnCount = enabledVpnCount,
            vpnAuthNeeded = vpnAuthNeeded,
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
                        onOpenPerApp = {
                            openPerAppFlag = true
                            selectedTabName = MainTab.SETTINGS.name
                        },
                        onOpenSubscriptions = {
                            selectedTabName = MainTab.SUBSCRIPTIONS.name
                        },
                        onOpenVpnCenter = {
                            selectedTabName = MainTab.VPN.name
                        },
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
                    SubscriptionsScreen(
                        uiState = uiState,
                        stateHolder = stateHolder,
                    )
                }

                MainTab.SETTINGS -> {
                    SettingsScreen(
                        uiState = uiState,
                        stateHolder = stateHolder,
                        initialOpenPerApp = openPerAppFlag,
                        onConsumedInitialPerApp = { openPerAppFlag = false },
                    )
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = activeToast != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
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

        // 3. 底部紧凑实时遥测条（首屏代理页紧贴底栏上方，复刻精简模式状态条）
        if (selectedTab == MainTab.PROXY) {
            ProxyTelemetryBar(
                running = uiState.status.running,
                upBps = uiState.latestTraffic.upBps,
                downBps = uiState.latestTraffic.downBps,
                rssBytes = uiState.latestTraffic.memoryRssBytes
                    .takeIf { it > 0L }
                    ?: uiState.status.memoryStats.processRssBytes,
                onOptimizeMemory = { stateHolder.optimizeMemory("manual") },
            )
        }

        // 4. 极简 4 标签底部导航栏
        MihomoBottomNavBar(
            selectedTab = selectedTab,
            enabledVpnCount = enabledVpnCount,
            vpnAuthNeeded = vpnAuthNeeded,
            vpnHasError = vpnHasError,
            subscriptionCount = uiState.subscriptions.size,
            onSelectTab = { tab -> selectedTabName = tab.name },
        )
    }
}

@Composable
private fun MihomoTopBar(
    selectedTab: MainTab,
    running: Boolean,
    starting: Boolean,
    enabledVpnCount: Int,
    vpnAuthNeeded: Boolean,
    onToggleTheme: () -> Unit,
    onOpenVpnTab: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val statusDotColor = when {
        starting -> colors.amber
        running -> colors.emerald
        else -> colors.accent
    }
    val modeBadgeText = if (selectedTab == MainTab.PROXY) "精简" else selectedTab.label

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.cardBg)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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

            MihomoBadge(
                text = modeBadgeText,
                tone = SemanticTone.Accent,
            )

            Spacer(modifier = Modifier.weight(1f))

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
    rssBytes: Long,
    onOptimizeMemory: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val upText = formatSpeedBps(if (running) upBps else 0L)
    val downText = formatSpeedBps(if (running) downBps else 0L)
    val memText = formatMemoryBytes(rssBytes)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.cardBg),
    ) {
        MihomoHairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .padding(horizontal = 12.dp),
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

            Spacer(modifier = Modifier.weight(1f))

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
                    contentDescription = "点击释放内存",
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
    onSelectTab: (MainTab) -> Unit,
) {
    val colors = MihomoTheme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.cardBg),
    ) {
        MihomoHairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MainTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val badgeText: String? = when (tab) {
                    MainTab.VPN -> if (enabledVpnCount > 0) enabledVpnCount.toString() else null
                    MainTab.SUBSCRIPTIONS -> if (subscriptionCount > 0) subscriptionCount.toString() else null
                    else -> null
                }
                val badgeTone: SemanticTone = when (tab) {
                    MainTab.VPN -> when {
                        vpnAuthNeeded -> SemanticTone.Amber
                        vpnHasError -> SemanticTone.Rose
                        else -> SemanticTone.Violet
                    }
                    MainTab.SUBSCRIPTIONS -> SemanticTone.Neutral
                    else -> SemanticTone.Neutral
                }
                val showAlertDot = tab == MainTab.VPN && (vpnAuthNeeded || vpnHasError)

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
    val pillBg = if (selected) colors.accentBg else colors.cardBg
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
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
                .height(26.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(pillBg)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tab.label,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
                if (badgeText != null) {
                    val toneColors = badgeTone.resolveColors()
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(toneColors.background)
                            .border(1.dp, toneColors.border, RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 0.5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = badgeText,
                            color = toneColors.foreground,
                            style = MihomoTextStyles.tabularSmall.copy(
                                fontSize = 9.5.sp,
                                lineHeight = 11.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                } else if (showAlertDot) {
                    val toneColors = badgeTone.resolveColors()
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(toneColors.foreground),
                    )
                }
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
        )
    }
}
