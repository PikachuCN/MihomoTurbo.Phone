package com.mihomoturbo.phone.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoColors
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import com.mihomoturbo.phone.ui.theme.TABULAR_NUMS_FEATURE
import java.util.Locale

/**
 * 统一语义色调枚举，供徽章、状态芯片、提示条及协议色标复用。
 */
enum class SemanticTone {
    Neutral,
    Accent,
    Emerald,
    Amber,
    Rose,
    Violet,
}

@Immutable
data class SemanticToneColors(
    val foreground: Color,
    val background: Color,
    val border: Color,
)

fun MihomoColors.toneColors(tone: SemanticTone): SemanticToneColors = when (tone) {
    SemanticTone.Neutral -> SemanticToneColors(
        foreground = textSecondary,
        background = insetBg,
        border = border,
    )
    SemanticTone.Accent -> SemanticToneColors(
        foreground = accent,
        background = accentBg,
        border = accentBorder,
    )
    SemanticTone.Emerald -> SemanticToneColors(
        foreground = emerald,
        background = emeraldBg,
        border = emeraldBorder,
    )
    SemanticTone.Amber -> SemanticToneColors(
        foreground = amber,
        background = amberBg,
        border = amberBorder,
    )
    SemanticTone.Rose -> SemanticToneColors(
        foreground = rose,
        background = roseBg,
        border = roseBorder,
    )
    SemanticTone.Violet -> SemanticToneColors(
        foreground = violet,
        background = violetBg,
        border = violetBorder,
    )
}

@Composable
fun SemanticTone.resolveColors(): SemanticToneColors = MihomoTheme.colors.toneColors(this)

/**
 * 1dp 细线卡片容器（动态联动皮肤圆角与液态玻璃高光描边，零阴影，克制表面）。
 */
@Composable
fun MihomoSurfaceCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = MihomoTheme.appearance.cardCornerRadius,
    backgroundColor: Color = MihomoTheme.colors.cardBg,
    borderColor: Color = MihomoTheme.colors.cardSpecularBorder,
    contentPadding: PaddingValues = PaddingValues(12.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val baseModifier = modifier
        .clip(shape)
        .background(backgroundColor, shape)
        .border(1.dp, borderColor, shape)
        .then(
            if (onClick != null) {
                Modifier.clickable(onClick = onClick)
            } else {
                Modifier
            },
        )
        .padding(contentPadding)

    Column(
        modifier = baseModifier,
        content = content,
    )
}

@Composable
fun MihomoHairlineDivider(
    modifier: Modifier = Modifier,
    color: Color = MihomoTheme.colors.border,
) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 1.dp,
        color = color,
    )
}

@Immutable
data class SegmentOption<T>(
    val value: T,
    val label: String,
)

/**
 * 分段选择控件：8dp 圆角 InsetBg 底槽 + 激活态 CardBg 胶囊与 BorderStrong 1dp 边框。
 */
