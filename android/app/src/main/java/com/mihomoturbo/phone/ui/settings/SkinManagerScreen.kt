package com.mihomoturbo.phone.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mihomoturbo.phone.core.MobileAppearanceConfig
import com.mihomoturbo.phone.data.AppStateHolder
import com.mihomoturbo.phone.data.AppUiState
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoIconButton
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSectionHeader
import com.mihomoturbo.phone.ui.components.MihomoSegmentedControl
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.MihomoToastBanner
import com.mihomoturbo.phone.ui.components.SegmentOption
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.DEFAULT_SKIN_ID
import com.mihomoturbo.phone.ui.theme.GlassPresetSpec
import com.mihomoturbo.phone.ui.theme.MihomoSkinBackdrop
import com.mihomoturbo.phone.ui.theme.MihomoSkinPreviewCanvas
import com.mihomoturbo.phone.ui.theme.MihomoSkinSpec
import com.mihomoturbo.phone.ui.theme.MihomoSkins
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlin.math.roundToInt

private val SurfaceMaterialOptions = listOf(
    SegmentOption("glass", "液态玻璃"),
    SegmentOption("mica", "云母"),
    SegmentOption("solid", "纯色"),
)

/**
 * 全屏皮肤管理二级页：
 * 单页流畅滚动，实时预览光学光场、4 套内置双主题皮肤、表面材质、光学预设与精细滑块调节。
 */
@Composable
fun SkinManagerScreen(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val appearance = MihomoTheme.appearance
    val appearanceConfig = appearance.config
    val activeSkin = appearance.skin
    val isDefaultAppearance = MihomoSkins.isDefault(appearanceConfig)
    val activeToast = uiState.toastEvent

    SyncSettingsFullscreenDialogSystemBars(isDark = colors.isDark)
    BackHandler(onBack = onBack)

    MihomoSkinBackdrop(
        modifier = modifier.fillMaxSize(),
        skin = activeSkin,
        isDark = colors.isDark,
        scrimOpacity = appearanceConfig.scrimOpacity,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶栏（使用 barBg 与底部 1dp 细线）
            SkinManagerTopBar(
                isDark = colors.isDark,
                showReset = !isDefaultAppearance,
                onBack = onBack,
                onToggleTheme = {
                    val nextMode = if (colors.isDark) "light" else "dark"
                    stateHolder.setThemeMode(nextMode)
                },
                onReset = { stateHolder.resetAppearance() },
            )

            // 主体垂直滚动区
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 区域 1：顶部紧凑实时效果预览卡
                LiveAppearancePreviewCard(
                    skin = activeSkin,
                    config = appearanceConfig,
                    cardCornerRadius = appearance.cardCornerRadius,
                )

                // 区域 2：内置光学皮肤（2x2 网格）
                BuiltinSkinGridSection(
                    skins = MihomoSkins.all,
                    activeSkinId = activeSkin.id,
                    isDark = colors.isDark,
                    cardCornerRadius = appearance.cardCornerRadius,
                    onSelectSkin = { skinId -> stateHolder.selectSkin(skinId) },
                )

                // 区域 3：表面材质与光学调节卡片
                OpticalTuningCard(
                    config = appearanceConfig,
                    isDefaultAppearance = isDefaultAppearance,
                    onSelectMaterial = { stateHolder.setSurfaceMaterial(it) },
                    onApplyPreset = { stateHolder.applyGlassPreset(it) },
                    onScrimChange = { value, commit ->
                        stateHolder.updateAppearanceTuning(
                            scrimOpacity = value,
                            commitImmediately = commit,
                        )
                    },
                    onTransparencyChange = { value, commit ->
                        stateHolder.updateAppearanceTuning(
                            glassTransparency = value,
                            commitImmediately = commit,
                        )
                    },
                    onRadiusChange = { value, commit ->
                        stateHolder.updateAppearanceTuning(
                            cardRadiusDp = value,
                            commitImmediately = commit,
                        )
                    },
                    onReset = { stateHolder.resetAppearance() },
                )

                Spacer(modifier = Modifier.height(8.dp))
            }
        }

        // 在全屏弹窗内同步展示轻提示反馈（如恢复默认外观）
        AnimatedVisibility(
            visible = activeToast != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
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
}

