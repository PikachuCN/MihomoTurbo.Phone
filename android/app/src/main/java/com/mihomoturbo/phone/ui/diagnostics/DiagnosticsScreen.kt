package com.mihomoturbo.phone.ui.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mihomoturbo.phone.core.DiagnosticsTargetOption
import com.mihomoturbo.phone.core.ExitIPInfo
import com.mihomoturbo.phone.core.ExitIPProfileSlot
import com.mihomoturbo.phone.core.ExitRiskReport
import com.mihomoturbo.phone.core.ProxyGroupView
import com.mihomoturbo.phone.core.SiteRouteItem
import com.mihomoturbo.phone.core.StreamingReport
import com.mihomoturbo.phone.data.AppStateHolder
import com.mihomoturbo.phone.data.AppUiState
import com.mihomoturbo.phone.data.DiagnosticsUiState
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoEmptyState
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoIconButton
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSectionHeader
import com.mihomoturbo.phone.ui.components.MihomoSegmentedControl
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.MihomoTextField
import com.mihomoturbo.phone.ui.components.SegmentOption
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.components.cleanNodeDisplayName
import com.mihomoturbo.phone.ui.components.resolveColors
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme

private enum class DiagnosticsSubTab(val label: String) {
    EXIT_RISK("出口与风险"),
    SITE_ROUTING("网站分流"),
}

private val DiagnosticsSubTabOptions = DiagnosticsSubTab.entries.map { tab ->
    SegmentOption(tab, tab.label)
}

private val TargetKindOptions = listOf(
    SegmentOption("active", "当前出口"),
    SegmentOption("node", "指定节点"),
    SegmentOption("direct", "本机直连"),
)

private enum class SiteCategoryFilter(val key: String, val label: String) {
    ALL("all", "全部"),
    DOMESTIC("domestic", "国内直连"),
    OVERSEAS("overseas", "海外通用"),
    SOCIAL_DEV("social_dev", "开发社交"),
    AI("ai", "AI 服务"),
    STREAMING("streaming", "流媒体"),
    WARN("warn", "仅看异常"),
}

/**
 * 独立一级「诊断」主界面：
 * - 顶部固定双子选项卡（出口与风险 / 网站分流）
 * - 下方紧凑检测目标控制条（当前出口 / 指定节点 / 本机直连 + 一键全测 + 隐私打码 + 复制摘要）
 * - 出口与风险：多分组出口槽位胶囊、0-100 环形纯净度仪表盘、6 格详情、标签流与防风控建议、5 大 AI 与 6 大流媒体双列矩阵
 * - 网站分流：自定义域名测试、分流概览与分类筛选、20 站流式实时刷新与点击单站复测
 */