@Composable
fun <T> MihomoSegmentedControl(
    options: List<SegmentOption<T>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    equalWidth: Boolean = false,
) {
    val colors = MihomoTheme.colors
    val containerShape = RoundedCornerShape(8.dp)
    val itemShape = RoundedCornerShape(6.dp)
    val containerHeight = if (compact) 32.dp else 36.dp
    val horizontalPad = if (compact) 10.dp else 12.dp
    val fontSize = if (compact) 11.5.sp else 12.5.sp

    Row(
        modifier = modifier
            .height(containerHeight)
            .clip(containerShape)
            .background(colors.insetBg, containerShape)
            .border(1.dp, colors.border, containerShape)
            .padding(2.dp)
            .alpha(if (enabled) 1f else 0.55f),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            val selected = option.value == selectedValue
            val bgColor by animateColorAsState(
                targetValue = if (selected) colors.cardBg else Color.Transparent,
                animationSpec = tween(durationMillis = 140),
                label = "segmentBg",
            )
            val borderColor by animateColorAsState(
                targetValue = if (selected) colors.borderStrong else Color.Transparent,
                animationSpec = tween(durationMillis = 140),
                label = "segmentBorder",
            )
            val textColor by animateColorAsState(
                targetValue = if (selected) colors.textPrimary else colors.textMuted,
                animationSpec = tween(durationMillis = 140),
                label = "segmentText",
            )

            Box(
                modifier = Modifier
                    .then(if (equalWidth) Modifier.weight(1f) else Modifier)
                    .height(containerHeight - 4.dp)
                    .clip(itemShape)
                    .background(bgColor, itemShape)
                    .then(
                        if (selected) {
                            Modifier.border(1.dp, borderColor, itemShape)
                        } else {
                            Modifier
                        },
                    )
                    .clickable(
                        enabled = enabled && !selected,
                        role = Role.Tab,
                        onClick = { onSelect(option.value) },
                    )
                    .padding(horizontal = horizontalPad),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = option.label,
                    color = textColor,
                    fontSize = fontSize,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 等宽状态芯片：左侧 6dp 几何圆点 + 单行文案，支持语义高亮与处理中态。
 */
@Composable
fun MihomoStatusChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    activeTone: SemanticTone = SemanticTone.Emerald,
    busy: Boolean = false,
    busyLabel: String = "处理中...",
    enabled: Boolean = true,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(8.dp)
    val activeColors = colors.toneColors(activeTone)

    val bg = when {
        busy -> colors.amberBg
        active -> activeColors.background
        else -> colors.insetBg
    }
    val borderColor = when {
        busy -> colors.amberBorder
        active -> activeColors.border
        else -> colors.border
    }
    val dotColor = when {
        busy -> colors.amber
        active -> activeColors.foreground
        else -> colors.textMuted
    }
    val textColor = when {
        busy -> colors.amber
        active -> activeColors.foreground
        else -> colors.textSecondary
    }

    Row(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, borderColor, shape)
            .clickable(
                enabled = enabled && !busy,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp)
            .alpha(if (enabled) 1f else 0.55f),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = if (busy) busyLabel else label,
            color = textColor,
            fontSize = 11.5.sp,
            fontWeight = if (active || busy) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 轻量语义徽章（协议标签、状态胶囊、策略模式小标等）。
 */
@Composable
fun MihomoBadge(
    text: String,
    modifier: Modifier = Modifier,
    tone: SemanticTone = SemanticTone.Neutral,
    showDot: Boolean = false,
    outlined: Boolean = true,
) {
    val toneColors = tone.resolveColors()
    val shape = RoundedCornerShape(5.dp)

    Row(
        modifier = modifier
            .clip(shape)
            .background(toneColors.background, shape)
            .then(
                if (outlined) {
                    Modifier.border(1.dp, toneColors.border, shape)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showDot) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(toneColors.foreground),
            )
        }
        Text(
            text = text,
            color = toneColors.foreground,
            fontSize = 10.5.sp,
            lineHeight = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 节点延迟分级徽章：
 * - 测速中：蓝色
 * - < 120ms：翠绿
 * - 120..260ms：琥珀
 * - > 260ms 或超时：玫瑰
 * - 未测：中性灰底
 * 可独立点击触发单节点延迟测速。
 */
@Composable
fun MihomoDelayBadge(
    delayMs: Int,
    alive: Boolean,
    testing: Boolean,
    modifier: Modifier = Modifier,
    clickable: Boolean = true,
    isBuiltin: Boolean = false,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(if (compact) 5.dp else 6.dp)
    val minWidth = if (compact) 40.dp else 54.dp
    val badgeHeight = if (compact) 22.dp else 28.dp
    val horizontalPad = if (compact) 6.dp else 8.dp
    val textStyle = if (compact) {
        MihomoTextStyles.tabularSmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp)
    } else {
        MihomoTextStyles.tabularSmall.copy(fontSize = 11.5.sp)
    }

    val label = if (isBuiltin && !testing) {
        "--"
    } else {
        formatDelayMs(delayMs = delayMs, alive = alive, testing = testing)
    }

    val (fg, bg) = when {
        testing -> colors.accent to colors.accentBg
        isBuiltin -> colors.textMuted to Color.Transparent
        delayMs > 0 && delayMs < 120 -> colors.emerald to colors.emeraldBg
        delayMs in 120..260 -> colors.amber to colors.amberBg
        delayMs > 260 -> colors.rose to colors.roseBg
        !alive && delayMs < 0 -> colors.rose to colors.roseBg
        else -> colors.textMuted to colors.insetBg
    }

    val canTap = clickable && !isBuiltin && !testing && onClick != null

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = minWidth)
            .height(badgeHeight)
            .clip(shape)
            .background(bg, shape)
            .then(
                if (canTap) {
                    Modifier.clickable(role = Role.Button, onClick = onClick!!)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = horizontalPad),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            style = textStyle,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 1dp 细线简洁搜索输入框，支持一键清空。
 */
@Composable
fun MihomoSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "搜索节点、地区、协议...",
    height: Dp = 36.dp,
    onFocusChange: ((Boolean) -> Unit)? = null,
) {
    val colors = MihomoTheme.colors
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val borderColor by animateColorAsState(
        targetValue = if (focused) colors.accentBorder else colors.border,
        animationSpec = tween(durationMillis = 120),
        label = "searchBorder",
    )

    Row(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(colors.cardBg, shape)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(
            imageVector = MihomoIcons.Search,
            contentDescription = "搜索",
            tint = if (focused) colors.accent else colors.textMuted,
            modifier = Modifier.size(15.dp),
        )

        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (query.isEmpty()) {
                Text(
                    text = placeholder,
                    color = colors.textMuted,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = colors.textPrimary,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = FontFamily.SansSerif,
                ),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { state ->
                        focused = state.isFocused
                        onFocusChange?.invoke(state.isFocused)
                    },
            )
        }

        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.insetBg)
                    .clickable(
                        role = Role.Button,
                        onClick = { onQueryChange("") },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MihomoIcons.Close,
                    contentDescription = "清除搜索",
                    tint = colors.textMuted,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

/**
 * 1dp 细线表单输入框，供订阅导入、VPN 编辑器与端口设置复用。
 */
@Composable
fun MihomoTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    supportingText: String? = null,
    isError: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    isSecret: Boolean = false,
    monospace: Boolean = false,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = MihomoTheme.colors
    var focused by remember { mutableStateOf(false) }
    var secretVisible by remember(isSecret) { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)

    val borderColor by animateColorAsState(
        targetValue = when {
            isError -> colors.roseBorder
            focused -> colors.accentBorder
            else -> colors.border
        },
        animationSpec = tween(durationMillis = 120),
        label = "inputBorder",
    )

    Column(
        modifier = modifier.alpha(if (enabled) 1f else 0.6f),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = if (singleLine) 38.dp else 72.dp)
                .clip(shape)
                .background(colors.insetBg, shape)
                .border(1.dp, borderColor, shape)
                .padding(horizontal = 10.dp, vertical = if (singleLine) 8.dp else 10.dp),
            verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        text = placeholder,
                        color = colors.textMuted,
                        fontSize = 12.5.sp,
                        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
                        maxLines = if (singleLine) 1 else maxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = singleLine,
                    minLines = minLines,
                    maxLines = maxLines,
                    keyboardOptions = keyboardOptions,
                    visualTransformation = if (isSecret && !secretVisible) {
                        PasswordVisualTransformation()
                    } else {
                        VisualTransformation.None
                    },
                    textStyle = TextStyle(
                        color = colors.textPrimary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
                        fontFeatureSettings = if (monospace) TABULAR_NUMS_FEATURE else null,
                    ),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused },
                )
            }

            if (isSecret) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .clickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClick = { secretVisible = !secretVisible },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (secretVisible) MihomoIcons.EyeOff else MihomoIcons.Eye,
                        contentDescription = if (secretVisible) "隐藏密钥" else "显示密钥",
                        tint = colors.textMuted,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            if (trailingContent != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    content = trailingContent,
                )
            }
        }

        if (!supportingText.isNullOrBlank()) {
            Text(
                text = supportingText,
                color = if (isError) colors.rose else colors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

/**
 * 分区标题行（支持副标题与右侧操作区）。
 */
@Composable
fun MihomoSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = MihomoTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                content = trailing,
            )
        }
    }
}