@Composable
private fun SkinManagerTopBar(
    isDark: Boolean,
    showReset: Boolean,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onReset: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val themeToggleShape = RoundedCornerShape(8.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.barBg)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MihomoIconButton(
                icon = MihomoIcons.ChevronLeft,
                contentDescription = "返回",
                onClick = onBack,
                size = 34.dp,
            )

            Text(
                text = "皮肤管理",
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            // 深浅主题一键预览切换按钮
            Row(
                modifier = Modifier
                    .height(32.dp)
                    .clip(themeToggleShape)
                    .background(colors.insetBg, themeToggleShape)
                    .border(1.dp, colors.border, themeToggleShape)
                    .clickable(role = Role.Button, onClick = onToggleTheme)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = if (isDark) MihomoIcons.Sun else MihomoIcons.Moon,
                    contentDescription = if (isDark) "切换浅色预览" else "切换深色预览",
                    tint = if (isDark) colors.amber else colors.textSecondary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (isDark) "浅色" else "深色",
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }

            if (showReset) {
                MihomoButton(
                    text = "重置",
                    onClick = onReset,
                    variant = MihomoButtonVariant.Secondary,
                    leadingIcon = MihomoIcons.RotateCcw,
                    compact = true,
                )
            }
        }

        MihomoHairlineDivider()
    }
}

/**
 * 区域 1：顶部紧凑实时效果预览卡。
 * 在圆角视窗内叠加渲染当前光学光场与迷你代理界面，直观体现光场、材质、通透度、遮罩、强调色与圆角。
 */