@Composable
fun DiagnosticsScreen(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    onOpenProxyTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors
    val diag = uiState.diagnostics

    var selectedSubTabName by rememberSaveable { mutableStateOf(DiagnosticsSubTab.EXIT_RISK.name) }
    val selectedSubTab = remember(selectedSubTabName) {
        DiagnosticsSubTab.entries.firstOrNull { it.name == selectedSubTabName }
            ?: DiagnosticsSubTab.EXIT_RISK
    }

    var showTargetPicker by remember { mutableStateOf(false) }
    var customInput by rememberSaveable { mutableStateOf("") }
    var siteFilterKey by rememberSaveable { mutableStateOf(SiteCategoryFilter.ALL.key) }
    val selectedSiteFilter = remember(siteFilterKey) {
        SiteCategoryFilter.entries.firstOrNull { it.key == siteFilterKey } ?: SiteCategoryFilter.ALL
    }

    val exitScrollState = rememberScrollState()
    val sitesScrollState = rememberScrollState()

    // 首次进入且可选节点为空时静默同步一次候选列表（不发起任何外部网络探测）
    LaunchedEffect(uiState.initialized, uiState.totalNodeCount, uiState.vpns.size) {
        if (uiState.initialized && diag.targetOptions.isEmpty() && (uiState.totalNodeCount > 0 || uiState.vpns.isNotEmpty())) {
            stateHolder.refreshDiagTargets()
        }
    }

    val hasAnyReport = diag.exitRiskReport != null || diag.streamingReport != null || diag.siteReport != null

    val copySummary: () -> Unit = {
        val summaryText = buildDiagnosticsSummaryText(
            exitRiskReport = diag.exitRiskReport,
            streamingReport = diag.streamingReport,
            siteReport = diag.siteReport,
            maskIp = diag.maskIp,
        )
        if (summaryText.isBlank()) {
            stateHolder.showToast("暂无诊断结果可复制", isError = true)
        } else {
            copyTextToClipboard(context, "MihomoTurbo 诊断摘要", summaryText)
            stateHolder.showToast(
                if (diag.maskIp) "已复制诊断摘要（出口 IP 已打码）" else "已复制诊断摘要",
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部固定双子选项卡栏（对齐 SettingsScreen 固定顶栏风格）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.barBg)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            MihomoSegmentedControl(
                options = DiagnosticsSubTabOptions,
                selectedValue = selectedSubTab,
                onSelect = { selectedSubTabName = it.name },
                equalWidth = true,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        MihomoHairlineDivider()

        // 独立滚动主内容区（不遮盖 MihomoSkinBackdrop 光学光场）
        when (selectedSubTab) {
            DiagnosticsSubTab.EXIT_RISK -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(exitScrollState)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DiagnosticsTargetControlCard(
                        diag = diag,
                        hasAnyReport = hasAnyReport,
                        onSelectTargetKind = { kind ->
                            if (kind == "node") {
                                stateHolder.setDiagTarget(
                                    kind = "node",
                                    targetId = diag.selectedTargetId,
                                    targetName = diag.selectedTargetName,
                                    targetType = diag.selectedTargetType,
                                )
                                if (diag.targetOptions.isEmpty()) {
                                    stateHolder.refreshDiagTargets()
                                }
                            } else {
                                stateHolder.setDiagTarget(kind = kind)
                            }
                        },
                        onOpenTargetPicker = {
                            stateHolder.refreshDiagTargets()
                            showTargetPicker = true
                        },
                        onRunFullDiagnostics = { stateHolder.runFullDiagnostics() },
                        onToggleMaskIp = { stateHolder.toggleDiagMaskIp() },
                        onCopySummary = copySummary,
                    )

                    ExitRiskTabContent(
                        uiState = uiState,
                        diag = diag,
                        stateHolder = stateHolder,
                        onOpenProxyTab = onOpenProxyTab,
                        onCopyIp = { displayedIp ->
                            if (displayedIp.isNotBlank() && displayedIp != "--") {
                                copyTextToClipboard(context, "出口 IP", displayedIp)
                                stateHolder.showToast(
                                    if (diag.maskIp) "已复制打码出口 IP" else "已复制出口 IP: $displayedIp",
                                )
                            }
                        },
                    )
                }
            }

            DiagnosticsSubTab.SITE_ROUTING -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(sitesScrollState)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DiagnosticsTargetControlCard(
                        diag = diag,
                        hasAnyReport = hasAnyReport,
                        onSelectTargetKind = { kind ->
                            if (kind == "node") {
                                stateHolder.setDiagTarget(
                                    kind = "node",
                                    targetId = diag.selectedTargetId,
                                    targetName = diag.selectedTargetName,
                                    targetType = diag.selectedTargetType,
                                )
                                if (diag.targetOptions.isEmpty()) {
                                    stateHolder.refreshDiagTargets()
                                }
                            } else {
                                stateHolder.setDiagTarget(kind = kind)
                            }
                        },
                        onOpenTargetPicker = {
                            stateHolder.refreshDiagTargets()
                            showTargetPicker = true
                        },
                        onRunFullDiagnostics = { stateHolder.runFullDiagnostics() },
                        onToggleMaskIp = { stateHolder.toggleDiagMaskIp() },
                        onCopySummary = copySummary,
                    )

                    SiteRoutingTabContent(
                        uiState = uiState,
                        diag = diag,
                        customInput = customInput,
                        onCustomInputChange = { customInput = it },
                        selectedFilter = selectedSiteFilter,
                        onSelectFilter = { siteFilterKey = it.key },
                        stateHolder = stateHolder,
                    )
                }
            }
        }
    }

    if (showTargetPicker) {
        TargetNodePickerSheet(
            options = diag.targetOptions,
            selectedTargetId = diag.selectedTargetId,
            selectedTargetType = diag.selectedTargetType,
            onSelect = { option ->
                stateHolder.setDiagTarget(
                    kind = "node",
                    targetId = option.id,
                    targetName = option.name,
                    targetType = option.kind,
                )
                showTargetPicker = false
            },
            onDismiss = { showTargetPicker = false },
        )
    }
}