/**
 * 设置项与列表详情通用行（可选左侧图标、副标题、自定义右侧控件或右箭头）。
 */
@Composable
fun MihomoSettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    leadingTint: Color = MihomoTheme.colors.textSecondary,
    showDivider: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = MihomoTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(onClick = onClick)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (leadingIcon != null) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(colors.insetBg)
                        .border(1.dp, colors.border, RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = leadingTint,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    color = colors.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = colors.textMuted,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (trailing != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    content = trailing,
                )
            } else if (onClick != null) {
                Icon(
                    imageVector = MihomoIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        if (showDivider) {
            MihomoHairlineDivider(
                modifier = Modifier.padding(start = if (leadingIcon != null) 50.dp else 12.dp),
            )
        }
    }
}

/**
 * 精致紧凑型开关（40x22dp 胶囊，平滑圆点位移动画）。
 */
@Composable
fun MihomoSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checkedColor: Color = MihomoTheme.colors.emerald,
) {
    val colors = MihomoTheme.colors
    val trackColor by animateColorAsState(
        targetValue = if (checked) checkedColor else colors.insetBgHover,
        animationSpec = tween(durationMillis = 150),
        label = "switchTrack",
    )
    val trackBorder by animateColorAsState(
        targetValue = if (checked) checkedColor else colors.borderStrong,
        animationSpec = tween(durationMillis = 150),
        label = "switchBorder",
    )
    val thumbOffsetState = animateDpAsState(
        targetValue = if (checked) 18.dp else 2.dp,
        animationSpec = tween(durationMillis = 150),
        label = "switchThumb",
    )
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .size(width = 40.dp, height = 22.dp)
            .clip(CircleShape)
            .background(trackColor, CircleShape)
            .border(1.dp, trackBorder, CircleShape)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = interactionSource,
                indication = null,
                onValueChange = onCheckedChange,
            )
            .alpha(if (enabled) 1f else 0.5f),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffsetState.value.roundToPx(), 0) }
                .size(16.dp)
                .clip(CircleShape)
                .background(if (checked) Color.White else colors.cardBg),
        )
    }
}

