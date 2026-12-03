package com.mihomoturbo.phone.ui.diagnostics

import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.mihomoturbo.phone.core.DiagnosticsTargetOption
import com.mihomoturbo.phone.core.SiteRouteItem
import com.mihomoturbo.phone.core.UnlockStatus
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoEmptyState
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoIconButton
import com.mihomoturbo.phone.ui.components.MihomoSearchBar
import com.mihomoturbo.phone.ui.components.MihomoSegmentedControl
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.SegmentOption
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.components.cleanNodeDisplayName
import com.mihomoturbo.phone.ui.components.resolveColors
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoSkinBackdrop
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlin.math.roundToInt

/**
 * 原生 Compose Canvas 0–100 环形纯净度仪表盘（圆角笔触 + 等宽数字 + 语义配色）。
 */
@Composable
fun PurityScoreRing(
    score: Double,
    verdict: String,
    modifier: Modifier = Modifier,
    size: Dp = 88.dp,
    strokeWidth: Dp = 6.5.dp,
) {
    val colors = MihomoTheme.colors
    val clampedScore = score.takeIf { it.isFinite() }?.roundToInt()?.coerceIn(0, 100) ?: 0
    val animatedProgress by animateFloatAsState(
        targetValue = clampedScore / 100f,
        animationSpec = tween(durationMillis = 480),
        label = "puritySweep",
    )

    val verdictTone = formatVerdictVisual(verdict).tone
    val ringColor = when (verdictTone) {
        SemanticTone.Emerald -> colors.emerald
        SemanticTone.Amber -> colors.amber
        SemanticTone.Rose -> colors.rose
        else -> colors.accent
    }
    val trackColor = colors.borderStrong

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(
                width = (this.size.width - strokePx).coerceAtLeast(1f),
                height = (this.size.height - strokePx).coerceAtLeast(1f),
            )
            val topLeft = Offset(inset, inset)

            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )

            if (animatedProgress > 0f) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedProgress,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = clampedScore.toString(),
                color = ringColor,
                style = MihomoTextStyles.tabularBody.copy(
                    fontSize = 23.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.5).sp,
                ),
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = "纯净度",
                color = colors.textMuted,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * 出口 IP 6 格详情单元格（1dp 细线内嵌块，支持点击复制 IP）。
 */