@Composable
private fun LiveAppearancePreviewCard(
    skin: MihomoSkinSpec,
    config: MobileAppearanceConfig,
    cardCornerRadius: Dp,
) {
    val colors = MihomoTheme.colors
    val isCustomSkin = skin.id != DEFAULT_SKIN_ID
    val materialLabel = MihomoSkins.surfaceMaterialLabel(config.surfaceMaterial)
    val viewportShape = RoundedCornerShape(10.dp)
    val miniBarShape = RoundedCornerShape((cardCornerRadius.value * 0.78f).coerceIn(6f, 16f).dp)
    val miniNodeShape = RoundedCornerShape(cardCornerRadius)

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = MihomoIcons.Palette,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "实时效果预览",
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            MihomoBadge(
                text = if (isCustomSkin) "${skin.name} · $materialLabel" else "${skin.name} · 纯色基线",
                tone = if (isCustomSkin) SemanticTone.Accent else SemanticTone.Neutral,
                showDot = isCustomSkin,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(viewportShape)
                .border(1.dp, colors.borderStrong, viewportShape),
        ) {
            MihomoSkinPreviewCanvas(
                skin = skin,
                isDark = colors.isDark,
                scrimOpacity = config.scrimOpacity,
                modifier = Modifier.matchParentSize(),
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 迷你状态行：运行圆点 + 规则模式徽章 + 强调色小按钮
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(miniBarShape)
                        .background(colors.cardBg, miniBarShape)
                        .border(1.dp, colors.cardSpecularBorder, miniBarShape)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(colors.emerald),
                    )
                    Text(
                        text = "代理运行中",
                        color = colors.textPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    MihomoBadge(
                        text = "规则模式",
                        tone = SemanticTone.Accent,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.accent, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "测速",
                            color = colors.accentText,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 13.sp,
                            maxLines = 1,
                        )
                    }
                }

                // 两张迷你节点卡：选中态（强调色边框/底色 + 42ms 翠绿延迟）与常态卡
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // 选中态迷你节点卡
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(miniNodeShape)
                            .background(colors.cardBg, miniNodeShape)
                            .background(colors.rowSelected, miniNodeShape)
                            .border(1.dp, colors.accentBorder, miniNodeShape)
                            .padding(horizontal = 9.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "香港 01",
                                color = colors.textPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(colors.accent, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = MihomoIcons.Check,
                                    contentDescription = null,
                                    tint = colors.accentText,
                                    modifier = Modifier.size(9.dp),
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "VLESS",
                                color = colors.textMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(colors.emeraldBg, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = "42ms",
                                    color = colors.emerald,
                                    style = MihomoTextStyles.tabularSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // 常态迷你节点卡
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(miniNodeShape)
                            .background(colors.cardBg, miniNodeShape)
                            .border(1.dp, colors.cardSpecularBorder, miniNodeShape)
                            .padding(horizontal = 9.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "日本 02",
                                color = colors.textPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.borderStrong, CircleShape),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "HY2",
                                color = colors.textMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(colors.insetBg, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = "68ms",
                                    color = colors.textSecondary,
                                    style = MihomoTextStyles.tabularSmall.copy(fontSize = 10.sp),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 区域 2：内置光学皮肤（两行 2x2 网格，避免嵌套滚动冲突）。
 */
@Composable
private fun BuiltinSkinGridSection(
    skins: List<MihomoSkinSpec>,
    activeSkinId: String,
    isDark: Boolean,
    cardCornerRadius: Dp,
    onSelectSkin: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MihomoSectionHeader(
            title = "内置光学皮肤",
            subtitle = "双主题原生光场，切换自动匹配推荐光学预设",
            trailing = {
                MihomoBadge(
                    text = "${skins.size} 套",
                    tone = SemanticTone.Neutral,
                )
            },
        )

        val rows = remember(skins) { skins.chunked(2) }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { rowSkins ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowSkins.forEach { skin ->
                        SkinOptionCard(
                            skin = skin,
                            isDark = isDark,
                            selected = skin.id == activeSkinId,
                            cardCornerRadius = cardCornerRadius,
                            onSelect = { onSelectSkin(skin.id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowSkins.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SkinOptionCard(
    skin: MihomoSkinSpec,
    isDark: Boolean,
    selected: Boolean,
    cardCornerRadius: Dp,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val cardShape = RoundedCornerShape(cardCornerRadius)
    val skinAccent = if (isDark) skin.darkAccent else skin.lightAccent
    val presetScrim = remember(skin.defaultPreset) {
        MihomoSkins.presetById(skin.defaultPreset).scrimOpacity
    }

    Column(
        modifier = modifier
            .clip(cardShape)
            .background(colors.cardBg, cardShape)
            .then(
                if (selected) {
                    Modifier.background(colors.rowSelected, cardShape)
                } else {
                    Modifier
                },
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) colors.accent else colors.cardSpecularBorder,
                shape = cardShape,
            )
            .clickable(role = Role.RadioButton, onClick = onSelect),
    ) {
        // 顶部 72dp 光学预览区 + 底部模拟玻璃条 + 左上内置标签 + 右上已启用勾选胶囊
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
        ) {
            SkinBackdropThumbnailSurface(
                skin = skin,
                isDark = isDark,
                scrimOpacity = presetScrim,
                iconSize = 18.dp,
                iconOffsetY = (-9).dp,
                modifier = Modifier.fillMaxSize(),
            )

            // 底部浮层模拟玻璃条与皮肤强调色圆点
            val glassStripShape = RoundedCornerShape(5.dp)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .height(18.dp)
                    .clip(glassStripShape)
                    .background(
                        color = if (isDark) {
                            Color(0xFF09090B).copy(alpha = 0.56f)
                        } else {
                            Color.White.copy(alpha = 0.74f)
                        },
                        shape = glassStripShape,
                    )
                    .border(
                        width = 0.75.dp,
                        color = if (isDark) {
                            Color.White.copy(alpha = 0.22f)
                        } else {
                            Color.White.copy(alpha = 0.80f)
                        },
                        shape = glassStripShape,
                    )
                    .padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(
                            if (isDark) {
                                Color.White.copy(alpha = 0.42f)
                            } else {
                                Color(0xFF3F3F46).copy(alpha = 0.42f)
                            },
                        ),
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(skinAccent),
                )
            }

            // 左上角内置标签
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.46f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "内置",
                    color = Color.White,
                    fontSize = 9.5.sp,
                    lineHeight = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }

            // 选中时右上角强调色已启用勾选胶囊
            if (selected) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(colors.accent, CircleShape)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(
                        imageVector = MihomoIcons.Check,
                        contentDescription = null,
                        tint = colors.accentText,
                        modifier = Modifier.size(10.dp),
                    )
                    Text(
                        text = "已启用",
                        color = colors.accentText,
                        fontSize = 9.5.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }

        // 下半部信息区：皮肤名、两行精炼简介、底部预设标签与强调色圆点
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
        ) {
            Text(
                text = skin.name,
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = skin.description,
                color = colors.textMuted,
                fontSize = 10.5.sp,
                lineHeight = 14.5.sp,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(8.dp))
            MihomoHairlineDivider()
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = skin.defaultPresetLabel,
                    color = colors.textSecondary,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(skinAccent, CircleShape)
                        .border(1.dp, colors.borderStrong, CircleShape),
                )
            }
        }
    }
}

/**
 * 区域 3：表面材质与光学调节卡片。
 */
@Composable
private fun OpticalTuningCard(
    config: MobileAppearanceConfig,
    isDefaultAppearance: Boolean,
    onSelectMaterial: (String) -> Unit,
    onApplyPreset: (String) -> Unit,
    onScrimChange: (value: Int, commitImmediately: Boolean) -> Unit,
    onTransparencyChange: (value: Int, commitImmediately: Boolean) -> Unit,
    onRadiusChange: (value: Int, commitImmediately: Boolean) -> Unit,
    onReset: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val isDefaultSkin = config.activeSkinId == DEFAULT_SKIN_ID
    val isCustomPreset = config.glassPreset == "custom"

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = MihomoIcons.SlidersHorizontal,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "表面材质与光学调节",
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 表面材质 3 段选择
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "表面材质",
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            MihomoSegmentedControl(
                options = SurfaceMaterialOptions,
                selectedValue = config.surfaceMaterial,
                onSelect = onSelectMaterial,
                equalWidth = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // 上下文提示条
        if (isDefaultSkin) {
            Spacer(modifier = Modifier.height(8.dp))
            MihomoInlineBanner(
                text = "当前为原生默认皮肤，切换至上方任意光学皮肤后，光场与玻璃光学调节即刻生效（卡片圆角全局生效）。",
                tone = SemanticTone.Neutral,
                icon = MihomoIcons.Info,
                maxLines = 3,
            )
        } else if (config.surfaceMaterial == "solid") {
            Spacer(modifier = Modifier.height(8.dp))
            MihomoInlineBanner(
                text = "当前为纯色材质，不透明卡片会遮挡底层光场；切至「液态玻璃」或「云母」即可呈现光场通透质感。",
                tone = SemanticTone.Amber,
                icon = MihomoIcons.AlertCircle,
                maxLines = 3,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        MihomoHairlineDivider()
        Spacer(modifier = Modifier.height(10.dp))

        // 3 档光学预设等宽按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = MihomoIcons.Sparkles,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = "光学预设",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (isCustomPreset) {
                MihomoBadge(
                    text = "自定义",
                    tone = SemanticTone.Accent,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MihomoSkins.glassPresets.forEach { preset ->
                GlassPresetOptionButton(
                    preset = preset,
                    selected = config.glassPreset == preset.id,
                    onClick = { onApplyPreset(preset.id) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 3 项精细滑块
        val sliderBoxShape = RoundedCornerShape(10.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(sliderBoxShape)
                .background(colors.insetBg, sliderBoxShape)
                .border(1.dp, colors.border, sliderBoxShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OpticalSliderRow(
                label = "护眼遮罩强度",
                value = config.scrimOpacity,
                min = 0,
                max = 85,
                formatValue = { "$it%" },
                onValueChange = { onScrimChange(it, false) },
                onValueChangeFinished = { onScrimChange(it, true) },
            )

            MihomoHairlineDivider()

            OpticalSliderRow(
                label = "卡片通透度",
                value = config.glassTransparency,
                min = 0,
                max = 100,
                formatValue = { "$it%" },
                onValueChange = { onTransparencyChange(it, false) },
                onValueChangeFinished = { onTransparencyChange(it, true) },
            )

            MihomoHairlineDivider()

            OpticalSliderRow(
                label = "卡片圆角",
                value = config.cardRadiusDp,
                min = 8,
                max = 20,
                formatValue = { "$it dp" },
                onValueChange = { onRadiusChange(it, false) },
                onValueChangeFinished = { onRadiusChange(it, true) },
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 底部全宽次级按钮「恢复默认外观」
        MihomoButton(
            text = "恢复默认外观",
            onClick = onReset,
            variant = MihomoButtonVariant.Secondary,
            leadingIcon = MihomoIcons.RotateCcw,
            enabled = !isDefaultAppearance,
            compact = false,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GlassPresetOptionButton(
    preset: GlassPresetSpec,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(9.dp)

    Column(
        modifier = modifier
            .clip(shape)
            .background(if (selected) colors.accentBg else colors.insetBg, shape)
            .border(
                width = 1.dp,
                color = if (selected) colors.accentBorder else colors.border,
                shape = shape,
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = preset.label,
            color = if (selected) colors.accent else colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = preset.shortHint,
            color = if (selected) colors.accent.copy(alpha = 0.85f) else colors.textMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpticalSliderRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    formatValue: (Int) -> String,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: (Int) -> Unit,
) {
    val colors = MihomoTheme.colors
    var isDragging by remember { mutableStateOf(false) }
    var dragFloat by remember { mutableFloatStateOf(value.toFloat()) }

    val sliderFloat = if (isDragging) dragFloat else value.toFloat()
    val displayValue = if (isDragging) {
        dragFloat.roundToInt().coerceIn(min, max)
    } else {
        value.coerceIn(min, max)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = formatValue(displayValue),
                color = colors.accent,
                style = MihomoTextStyles.tabularBody.copy(fontWeight = FontWeight.SemiBold),
            )
        }

        Slider(
            value = sliderFloat.coerceIn(min.toFloat(), max.toFloat()),
            onValueChange = { raw ->
                isDragging = true
                dragFloat = raw
                val next = raw.roundToInt().coerceIn(min, max)
                if (next != value) {
                    onValueChange(next)
                }
            },
            onValueChangeFinished = {
                val finalValue = if (isDragging) {
                    dragFloat.roundToInt().coerceIn(min, max)
                } else {
                    value.coerceIn(min, max)
                }
                isDragging = false
                onValueChangeFinished(finalValue)
            },
            valueRange = min.toFloat()..max.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                inactiveTrackColor = colors.borderStrong,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
            thumb = {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(
                            color = if (colors.isDark) Color(0xFF18181C) else Color.White,
                            shape = CircleShape,
                        )
                        .border(2.dp, colors.accent, CircleShape),
                )
            },
            track = { sliderState ->
                val range = sliderState.valueRange
                val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
                val fraction = ((sliderState.value - range.start) / span).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(colors.borderStrong),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(colors.accent),
                        )
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp),
        )
    }
}

/**
 * 皮肤缩略图底层光场容器：
 * 非默认皮肤渲染实时 `MihomoSkinPreviewCanvas`，默认皮肤渲染克制中性渐变与居中 `Layers` 线性图标。
 * 供「皮肤管理」卡片与「设置页外观入口」复用。
 */
@Composable
internal fun SkinBackdropThumbnailSurface(
    skin: MihomoSkinSpec,
    isDark: Boolean,
    scrimOpacity: Int,
    iconSize: Dp = 16.dp,
    iconOffsetY: Dp = (-6).dp,
    modifier: Modifier = Modifier,
) {
    if (skin.id == DEFAULT_SKIN_ID) {
        val neutralGradient = if (isDark) {
            listOf(Color(0xFF18181B), Color(0xFF232329), Color(0xFF09090B))
        } else {
            listOf(Color(0xFFF4F4F5), Color(0xFFFFFFFF), Color(0xFFE4E4E8))
        }
        Box(
            modifier = modifier.background(Brush.linearGradient(neutralGradient)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MihomoIcons.Layers,
                contentDescription = null,
                tint = if (isDark) Color(0xFF71717A) else Color(0xFFA1A1AA),
                modifier = Modifier
                    .offset(y = iconOffsetY)
                    .size(iconSize),
            )
        }
    } else {
        MihomoSkinPreviewCanvas(
            skin = skin,
            isDark = isDark,
            scrimOpacity = scrimOpacity,
            modifier = modifier,
        )
    }
}