enum class MihomoButtonVariant {
    Primary,
    Secondary,
    Ghost,
    Danger,
}

/**
 * 克制 1dp 细线按钮（支持 Primary / Secondary / Ghost / Danger 四种变体）。
 */
@Composable
fun MihomoButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: MihomoButtonVariant = MihomoButtonVariant.Secondary,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    compact: Boolean = false,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(8.dp)
    val height = if (compact) 32.dp else 38.dp
    val hPad = if (compact) 10.dp else 14.dp
    val fontSize = if (compact) 12.sp else 13.sp
    val iconSize = if (compact) 14.dp else 15.dp

    val (bg, borderColor, fg) = when (variant) {
        MihomoButtonVariant.Primary -> Triple(colors.accentBg, colors.accentBorder, colors.accent)
        MihomoButtonVariant.Secondary -> Triple(colors.cardBg, colors.border, colors.textPrimary)
        MihomoButtonVariant.Ghost -> Triple(Color.Transparent, Color.Transparent, colors.textSecondary)
        MihomoButtonVariant.Danger -> Triple(colors.roseBg, colors.roseBorder, colors.rose)
    }

    val isClickable = enabled && !loading

    Row(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(bg, shape)
            .then(
                if (borderColor != Color.Transparent) {
                    Modifier.border(1.dp, borderColor, shape)
                } else {
                    Modifier
                },
            )
            .clickable(
                enabled = isClickable,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = hPad)
            .alpha(if (enabled) 1f else 0.5f),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(iconSize),
                strokeWidth = 1.6.dp,
                color = fg,
            )
            Spacer(modifier = Modifier.width(6.dp))
        } else if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(iconSize),
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = text,
            color = fg,
            fontSize = fontSize,
            fontWeight = if (variant == MihomoButtonVariant.Primary) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 紧凑 1dp 细线图标按钮（顶栏深浅切换、复制、删除、扫码等图标动作）。
 */