@Composable
fun ExitIpDetailCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MihomoTheme.colors.textPrimary,
    monospace: Boolean = false,
    trailingIcon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    badge: LabelTone? = null,
    extraBadge: LabelTone? = null,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(8.dp)

    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.insetBg, shape)
            .border(1.dp, colors.border, shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = colors.textMuted,
                fontSize = 10.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(11.5.dp),
                )
            }
        }

        if (badge != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MihomoBadge(
                    text = badge.label,
                    tone = badge.tone,
                )
                if (extraBadge != null) {
                    MihomoBadge(
                        text = extraBadge.label,
                        tone = extraBadge.tone,
                    )
                }
            }
        } else {
            Text(
                text = value.ifBlank { "--" },
                color = valueColor,
                style = if (monospace) {
                    MihomoTextStyles.monoCode.copy(
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    MaterialTheme.typography.bodySmall.copy(
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 紧凑双列解锁卡片（用于 5 大 AI 与 6 大流媒体平台矩阵）。
 */
@Composable
fun UnlockPlatformTile(
    name: String,
    status: UnlockStatus,
    isStreaming: Boolean,
    showRouteHint: Boolean,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val visual = formatUnlockStatus(status, isStreaming = isStreaming)
    val toneColors = visual.tone.resolveColors()
    val regionText = formatUnlockRegion(status.region, status.regionZh)
    val latencyText = formatDiagLatencyMs(status.latencyMs)

    val hasResult = status.status.isNotBlank()
    val bgColor = if (hasResult && visual.tone != SemanticTone.Neutral) {
        toneColors.background
    } else {
        colors.insetBg
    }
    val borderColor = if (hasResult && visual.tone != SemanticTone.Neutral) {
        toneColors.border
    } else {
        colors.border
    }
    val dotColor = if (hasResult) toneColors.foreground else colors.textMuted
    val shape = RoundedCornerShape(9.dp)

    val outboundHint = when {
        !showRouteHint -> ""
        status.outbound.isNotBlank() -> cleanNodeDisplayName(status.outbound)
        status.routeRule.isNotBlank() -> status.routeRule
        else -> ""
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(bgColor, shape)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = name,
                color = colors.textPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(11.dp),
                    strokeWidth = 1.5.dp,
                    color = colors.accent,
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val statusText = buildString {
                append(if (loading && !hasResult) "检测中" else visual.label)
                if (regionText.isNotEmpty()) {
                    append(" · ")
                    append(regionText)
                }
            }
            Text(
                text = statusText,
                color = if (hasResult) toneColors.foreground else colors.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (latencyText.isNotEmpty()) {
                Text(
                    text = latencyText,
                    color = colors.textMuted,
                    style = MihomoTextStyles.tabularSmall.copy(fontSize = 10.sp),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }

        val detailCaption = when {
            outboundHint.isNotEmpty() -> "出口: $outboundHint"
            status.note.isNotBlank() && visual.tone != SemanticTone.Emerald -> status.note
            else -> ""
        }
        if (detailCaption.isNotEmpty()) {
            Text(
                text = detailCaption,
                color = colors.textMuted,
                fontSize = 10.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 网站分流与连通性单行组件：展示状态圆点、站名/域名、命中规则徽章、实际出口、分流提醒及延迟；点击可单站复测。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SiteRouteRow(
    item: SiteRouteItem,
    testing: Boolean,
    onRetest: () -> Unit,
    modifier: Modifier = Modifier,
    showDivider: Boolean = false,
) {
    val colors = MihomoTheme.colors
    val isWarn = item.routeHealth.equals("warn", ignoreCase = true)
    val dotColor = when {
        testing -> colors.accent
        !item.reachable -> colors.rose
        isWarn -> colors.amber
        else -> colors.emerald
    }

    val actionBadge = formatRouteActionBadge(item.route.action)
    val ruleLabel = item.route.ruleDisplay.ifBlank {
        when {
            item.route.ruleType.isNotBlank() && item.route.rulePayload.isNotBlank() ->
                "${item.route.ruleType},${item.route.rulePayload}"
            item.route.ruleType.isNotBlank() -> item.route.ruleType
            else -> ""
        }
    }
    val outboundText = cleanNodeDisplayName(item.route.outbound)
    val latencyText = formatDiagLatencyMs(item.latencyMs)

    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    enabled = !testing,
                    role = Role.Button,
                    onClick = onRetest,
                )
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            // 第一行：状态圆点 + 站名/域名 + HTTP 状态码 / 延迟
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = item.name.ifBlank { item.host },
                        color = colors.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.host.isNotBlank() && !item.host.equals(item.name, ignoreCase = true)) {
                        Text(
                            text = item.host,
                            color = colors.textMuted,
                            style = MihomoTextStyles.monoCode.copy(fontSize = 10.sp, lineHeight = 13.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (testing) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.5.dp,
                            color = colors.accent,
                        )
                        Text(
                            text = "检测中",
                            color = colors.accent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (item.statusCode > 0) {
                            MihomoBadge(
                                text = item.statusCode.toString(),
                                tone = if (item.statusCode in 200..399) SemanticTone.Emerald else SemanticTone.Amber,
                                outlined = false,
                            )
                        }
                        if (item.reachable && latencyText.isNotEmpty()) {
                            Text(
                                text = latencyText,
                                color = colors.textSecondary,
                                style = MihomoTextStyles.tabularSmall.copy(fontSize = 11.sp),
                                maxLines = 1,
                                softWrap = false,
                            )
                        } else if (!item.reachable) {
                            MihomoBadge(
                                text = "不可达",
                                tone = SemanticTone.Rose,
                            )
                        }
                    }
                }
            }

            // 第二行：路由动作 + 命中规则 + 实际出口（采用 FlowRow + 规则最大宽度限制，360dp 窄屏长规则不挤压出口节点）
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (item.route.action.isNotBlank()) {
                    MihomoBadge(
                        text = actionBadge.label,
                        tone = actionBadge.tone,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }

                if (ruleLabel.isNotBlank()) {
                    val ruleShape = RoundedCornerShape(4.dp)
                    Text(
                        text = ruleLabel,
                        color = colors.textSecondary,
                        style = MihomoTextStyles.monoCode.copy(fontSize = 10.sp, lineHeight = 13.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .widthIn(max = 180.dp)
                            .clip(ruleShape)
                            .background(colors.insetBg, ruleShape)
                            .border(1.dp, colors.border, ruleShape)
                            .padding(horizontal = 5.dp, vertical = 1.5.dp),
                    )
                }

                if (outboundText.isNotBlank()) {
                    Text(
                        text = "-> $outboundText",
                        color = colors.textMuted,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
            }

            // 第三行：分流提醒或错误原因
            val alertText = when {
                item.routeNote.isNotBlank() -> item.routeNote
                item.error.isNotBlank() -> item.error
                else -> ""
            }
            if (alertText.isNotBlank()) {
                val alertColor = when {
                    isWarn -> colors.amber
                    !item.reachable || item.error.isNotBlank() -> colors.rose
                    else -> colors.textMuted
                }
                Text(
                    text = alertText,
                    color = alertColor,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 14.dp),
                )
            }
        }

        if (showDivider) {
            MihomoHairlineDivider(modifier = Modifier.padding(start = 26.dp))
        }
    }
}

private enum class PickerFilter(val label: String) {
    ALL("全部"),
    NODE("代理节点"),
    VPN("VPN 隧道"),
}

private val PickerFilterOptions = PickerFilter.entries.map { SegmentOption(it, it.label) }

/**
 * 指定节点 / VPN 隧道选择全屏弹层（支持即时搜索、节点/VPN 筛选、中文地区与运行态标记）。
 */
@Composable
fun TargetNodePickerSheet(
    options: List<DiagnosticsTargetOption>,
    selectedTargetId: String,
    selectedTargetType: String,
    onSelect: (DiagnosticsTargetOption) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val colors = MihomoTheme.colors
        SyncDiagnosticsDialogSystemBars(isDark = colors.isDark)
        BackHandler(onBack = onDismiss)

        var query by remember { mutableStateOf("") }
        var filter by remember { mutableStateOf(PickerFilter.ALL) }

        val nodeCount = remember(options) { options.count { !it.kind.equals("vpn", ignoreCase = true) } }
        val vpnCount = remember(options) { options.count { it.kind.equals("vpn", ignoreCase = true) } }

        val filteredOptions = remember(options, query, filter) {
            val q = query.trim().lowercase()
            options.filter { opt ->
                val isVpn = opt.kind.equals("vpn", ignoreCase = true)
                val matchesKind = when (filter) {
                    PickerFilter.ALL -> true
                    PickerFilter.NODE -> !isVpn
                    PickerFilter.VPN -> isVpn
                }
                if (!matchesKind) return@filter false
                if (q.isEmpty()) return@filter true
                opt.name.lowercase().contains(q) ||
                    opt.displayName.lowercase().contains(q) ||
                    opt.protocol.lowercase().contains(q) ||
                    opt.countryName.lowercase().contains(q) ||
                    opt.countryCode.lowercase().contains(q) ||
                    (isVpn && "vpn".contains(q))
            }
        }

        MihomoSkinBackdrop(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
            ) {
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
                                text = "选择检测目标",
                                color = colors.textPrimary,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "共 $nodeCount 个代理节点 · $vpnCount 条 VPN 隧道",
                                color = colors.textMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MihomoSearchBar(
                            query = query,
                            onQueryChange = { query = it },
                            placeholder = "搜索节点名、地区、协议或 VPN...",
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (vpnCount > 0 && nodeCount > 0) {
                            MihomoSegmentedControl(
                                options = PickerFilterOptions,
                                selectedValue = filter,
                                onSelect = { filter = it },
                                equalWidth = true,
                                compact = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    MihomoHairlineDivider()
                }

                if (filteredOptions.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        MihomoEmptyState(
                            icon = MihomoIcons.Radar,
                            title = if (options.isEmpty()) "暂无可选节点或 VPN" else "未找到匹配目标",
                            description = if (options.isEmpty()) {
                                "请先在「订阅」页导入节点或在「VPN」页启用隧道后再指定目标检测。"
                            } else {
                                "请尝试更换搜索关键词或切换筛选类别。"
                            },
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            items = filteredOptions,
                            key = { "${it.kind}:${it.id}:${it.name}" },
                        ) { option ->
                            val isSelected = option.id == selectedTargetId &&
                                option.kind.equals(selectedTargetType, ignoreCase = true)
                            val isVpn = option.kind.equals("vpn", ignoreCase = true)
                            val displayTitle = cleanNodeDisplayName(
                                option.displayName.ifBlank { option.name },
                            )
                            val countryLabel = resolveCountryNameZh(
                                countryCode = option.countryCode,
                                countryNameZh = option.countryName,
                            ).takeIf { option.countryCode.isNotBlank() || option.countryName.isNotBlank() }

                            MihomoSurfaceCard(
                                modifier = Modifier.fillMaxWidth(),
                                backgroundColor = if (isSelected) colors.rowSelected else colors.cardBg,
                                borderColor = if (isSelected) colors.accentBorder else colors.cardSpecularBorder,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                onClick = { onSelect(option) },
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
                                        Text(
                                            text = displayTitle,
                                            color = if (isSelected) colors.accent else colors.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            if (isVpn) {
                                                MihomoBadge(
                                                    text = "VPN",
                                                    tone = SemanticTone.Violet,
                                                )
                                            }
                                            if (!countryLabel.isNullOrBlank()) {
                                                MihomoBadge(
                                                    text = countryLabel,
                                                    tone = SemanticTone.Neutral,
                                                )
                                            }
                                            if (option.protocol.isNotBlank()) {
                                                MihomoBadge(
                                                    text = option.protocol.uppercase(),
                                                    tone = SemanticTone.Accent,
                                                )
                                            }
                                            if (option.activeInRuntime) {
                                                MihomoBadge(
                                                    text = "运行态",
                                                    tone = SemanticTone.Emerald,
                                                    showDot = true,
                                                )
                                            }
                                        }
                                    }

                                    if (isSelected) {
                                        Icon(
                                            imageVector = MihomoIcons.Check,
                                            contentDescription = "已选中",
                                            tint = colors.accent,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncDiagnosticsDialogSystemBars(isDark: Boolean) {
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