@Composable
private fun DiagnosticsTargetControlCard(
    diag: DiagnosticsUiState,
    hasAnyReport: Boolean,
    onSelectTargetKind: (String) -> Unit,
    onOpenTargetPicker: () -> Unit,
    onRunFullDiagnostics: () -> Unit,
    onToggleMaskIp: () -> Unit,
    onCopySummary: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val anyRunning = diag.runningExitRisk || diag.runningStreaming || diag.runningSites
    val selectedOption: DiagnosticsTargetOption? = remember(
        diag.targetOptions,
        diag.selectedTargetId,
        diag.selectedTargetType,
    ) {
        diag.targetOptions.firstOrNull {
            it.id == diag.selectedTargetId && it.kind.equals(diag.selectedTargetType, ignoreCase = true)
        } ?: diag.targetOptions.firstOrNull { it.id == diag.selectedTargetId }
    }

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoSegmentedControl(
                options = TargetKindOptions,
                selectedValue = diag.targetKind,
                onSelect = onSelectTargetKind,
                equalWidth = true,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (diag.targetKind == "node") {
                val selectorShape = RoundedCornerShape(8.dp)
                val targetLabel = when {
                    selectedOption != null -> cleanNodeDisplayName(
                        selectedOption.displayName.ifBlank { selectedOption.name },
                    )
                    diag.selectedTargetName.isNotBlank() -> cleanNodeDisplayName(diag.selectedTargetName)
                    else -> "选择待检测的节点或 VPN 隧道"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(selectorShape)
                        .background(colors.insetBg, selectorShape)
                        .border(1.dp, colors.border, selectorShape)
                        .clickable(role = Role.Button, onClick = onOpenTargetPicker)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (selectedOption?.kind.equals("vpn", ignoreCase = true)) {
                        MihomoBadge(text = "VPN", tone = SemanticTone.Violet)
                    }
                    Text(
                        text = targetLabel,
                        color = if (selectedOption != null || diag.selectedTargetName.isNotBlank()) {
                            colors.textPrimary
                        } else {
                            colors.textMuted
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!selectedOption?.protocol.isNullOrBlank()) {
                        MihomoBadge(
                            text = selectedOption!!.protocol.uppercase(),
                            tone = SemanticTone.Neutral,
                        )
                    }
                    Icon(
                        imageVector = MihomoIcons.ChevronDown,
                        contentDescription = "选择节点",
                        tint = colors.textMuted,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MihomoButton(
                    text = if (anyRunning) "检测进行中..." else "一键全测",
                    onClick = onRunFullDiagnostics,
                    variant = MihomoButtonVariant.Primary,
                    leadingIcon = MihomoIcons.Radar,
                    loading = anyRunning,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )

                MihomoIconButton(
                    icon = if (diag.maskIp) MihomoIcons.EyeOff else MihomoIcons.Eye,
                    contentDescription = if (diag.maskIp) "关闭 IP 隐私打码" else "开启 IP 隐私打码",
                    onClick = onToggleMaskIp,
                    tone = if (diag.maskIp) SemanticTone.Accent else SemanticTone.Neutral,
                    active = diag.maskIp,
                    size = 32.dp,
                    iconSize = 15.dp,
                )

                MihomoIconButton(
                    icon = MihomoIcons.Copy,
                    contentDescription = "复制纯文本诊断摘要",
                    onClick = onCopySummary,
                    enabled = hasAnyReport,
                    size = 32.dp,
                    iconSize = 15.dp,
                )
            }
        }
    }
}

@Composable
private fun ExitRiskTabContent(
    uiState: AppUiState,
    diag: DiagnosticsUiState,
    stateHolder: AppStateHolder,
    onOpenProxyTab: () -> Unit,
    onCopyIp: (String) -> Unit,
) {
    val exitReport = diag.exitRiskReport
    val streamingReport = diag.streamingReport
    val activeMode = (uiState.status.mode.ifBlank { uiState.config.mode }).trim().lowercase()
    val showRouteHint = diag.targetKind == "active" && activeMode == "rule"

    // 1. 联动快捷栏：指定节点测出后支持一键应用到手动 select 分组；当前出口高风险时支持跳转代理页
    val testedNodeName = when {
        diag.targetKind == "node" && exitReport?.targetKind == "node" && exitReport.targetName.isNotBlank() ->
            exitReport.targetName
        diag.targetKind == "node" && streamingReport?.targetKind == "node" && streamingReport.targetName.isNotBlank() ->
            streamingReport.targetName
        else -> ""
    }
    val applicableGroups = remember(uiState.groups, testedNodeName) {
        if (testedNodeName.isNotBlank()) {
            resolveApplicableGroupsForNode(uiState.groups, testedNodeName)
        } else {
            emptyList()
        }
    }

    if (applicableGroups.isNotEmpty()) {
        QuickApplyNodeCard(
            proxyName = testedNodeName,
            groups = applicableGroups,
            onApplyToGroup = { groupName ->
                stateHolder.applyDiagnosedNode(groupName, testedNodeName)
            },
        )
    }

    if (diag.targetKind == "active" && exitReport?.verdict.equals("high_risk", ignoreCase = true)) {
        MihomoInlineBanner(
            text = "当前出口综合风控等级较高，建议立即切换至更纯净的手动节点",
            tone = SemanticTone.Rose,
            icon = MihomoIcons.ShieldAlert,
            actionLabel = "去切换节点",
            onAction = onOpenProxyTab,
        )
    }

    // 2. 出口 IP 纯净度与风险画像卡
    ExitIpProfileCard(
        report = exitReport,
        running = diag.runningExitRisk,
        error = diag.exitRiskError,
        progressMessage = diag.exitProgressMessage,
        maskIp = diag.maskIp,
        onRetest = { stateHolder.runExitRiskCheck() },
        onCopyIp = onCopyIp,
    )

    // 3. 5 大 AI 平台解锁矩阵卡
    AiUnlockMatrixCard(
        report = exitReport,
        running = diag.runningExitRisk,
        showRouteHint = showRouteHint,
        onRetest = { stateHolder.runExitRiskCheck() },
    )

    // 4. 6 大流媒体解锁矩阵卡
    StreamingUnlockMatrixCard(
        report = streamingReport,
        running = diag.runningStreaming,
        error = diag.streamingError,
        showRouteHint = showRouteHint,
        onRetest = { stateHolder.runStreamingCheck() },
    )
}

@Composable
private fun QuickApplyNodeCard(
    proxyName: String,
    groups: List<ProxyGroupView>,
    onApplyToGroup: (groupName: String) -> Unit,
) {
    val colors = MihomoTheme.colors
    val cleanName = cleanNodeDisplayName(proxyName)

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(11.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = MihomoIcons.Zap,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "应用「$cleanName」至手动策略组",
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                groups.forEach { group ->
                    val alreadyApplied = group.now == proxyName
                    val chipShape = RoundedCornerShape(7.dp)
                    val bg = if (alreadyApplied) colors.emeraldBg else colors.accentBg
                    val borderColor = if (alreadyApplied) colors.emeraldBorder else colors.accentBorder
                    val fg = if (alreadyApplied) colors.emerald else colors.accent

                    Row(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(chipShape)
                            .background(bg, chipShape)
                            .border(1.dp, borderColor, chipShape)
                            .clickable(
                                enabled = !alreadyApplied,
                                role = Role.Button,
                                onClick = { onApplyToGroup(group.name) },
                            )
                            .padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (alreadyApplied) {
                            Icon(
                                imageVector = MihomoIcons.Check,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                        Text(
                            text = if (alreadyApplied) "${group.name} (已生效)" else "设为 ${group.name}",
                            color = fg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExitIpProfileCard(
    report: ExitRiskReport?,
    running: Boolean,
    error: String?,
    progressMessage: String,
    maskIp: Boolean,
    onRetest: () -> Unit,
    onCopyIp: (String) -> Unit,
) {
    val colors = MihomoTheme.colors

    var selectedSlotKey by remember(report?.generatedAt, report?.exitSlots) {
        mutableStateOf(report?.let { resolveDefaultExitSlot(it)?.slotKey }.orEmpty())
    }
    val activeSlot: ExitIPProfileSlot? = remember(report, selectedSlotKey) {
        if (report == null || report.exitSlots.isEmpty()) {
            null
        } else {
            report.exitSlots.firstOrNull { it.slotKey == selectedSlotKey }
                ?: resolveDefaultExitSlot(report)
        }
    }

    val displayedIpInfo: ExitIPInfo = activeSlot?.exitIp ?: report?.exitIp ?: ExitIPInfo()
    val displayedScore = activeSlot?.purityScore ?: report?.purityScore ?: 0.0
    val displayedVerdict = activeSlot?.verdict?.ifBlank { null } ?: report?.verdict.orEmpty()
    val displayedVerdictTitle = activeSlot?.verdictTitle?.ifBlank { null }
        ?: report?.verdictTitle?.ifBlank { null }
        ?: formatVerdictVisual(displayedVerdict).label
    val displayedRiskLevel = activeSlot?.riskLevel?.ifBlank { null }
        ?: report?.riskLevel?.ifBlank { null }
        ?: displayedIpInfo.riskLevel
    val displayedRiskTags = activeSlot?.riskTags ?: report?.riskTags.orEmpty()
    val displayedPositiveTags = activeSlot?.positiveTags ?: report?.positiveTags.orEmpty()

    val headerSubtitle = when {
        running && progressMessage.isNotBlank() -> progressMessage
        running -> "正在探测真实出口 IP 与风控特征..."
        report != null -> buildString {
            val target = cleanNodeDisplayName(report.targetName).ifBlank { "当前出口" }
            append(target)
            val dur = formatDiagDurationMs(report.durationMs)
            if (dur.isNotEmpty()) {
                append(" · 耗时 ")
                append(dur)
            }
        }
        else -> "真实出口纯净度、住宅/机房画像与防跳 IP 稳定性评估"
    }

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MihomoSectionHeader(
                title = "出口 IP 与风控画像",
                subtitle = headerSubtitle,
                trailing = {
                    MihomoButton(
                        text = if (running) "检测中" else "重测",
                        onClick = onRetest,
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.RefreshCw,
                        loading = running,
                        compact = true,
                    )
                },
            )

            if (!error.isNullOrBlank()) {
                MihomoInlineBanner(
                    text = maskIpInText(error, maskIp),
                    tone = SemanticTone.Rose,
                    icon = MihomoIcons.ShieldAlert,
                )
            }

            if (report == null) {
                MihomoEmptyState(
                    icon = MihomoIcons.ShieldCheck,
                    title = if (running) "正在分析出口 IP..." else "尚未检测出口与风控",
                    description = "点击「一键全测」或「重测」，获取出口纯净度评分、家宽/机房特征与防风控建议。",
                    actionLabel = if (running) null else "立即检测",
                    actionIcon = MihomoIcons.Radar,
                    onAction = if (running) null else onRetest,
                    inCard = false,
                )
            } else {
                if (report.error.isNotBlank() && report.error != error) {
                    MihomoInlineBanner(
                        text = maskIpInText(report.error, maskIp),
                        tone = SemanticTone.Amber,
                        icon = MihomoIcons.AlertCircle,
                    )
                }

                // 多分组出口槽位胶囊切换（仅规则模式下出现不同落地出口时展示）
                if (report.exitSlots.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        report.exitSlots.forEach { slot ->
                            val isSelected = slot.slotKey == activeSlot?.slotKey
                            val pillShape = RoundedCornerShape(7.dp)
                            val bg = if (isSelected) colors.accentBg else colors.insetBg
                            val borderColor = if (isSelected) colors.accentBorder else colors.border
                            val fg = if (isSelected) colors.accent else colors.textSecondary
                            val roleText = formatSlotPillLabel(slot)
                            val nodeSuffix = cleanNodeDisplayName(slot.proxyName)

                            Row(
                                modifier = Modifier
                                    .height(28.dp)
                                    .clip(pillShape)
                                    .background(bg, pillShape)
                                    .border(1.dp, borderColor, pillShape)
                                    .clickable(
                                        role = Role.Tab,
                                        onClick = { selectedSlotKey = slot.slotKey },
                                    )
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                val slotTone = formatVerdictVisual(slot.verdict).tone.resolveColors()
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(slotTone.foreground),
                                )
                                Text(
                                    text = if (nodeSuffix.isNotBlank()) "$roleText · $nodeSuffix" else roleText,
                                    color = fg,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }

                // 环形仪表盘 + 核心判定摘要
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PurityScoreRing(
                        score = displayedScore,
                        verdict = displayedVerdict,
                        size = 86.dp,
                        strokeWidth = 6.5.dp,
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = displayedVerdictTitle,
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            val verdictVis = formatVerdictVisual(displayedVerdict)
                            MihomoBadge(
                                text = verdictVis.label,
                                tone = verdictVis.tone,
                                showDot = true,
                            )
                            MihomoBadge(
                                text = if (report.manualSelectSafe) "防跳 IP 稳定" else "存在跳 IP 风险",
                                tone = if (report.manualSelectSafe) SemanticTone.Emerald else SemanticTone.Rose,
                                showDot = true,
                            )
                            if (report.aiRoutingEnabled) {
                                MihomoBadge(text = "AI 专用分流", tone = SemanticTone.Accent)
                            }
                            if (report.streamingRoutingEnabled) {
                                MihomoBadge(text = "流媒体分流", tone = SemanticTone.Violet)
                            }
                        }

                        if (report.verdictSummary.isNotBlank()) {
                            Text(
                                text = maskIpInText(report.verdictSummary, maskIp),
                                color = colors.textSecondary,
                                fontSize = 11.5.sp,
                                lineHeight = 15.5.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 6 格详情网格（3 行 x 2 列）
                val ipDisplay = maskIpAddress(displayedIpInfo.ip, maskIp)
                val locationDisplay = formatCountryWithCity(
                    countryCode = displayedIpInfo.countryCode,
                    countryNameZh = displayedIpInfo.countryNameZh,
                    countryName = displayedIpInfo.countryName,
                    city = displayedIpInfo.city,
                )
                val ipTypeBadge = formatExitIpTypeBadge(displayedIpInfo)
                val extraBroadcastBadge = if (displayedIpInfo.isBroadcast && ipTypeBadge.label != "广播 IP") {
                    LabelTone("广播", SemanticTone.Amber)
                } else {
                    null
                }
                val asnDisplay = if (displayedIpInfo.asn > 0L) "AS${displayedIpInfo.asn}" else "--"
                val ispDisplay = displayedIpInfo.isp.ifBlank { displayedIpInfo.org }.ifBlank { "--" }
                val riskMeta = formatRiskLevelLabel(displayedRiskLevel)
                val riskDetailText = buildString {
                    append(riskMeta.label)
                    if (displayedIpInfo.rpkiStatus.isNotBlank()) {
                        append(" · RPKI ")
                        append(displayedIpInfo.rpkiStatus.uppercase())
                    } else if (displayedIpInfo.provider.isNotBlank()) {
                        append(" · ")
                        append(displayedIpInfo.provider)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        ExitIpDetailCell(
                            label = "真实出口 IP",
                            value = ipDisplay,
                            monospace = true,
                            trailingIcon = if (displayedIpInfo.ip.isNotBlank()) MihomoIcons.Copy else null,
                            onClick = if (displayedIpInfo.ip.isNotBlank()) {
                                { onCopyIp(ipDisplay) }
                            } else {
                                null
                            },
                            modifier = Modifier.weight(1f),
                        )
                        ExitIpDetailCell(
                            label = "归属国家 / 地区",
                            value = locationDisplay,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        ExitIpDetailCell(
                            label = "IP 类型画像",
                            value = ipTypeBadge.label,
                            badge = ipTypeBadge,
                            extraBadge = extraBroadcastBadge,
                            modifier = Modifier.weight(1f),
                        )
                        ExitIpDetailCell(
                            label = "ASN 自治域",
                            value = asnDisplay,
                            monospace = true,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        ExitIpDetailCell(
                            label = "运营商 / 所属机构",
                            value = ispDisplay,
                            modifier = Modifier.weight(1f),
                        )
                        ExitIpDetailCell(
                            label = "风险等级 / 源",
                            value = riskDetailText,
                            valueColor = riskMeta.tone.resolveColors().foreground,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // 风险与正面特征标签 FlowRow
                MihomoHairlineDivider()
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = "风控特征",
                        color = colors.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .padding(end = 2.dp),
                    )
                    if (displayedRiskTags.isEmpty()) {
                        MihomoBadge(
                            text = "未检出显著风险标签",
                            tone = SemanticTone.Emerald,
                            showDot = true,
                        )
                    } else {
                        displayedRiskTags.forEach { tag ->
                            MihomoBadge(
                                text = tag,
                                tone = SemanticTone.Rose,
                                showDot = true,
                            )
                        }
                    }
                    displayedPositiveTags.forEach { tag ->
                        MihomoBadge(
                            text = tag,
                            tone = SemanticTone.Emerald,
                        )
                    }
                }

                // 防风控建议
                if (report.suggestions.isNotEmpty()) {
                    val tipShape = RoundedCornerShape(8.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(tipShape)
                            .background(colors.insetBg, tipShape)
                            .border(1.dp, colors.border, tipShape)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = "防风控建议",
                            color = colors.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        report.suggestions.forEach { tip ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 6.dp)
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(colors.textMuted),
                                )
                                Text(
                                    text = maskIpInText(tip, maskIp),
                                    color = colors.textSecondary,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiUnlockMatrixCard(
    report: ExitRiskReport?,
    running: Boolean,
    showRouteHint: Boolean,
    onRetest: () -> Unit,
) {
    val entries = remember(report?.ai) {
        (report?.ai ?: com.mihomoturbo.phone.core.AIUnlock()).asOrderedEntries()
    }
    val unlockedCount = report?.aiUnlockedCount ?: 0
    val totalCount = (report?.aiTotalCount ?: 5).coerceAtLeast(1)

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MihomoSectionHeader(
                title = "主流 AI 平台解锁",
                subtitle = if (report != null) "已解锁 $unlockedCount / $totalCount" else "ChatGPT / Claude / Gemini / Perplexity / Copilot",
                trailing = {
                    if (report != null) {
                        MihomoBadge(
                            text = "$unlockedCount/$totalCount",
                            tone = when {
                                unlockedCount >= totalCount -> SemanticTone.Emerald
                                unlockedCount > 0 -> SemanticTone.Amber
                                else -> SemanticTone.Rose
                            },
                            showDot = true,
                        )
                    }
                    MihomoButton(
                        text = if (running) "检测中" else "重测",
                        onClick = onRetest,
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.Sparkles,
                        loading = running,
                        compact = true,
                    )
                },
            )

            PlatformTwoColumnGrid(
                entries = entries,
                isStreaming = false,
                showRouteHint = showRouteHint,
                loading = running,
            )
        }
    }
}

@Composable
private fun StreamingUnlockMatrixCard(
    report: StreamingReport?,
    running: Boolean,
    error: String?,
    showRouteHint: Boolean,
    onRetest: () -> Unit,
) {
    val entries = remember(report?.streaming) {
        (report?.streaming ?: com.mihomoturbo.phone.core.StreamingUnlock()).asOrderedEntries()
    }
    val unlockedCount = report?.unlockedCount ?: 0
    val totalCount = (report?.totalCount ?: 6).coerceAtLeast(1)

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MihomoSectionHeader(
                title = "主流流媒体解锁",
                subtitle = if (report != null) {
                    val dur = formatDiagDurationMs(report.durationMs)
                    if (dur.isNotEmpty()) "已解锁 $unlockedCount / $totalCount · 耗时 $dur" else "已解锁 $unlockedCount / $totalCount"
                } else {
                    "Netflix / Disney+ / YouTube / TikTok / Spotify / B站港澳台"
                },
                trailing = {
                    if (report != null) {
                        MihomoBadge(
                            text = "$unlockedCount/$totalCount",
                            tone = when {
                                unlockedCount >= 4 -> SemanticTone.Emerald
                                unlockedCount > 0 -> SemanticTone.Amber
                                else -> SemanticTone.Rose
                            },
                            showDot = true,
                        )
                    }
                    MihomoButton(
                        text = if (running) "检测中" else "重测",
                        onClick = onRetest,
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.Tv,
                        loading = running,
                        compact = true,
                    )
                },
            )

            if (!error.isNullOrBlank()) {
                MihomoInlineBanner(
                    text = error,
                    tone = SemanticTone.Rose,
                    icon = MihomoIcons.AlertCircle,
                )
            } else if (report != null && report.error.isNotBlank()) {
                MihomoInlineBanner(
                    text = report.error,
                    tone = SemanticTone.Amber,
                    icon = MihomoIcons.AlertCircle,
                )
            }

            PlatformTwoColumnGrid(
                entries = entries,
                isStreaming = true,
                showRouteHint = showRouteHint,
                loading = running,
            )
        }
    }
}

@Composable
private fun PlatformTwoColumnGrid(
    entries: List<PlatformStatusEntry>,
    isStreaming: Boolean,
    showRouteHint: Boolean,
    loading: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        val rows = entries.chunked(2)
        rows.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                pair.forEach { entry ->
                    UnlockPlatformTile(
                        name = entry.label,
                        status = entry.status,
                        isStreaming = isStreaming,
                        showRouteHint = showRouteHint,
                        loading = loading,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SiteRoutingTabContent(
    uiState: AppUiState,
    diag: DiagnosticsUiState,
    customInput: String,
    onCustomInputChange: (String) -> Unit,
    selectedFilter: SiteCategoryFilter,
    onSelectFilter: (SiteCategoryFilter) -> Unit,
    stateHolder: AppStateHolder,
) {
    val colors = MihomoTheme.colors

    // 1. 自定义域名 / 网址临时测试卡
    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            MihomoSectionHeader(
                title = "自定义域名 / 网址测试",
                subtitle = "即时查看任意站点命中的分流规则、代理出口与连通延迟",
                trailing = if (diag.customSiteResults.isNotEmpty()) {
                    {
                        MihomoButton(
                            text = "清空",
                            onClick = { stateHolder.clearCustomSiteResults() },
                            variant = MihomoButtonVariant.Ghost,
                            compact = true,
                        )
                    }
                } else {
                    null
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                MihomoTextField(
                    value = customInput,
                    onValueChange = onCustomInputChange,
                    placeholder = "输入域名或网址，如 openai.com",
                    singleLine = true,
                    monospace = true,
                    isError = !diag.customSiteError.isNullOrBlank(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Search,
                    ),
                    modifier = Modifier.weight(1f),
                )

                MihomoButton(
                    text = if (diag.runningCustomSite) "检测中" else "检测",
                    onClick = { stateHolder.runCustomSiteCheck(customInput) },
                    variant = MihomoButtonVariant.Primary,
                    loading = diag.runningCustomSite,
                    compact = true,
                    modifier = Modifier.height(38.dp),
                )
            }

            if (!diag.customSiteError.isNullOrBlank()) {
                Text(
                    text = diag.customSiteError,
                    color = colors.rose,
                    fontSize = 11.sp,
                )
            }

            if (diag.customSiteResults.isNotEmpty()) {
                val listShape = RoundedCornerShape(8.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(listShape)
                        .background(colors.insetBg, listShape)
                        .border(1.dp, colors.border, listShape),
                ) {
                    diag.customSiteResults.forEachIndexed { index, item ->
                        SiteRouteRow(
                            item = item,
                            testing = diag.runningCustomSite && index == 0 && item.host.equals(customInput.trim(), ignoreCase = true),
                            onRetest = {
                                val targetInput = item.url.ifBlank { item.host }
                                onCustomInputChange(targetInput)
                                stateHolder.runCustomSiteCheck(targetInput)
                            },
                            showDivider = index < diag.customSiteResults.lastIndex,
                        )
                    }
                }
            }
        }
    }

    // 组合展示列表：流式运行中优先展示已完成的实时站点，结束后展示最终报告
    val activeItems: List<SiteRouteItem> = remember(diag.runningSites, diag.liveSiteItems, diag.siteReport) {
        if (diag.runningSites) {
            diag.liveSiteItems.values.sortedWith(
                compareBy<SiteRouteItem>({ siteCategoryOrder(it.category) }, { it.id }),
            )
        } else {
            diag.siteReport?.items.orEmpty()
        }
    }

    val totalCount = when {
        diag.runningSites -> diag.siteTotalCount.takeIf { it > 0 } ?: 20
        diag.siteReport != null -> diag.siteReport.totalCount.takeIf { it > 0 } ?: activeItems.size
        else -> 20
    }
    val reachableCount = if (diag.runningSites) {
        activeItems.count { it.reachable }
    } else {
        diag.siteReport?.reachableCount ?: activeItems.count { it.reachable }
    }
    val directCount = if (diag.runningSites) {
        activeItems.count { it.route.action.equals("direct", ignoreCase = true) }
    } else {
        diag.siteReport?.directCount ?: activeItems.count { it.route.action.equals("direct", ignoreCase = true) }
    }
    val proxyCount = if (diag.runningSites) {
        activeItems.count { it.route.action.equals("proxy", ignoreCase = true) }
    } else {
        diag.siteReport?.proxyCount ?: activeItems.count { it.route.action.equals("proxy", ignoreCase = true) }
    }
    val warnCount = if (diag.runningSites) {
        activeItems.count { it.routeHealth.equals("warn", ignoreCase = true) }
    } else {
        diag.siteReport?.warnCount ?: activeItems.count { it.routeHealth.equals("warn", ignoreCase = true) }
    }
    val abnormalCount = activeItems.count { it.routeHealth.equals("warn", ignoreCase = true) || !it.reachable }

    val activeModeLabel = formatProxyModeLabel(
        diag.siteReport?.proxyMode?.ifBlank { null }
            ?: uiState.status.mode.ifBlank { uiState.config.mode },
    )

    // 2. 分流概览条
    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val overviewSubtitle = when {
                diag.runningSites -> "正在流式检测 ${diag.siteCompletedCount} / $totalCount 站点..."
                diag.siteReport != null -> buildString {
                    append(activeModeLabel)
                    val dur = formatDiagDurationMs(diag.siteReport.durationMs)
                    if (dur.isNotEmpty()) {
                        append(" · 耗时 ")
                        append(dur)
                    }
                }
                else -> "20 个国内外高频站点分流命中与连通性检查"
            }

            MihomoSectionHeader(
                title = "网站分流概览",
                subtitle = overviewSubtitle,
                trailing = {
                    MihomoButton(
                        text = if (diag.runningSites) "检测中" else "重测全站",
                        onClick = { stateHolder.runSiteMatrixCheck() },
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.RefreshCw,
                        loading = diag.runningSites,
                        compact = true,
                    )
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SiteMetricPill(
                    label = "可达",
                    value = if (activeItems.isEmpty() && !diag.runningSites) "--" else "$reachableCount/$totalCount",
                    tone = SemanticTone.Emerald,
                    modifier = Modifier.weight(1f),
                )
                SiteMetricPill(
                    label = "直连",
                    value = if (activeItems.isEmpty() && !diag.runningSites) "--" else directCount.toString(),
                    tone = SemanticTone.Neutral,
                    modifier = Modifier.weight(1f),
                )
                SiteMetricPill(
                    label = "代理",
                    value = if (activeItems.isEmpty() && !diag.runningSites) "--" else proxyCount.toString(),
                    tone = SemanticTone.Accent,
                    modifier = Modifier.weight(1f),
                )
                SiteMetricPill(
                    label = "异常提醒",
                    value = if (activeItems.isEmpty() && !diag.runningSites) "--" else warnCount.toString(),
                    tone = if (warnCount > 0) SemanticTone.Amber else SemanticTone.Neutral,
                    modifier = Modifier.weight(1f),
                )
            }

            if (!diag.siteError.isNullOrBlank()) {
                MihomoInlineBanner(
                    text = diag.siteError,
                    tone = SemanticTone.Rose,
                    icon = MihomoIcons.AlertCircle,
                )
            } else if (diag.siteReport != null && diag.siteReport.error.isNotBlank()) {
                MihomoInlineBanner(
                    text = diag.siteReport.error,
                    tone = SemanticTone.Amber,
                    icon = MihomoIcons.AlertCircle,
                )
            }
        }
    }

    // 3. 分类筛选胶囊
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SiteCategoryFilter.entries.forEach { filter ->
            val selected = filter == selectedFilter
            val pillShape = RoundedCornerShape(7.dp)
            val isWarnFilter = filter == SiteCategoryFilter.WARN
            val bg = when {
                selected && isWarnFilter -> colors.amberBg
                selected -> colors.accentBg
                else -> colors.cardBg
            }
            val borderColor = when {
                selected && isWarnFilter -> colors.amberBorder
                selected -> colors.accentBorder
                else -> colors.border
            }
            val fg = when {
                selected && isWarnFilter -> colors.amber
                selected -> colors.accent
                else -> colors.textSecondary
            }
            val pillText = if (isWarnFilter && abnormalCount > 0) {
                "${filter.label} ($abnormalCount)"
            } else {
                filter.label
            }

            Box(
                modifier = Modifier
                    .height(28.dp)
                    .clip(pillShape)
                    .background(bg, pillShape)
                    .border(1.dp, borderColor, pillShape)
                    .clickable(role = Role.Tab, onClick = { onSelectFilter(filter) })
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = pillText,
                    color = fg,
                    fontSize = 11.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }

    // 4. 20 站按分类卡片（流式实时亮起，点击单站可复测）
    val filteredItems = remember(activeItems, selectedFilter) {
        when (selectedFilter) {
            SiteCategoryFilter.ALL -> activeItems
            SiteCategoryFilter.WARN -> activeItems.filter {
                it.routeHealth.equals("warn", ignoreCase = true) || !it.reachable
            }
            else -> activeItems.filter {
                it.category.equals(selectedFilter.key, ignoreCase = true)
            }
        }
    }

    if (activeItems.isEmpty()) {
        MihomoEmptyState(
            icon = MihomoIcons.Route,
            title = if (diag.runningSites) "正在逐站探测分流链路..." else "尚未检测网站分流",
            description = if (diag.runningSites) {
                "站点完成探测后将按分类实时亮起，请稍候。"
            } else {
                "点击「一键全测」或「重测全站」，测试 20 个高频网站在当前模式下的命中规则、最终出口与延迟。"
            },
            actionLabel = if (diag.runningSites) null else "开始分流测试",
            actionIcon = MihomoIcons.Radar,
            onAction = if (diag.runningSites) null else {
                { stateHolder.runSiteMatrixCheck() }
            },
        )
    } else if (filteredItems.isEmpty()) {
        MihomoEmptyState(
            icon = MihomoIcons.ShieldCheck,
            title = if (selectedFilter == SiteCategoryFilter.WARN) "未发现分流异常或不可达站点" else "该分类暂无结果",
            description = if (selectedFilter == SiteCategoryFilter.WARN) {
                "当前已检测站点分流规则均符合预期且连通正常。"
            } else {
                "请等待流式检测完成或切换至「全部」查看。"
            },
        )
    } else {
        val grouped = remember(filteredItems) {
            filteredItems
                .groupBy { it.category.trim().lowercase().ifEmpty { "other" } }
                .entries
                .sortedBy { siteCategoryOrder(it.key) }
        }

        grouped.forEach { (categoryKey, items) ->
            val catReachable = items.count { it.reachable }
            val catWarns = items.count { it.routeHealth.equals("warn", ignoreCase = true) }

            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(0.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = formatSiteCategoryLabel(categoryKey),
                        color = colors.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (catWarns > 0) {
                        MihomoBadge(
                            text = "$catWarns 提醒",
                            tone = SemanticTone.Amber,
                        )
                    }
                    MihomoBadge(
                        text = "$catReachable/${items.size} 可达",
                        tone = if (catReachable == items.size) SemanticTone.Emerald else SemanticTone.Neutral,
                    )
                }
                MihomoHairlineDivider()

                items.forEachIndexed { idx, site ->
                    SiteRouteRow(
                        item = site,
                        testing = diag.testingSiteIds.contains(site.id),
                        onRetest = { stateHolder.retestSingleSite(site) },
                        showDivider = idx < items.lastIndex,
                    )
                }
            }
        }
    }
}

@Composable
private fun SiteMetricPill(
    label: String,
    value: String,
    tone: SemanticTone,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val toneColors = tone.resolveColors()
    val shape = RoundedCornerShape(8.dp)

    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.insetBg, shape)
            .border(1.dp, colors.border, shape)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            color = if (tone == SemanticTone.Neutral) colors.textPrimary else toneColors.foreground,
            style = MihomoTextStyles.tabularBody.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = label,
            color = colors.textMuted,
            fontSize = 10.sp,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun copyTextToClipboard(
    context: Context,
    label: String,
    text: String,
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