@Composable
fun MihomoIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    iconSize: Dp = 16.dp,
    tone: SemanticTone = SemanticTone.Neutral,
    active: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MihomoTheme.colors
    val toneColors = colors.toneColors(tone)
    val shape = RoundedCornerShape(8.dp)

    val bg = if (active || tone != SemanticTone.Neutral) toneColors.background else colors.insetBg
    val borderColor = if (active || tone != SemanticTone.Neutral) toneColors.border else colors.border
    val tint = if (active || tone != SemanticTone.Neutral) toneColors.foreground else colors.textSecondary

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, borderColor, shape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .alpha(if (enabled) 1f else 0.45f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * 行内语义提示条（琥珀 / 玫瑰 / 蓝色 / 翠绿 / 中性），支持可选操作按钮。
 */
@Composable
fun MihomoInlineBanner(
    text: String,
    modifier: Modifier = Modifier,
    tone: SemanticTone = SemanticTone.Amber,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    maxLines: Int = 3,
) {
    val toneColors = tone.resolveColors()
    val shape = RoundedCornerShape(8.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(toneColors.background, shape)
            .border(1.dp, toneColors.border, shape)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = toneColors.foreground,
                modifier = Modifier.size(15.dp),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(toneColors.foreground),
            )
        }

        Text(
            text = text,
            color = toneColors.foreground,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        if (!actionLabel.isNullOrBlank() && onAction != null) {
            val actionShape = RoundedCornerShape(6.dp)
            Box(
                modifier = Modifier
                    .clip(actionShape)
                    .border(1.dp, toneColors.border, actionShape)
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = actionLabel,
                    color = toneColors.foreground,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 悬浮轻提示胶囊（复刻桌面精简模式底部浮层风格）。
 */
@Composable
fun MihomoToastBanner(
    message: String,
    modifier: Modifier = Modifier,
    tone: SemanticTone = SemanticTone.Accent,
) {
    val colors = MihomoTheme.colors
    val toneColors = colors.toneColors(tone)
    val shape = RoundedCornerShape(9.dp)

    Surface(
        modifier = modifier,
        shape = shape,
        color = colors.modalSurface,
        border = BorderStroke(1.dp, toneColors.border),
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(toneColors.foreground),
            )
            Text(
                text = message,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 空状态占位视图（可选卡片容器、线性图标与主操作按钮）。
 */
@Composable
fun MihomoEmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    actionIcon: ImageVector? = null,
    onAction: (() -> Unit)? = null,
    inCard: Boolean = true,
) {
    val colors = MihomoTheme.colors
    val content: @Composable ColumnScope.() -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.insetBg)
                        .border(1.dp, colors.border, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
            }

            Text(
                text = title,
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
            )

            Text(
                text = description,
                color = colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )

            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Spacer(modifier = Modifier.height(4.dp))
                MihomoButton(
                    text = actionLabel,
                    onClick = onAction,
                    variant = MihomoButtonVariant.Primary,
                    leadingIcon = actionIcon,
                    compact = true,
                )
            }
        }
    }

    if (inCard) {
        MihomoSurfaceCard(
            modifier = modifier.fillMaxWidth(),
            contentPadding = PaddingValues(0.dp),
            content = content,
        )
    } else {
        Column(
            modifier = modifier.fillMaxWidth(),
            content = content,
        )
    }
}

// ---------------------------------------------------------------------------
// 通用格式化辅助函数（严格零表情符号）
// ---------------------------------------------------------------------------

private const val KB_BYTES = 1024L
private const val MB_BYTES = 1024L * 1024L
private const val GB_BYTES = 1024L * 1024L * 1024L

/**
 * 格式化实时速率（字节/秒 -> 紧凑人类可读字符串）。
 */
fun formatSpeedBps(bps: Long): String {
    if (bps <= 0L) return "0 B/s"
    return when {
        bps < KB_BYTES -> "$bps B/s"
        bps < MB_BYTES -> String.format(Locale.US, "%.1f KB/s", bps / KB_BYTES.toDouble())
        bps < GB_BYTES -> String.format(Locale.US, "%.2f MB/s", bps / MB_BYTES.toDouble())
        else -> String.format(Locale.US, "%.2f GB/s", bps / GB_BYTES.toDouble())
    }
}

/**
 * 格式化流量或文件字节数。
 */
fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    return when {
        bytes < KB_BYTES -> "$bytes B"
        bytes < MB_BYTES -> String.format(Locale.US, "%.1f KB", bytes / KB_BYTES.toDouble())
        bytes < GB_BYTES -> String.format(Locale.US, "%.2f MB", bytes / MB_BYTES.toDouble())
        else -> String.format(Locale.US, "%.2f GB", bytes / GB_BYTES.toDouble())
    }
}

/**
 * 格式化内存占用（与桌面精简模式底栏一致：未就绪显示 "--"）。
 */
fun formatMemoryBytes(bytes: Long): String {
    if (bytes <= 0L) return "--"
    val mb = bytes / MB_BYTES.toDouble()
    return when {
        mb >= 1024.0 -> String.format(Locale.US, "%.2f GB", mb / 1024.0)
        mb >= 100.0 -> String.format(Locale.US, "%.0f MB", mb)
        else -> String.format(Locale.US, "%.1f MB", mb)
    }
}

/**
 * 格式化被动实测吞吐速率（Mbps），无有效数据时返回空字符串。
 */
fun formatMbps(mbps: Double): String {
    if (!mbps.isFinite() || mbps <= 0.0) return ""
    return if (mbps >= 100.0) {
        String.format(Locale.US, "%.0f Mbps", mbps)
    } else {
        String.format(Locale.US, "%.1f Mbps", mbps)
    }
}

/**
 * 格式化单节点延迟文本（与延迟分级徽章保持一致）。
 */
fun formatDelayMs(delayMs: Int, alive: Boolean, testing: Boolean): String {
    if (testing) return "测速中"
    if (delayMs > 0) return "$delayMs ms"
    if (!alive && delayMs < 0) return "超时"
    return "测速"
}

/**
 * 剥离节点名中的国旗区域指示符与变体选择符，确保界面零表情符号。
 */
fun cleanNodeDisplayName(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val sb = StringBuilder(trimmed.length)
    var i = 0
    while (i < trimmed.length) {
        val cp = trimmed.codePointAt(i)
        val charCount = Character.charCount(cp)
        val isFlagOrEmojiModifier = (cp in 0x1F1E6..0x1F1FF) ||
            cp == 0xFE0F ||
            cp == 0xFE0E ||
            cp == 0x200D ||
            (cp in 0xE0020..0xE007F)
        if (!isFlagOrEmojiModifier) {
            sb.appendCodePoint(cp)
        }
        i += charCount
    }
    val cleaned = sb.toString().trim()
    return cleaned.ifEmpty { trimmed }
}
