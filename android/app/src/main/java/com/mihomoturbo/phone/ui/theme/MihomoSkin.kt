package com.mihomoturbo.phone.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mihomoturbo.phone.core.MobileAppearanceConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

const val DEFAULT_SKIN_ID = "default"
const val SKIN_ID_AURORA = "aurora-glass"
const val SKIN_ID_AMBER = "amber-mist"
const val SKIN_ID_EMERALD = "emerald-depth"

const val SURFACE_MATERIAL_GLASS = "glass"
const val SURFACE_MATERIAL_MICA = "mica"
const val SURFACE_MATERIAL_SOLID = "solid"

const val GLASS_PRESET_CLEAR = "clear"
const val GLASS_PRESET_BALANCED = "balanced"
const val GLASS_PRESET_FROSTED = "frosted"
const val GLASS_PRESET_CUSTOM = "custom"

const val MIN_SCRIM_OPACITY = 0
const val MAX_SCRIM_OPACITY = 85
const val DEFAULT_SCRIM_OPACITY = 34

const val MIN_GLASS_TRANSPARENCY = 0
const val MAX_GLASS_TRANSPARENCY = 100
const val DEFAULT_GLASS_TRANSPARENCY = 52

const val MIN_CARD_RADIUS_DP = 8
const val MAX_CARD_RADIUS_DP = 20
const val DEFAULT_CARD_RADIUS_DP = 12

@Immutable
data class OpticalOrb(
    val cxFraction: Float,
    val cyFraction: Float,
    val radiusFraction: Float,
    val color: Color,
    val alpha: Float,
)

@Immutable
data class OpticalBackdropSpec(
    val baseColors: List<Color>,
    val angleDegrees: Float,
    val orbs: List<OpticalOrb>,
)

@Immutable
data class GlassPresetSpec(
    val id: String,
    val label: String,
    val shortHint: String,
    val scrimOpacity: Int,
    val glassTransparency: Int,
)

@Immutable
data class MihomoSkinSpec(
    val id: String,
    val name: String,
    val description: String,
    val defaultPreset: String,
    val defaultPresetLabel: String,
    val darkAccent: Color,
    val lightAccent: Color,
    val darkBackdrop: OpticalBackdropSpec?,
    val lightBackdrop: OpticalBackdropSpec?,
)

@Immutable
data class MihomoResolvedAppearance(
    val config: MobileAppearanceConfig,
    val skin: MihomoSkinSpec,
    val isDark: Boolean,
    val hasOpticalBackdrop: Boolean,
    val cardCornerRadius: Dp,
    val scrimColor: Color,
)

/**
 * 内置 4 套双主题光学皮肤注册表与光学参数归一化/推导工具。
 * 色彩与多层径向光斑精确复刻桌面端 MihomoTurbo Pro 内置皮肤定义。
 */
object MihomoSkins {

    val glassPresets: List<GlassPresetSpec> = listOf(
        GlassPresetSpec(
            id = GLASS_PRESET_CLEAR,
            label = "通透琉璃",
            shortHint = "高透折射",
            scrimOpacity = 20,
            glassTransparency = 72,
        ),
        GlassPresetSpec(
            id = GLASS_PRESET_BALANCED,
            label = "均衡护眼",
            shortHint = "默认均衡",
            scrimOpacity = 34,
            glassTransparency = 52,
        ),
        GlassPresetSpec(
            id = GLASS_PRESET_FROSTED,
            label = "柔雾沉浸",
            shortHint = "柔焦清晰",
            scrimOpacity = 50,
            glassTransparency = 32,
        ),
    )

    val all: List<MihomoSkinSpec> = listOf(
        MihomoSkinSpec(
            id = DEFAULT_SKIN_ID,
            name = "原生默认",
            description = "零光场覆写，完整保留克制中性色板与 1dp 细线极简界面。",
            defaultPreset = GLASS_PRESET_BALANCED,
            defaultPresetLabel = "均衡护眼",
            darkAccent = DarkMihomoColors.accent,
            lightAccent = LightMihomoColors.accent,
            darkBackdrop = null,
            lightBackdrop = null,
        ),
        MihomoSkinSpec(
            id = SKIN_ID_AURORA,
            name = "极光琉璃",
            description = "冷色调蓝靛青多层径向极光氛围，配合通透琉璃折射质感，清澈克制。",
            defaultPreset = GLASS_PRESET_CLEAR,
            defaultPresetLabel = "通透琉璃",
            darkAccent = Color(0xFF3B82F6),
            lightAccent = Color(0xFF2563EB),
            darkBackdrop = OpticalBackdropSpec(
                baseColors = listOf(
                    Color(0xFF070B16),
                    Color(0xFF0B1122),
                    Color(0xFF090D1A),
                ),
                angleDegrees = 155f,
                orbs = listOf(
                    OpticalOrb(0.14f, 0.12f, 0.68f, Color(0xFF3B82F6), 0.44f),
                    OpticalOrb(0.86f, 0.18f, 0.60f, Color(0xFF38BDF8), 0.34f),
                    OpticalOrb(0.52f, 0.90f, 0.64f, Color(0xFF6366F1), 0.38f),
                    OpticalOrb(0.88f, 0.82f, 0.46f, Color(0xFF14B8A6), 0.24f),
                ),
            ),
            lightBackdrop = OpticalBackdropSpec(
                baseColors = listOf(
                    Color(0xFFEEF4FF),
                    Color(0xFFE6F0FF),
                    Color(0xFFEDF4FB),
                ),
                angleDegrees = 160f,
                orbs = listOf(
                    OpticalOrb(0.14f, 0.12f, 0.68f, Color(0xFF60A5FA), 0.46f),
                    OpticalOrb(0.86f, 0.16f, 0.58f, Color(0xFF7DD3FC), 0.44f),
                    OpticalOrb(0.54f, 0.90f, 0.62f, Color(0xFFA5B4FC), 0.42f),
                    OpticalOrb(0.16f, 0.84f, 0.46f, Color(0xFF99F6E4), 0.32f),
                ),
            ),
        ),
        MihomoSkinSpec(
            id = SKIN_ID_AMBER,
            name = "琥珀暖雾",
            description = "深色暖琥珀红铜暮光与浅色象牙杏雾双主题氛围，柔和护眼、长时间阅读舒适。",
            defaultPreset = GLASS_PRESET_BALANCED,
            defaultPresetLabel = "均衡护眼",
            darkAccent = Color(0xFFF59E0B),
            lightAccent = Color(0xFFD97706),
            darkBackdrop = OpticalBackdropSpec(
                baseColors = listOf(
                    Color(0xFF120D0A),
                    Color(0xFF19120D),
                    Color(0xFF110C0B),
                ),
                angleDegrees = 160f,
                orbs = listOf(
                    OpticalOrb(0.16f, 0.14f, 0.66f, Color(0xFFF59E0B), 0.36f),
                    OpticalOrb(0.86f, 0.20f, 0.58f, Color(0xFFF97316), 0.28f),
                    OpticalOrb(0.54f, 0.88f, 0.62f, Color(0xFFE11D48), 0.22f),
                    OpticalOrb(0.14f, 0.84f, 0.44f, Color(0xFFD97706), 0.22f),
                ),
            ),
            lightBackdrop = OpticalBackdropSpec(
                baseColors = listOf(
                    Color(0xFFFDF8F1),
                    Color(0xFFFAF1E4),
                    Color(0xFFF8F2EC),
                ),
                angleDegrees = 160f,
                orbs = listOf(
                    OpticalOrb(0.16f, 0.12f, 0.66f, Color(0xFFFBBF24), 0.38f),
                    OpticalOrb(0.86f, 0.18f, 0.58f, Color(0xFFFDBA74), 0.42f),
                    OpticalOrb(0.50f, 0.90f, 0.60f, Color(0xFFFDA4AF), 0.30f),
                ),
            ),
        ),
        MihomoSkinSpec(
            id = SKIN_ID_EMERALD,
            name = "翡翠深海",
            description = "深海青翠与玉雾薄荷渐变光场，搭配柔雾沉浸磨砂卡片，沉静专注。",
            defaultPreset = GLASS_PRESET_FROSTED,
            defaultPresetLabel = "柔雾沉浸",
            darkAccent = Color(0xFF10B981),
            lightAccent = Color(0xFF059669),
            darkBackdrop = OpticalBackdropSpec(
                baseColors = listOf(
                    Color(0xFF061210),
                    Color(0xFF091819),
                    Color(0xFF071115),
                ),
                angleDegrees = 160f,
                orbs = listOf(
                    OpticalOrb(0.14f, 0.14f, 0.66f, Color(0xFF10B981), 0.36f),
                    OpticalOrb(0.86f, 0.18f, 0.60f, Color(0xFF14B8A6), 0.30f),
                    OpticalOrb(0.54f, 0.90f, 0.64f, Color(0xFF0EA5E9), 0.28f),
                ),
            ),
            lightBackdrop = OpticalBackdropSpec(
                baseColors = listOf(
                    Color(0xFFEDFBF5),
                    Color(0xFFE8F8F5),
                    Color(0xFFEDF6FA),
                ),
                angleDegrees = 160f,
                orbs = listOf(
                    OpticalOrb(0.14f, 0.12f, 0.66f, Color(0xFF34D399), 0.36f),
                    OpticalOrb(0.86f, 0.18f, 0.58f, Color(0xFF2DD4BF), 0.34f),
                    OpticalOrb(0.52f, 0.90f, 0.60f, Color(0xFF7DD3FC), 0.34f),
                ),
            ),
        ),
    )

    private val skinByIdMap: Map<String, MihomoSkinSpec> = all.associateBy { it.id }
    private val presetByIdMap: Map<String, GlassPresetSpec> = glassPresets.associateBy { it.id }
    private val validMaterials = setOf(
        SURFACE_MATERIAL_GLASS,
        SURFACE_MATERIAL_MICA,
        SURFACE_MATERIAL_SOLID,
    )
    private val validPresets = setOf(
        GLASS_PRESET_CLEAR,
        GLASS_PRESET_BALANCED,
        GLASS_PRESET_FROSTED,
        GLASS_PRESET_CUSTOM,
    )

    fun byId(id: String): MihomoSkinSpec {
        val key = id.trim().lowercase()
        return skinByIdMap[key] ?: all.first()
    }

    fun presetById(id: String): GlassPresetSpec {
        val key = id.trim().lowercase()
        return presetByIdMap[key] ?: presetByIdMap.getValue(GLASS_PRESET_BALANCED)
    }

    fun surfaceMaterialLabel(material: String): String {
        return when (material.trim().lowercase()) {
            SURFACE_MATERIAL_MICA -> "云母"
            SURFACE_MATERIAL_SOLID -> "纯色"
            else -> "液态玻璃"
        }
    }

    fun normalize(raw: MobileAppearanceConfig): MobileAppearanceConfig {
        val skinKey = raw.activeSkinId.trim().lowercase()
        val activeSkinId = if (skinByIdMap.containsKey(skinKey)) skinKey else DEFAULT_SKIN_ID

        val materialKey = raw.surfaceMaterial.trim().lowercase()
        val surfaceMaterial = if (validMaterials.contains(materialKey)) materialKey else SURFACE_MATERIAL_GLASS

        val presetKey = raw.glassPreset.trim().lowercase()
        val glassPreset = if (validPresets.contains(presetKey)) presetKey else GLASS_PRESET_BALANCED

        return MobileAppearanceConfig(
            activeSkinId = activeSkinId,
            surfaceMaterial = surfaceMaterial,
            glassPreset = glassPreset,
            scrimOpacity = raw.scrimOpacity.coerceIn(MIN_SCRIM_OPACITY, MAX_SCRIM_OPACITY),
            glassTransparency = raw.glassTransparency.coerceIn(MIN_GLASS_TRANSPARENCY, MAX_GLASS_TRANSPARENCY),
            cardRadiusDp = raw.cardRadiusDp.coerceIn(MIN_CARD_RADIUS_DP, MAX_CARD_RADIUS_DP),
        )
    }

    fun isDefault(cfg: MobileAppearanceConfig): Boolean {
        return normalize(cfg) == MobileAppearanceConfig()
    }

    /**
     * 切换皮肤：自动应用目标皮肤的推荐光学预设；
     * 若切至非默认光学皮肤时当前材质为纯色，自动升级为液态玻璃以便立即呈现光场。
     */
    fun applySkinSelection(current: MobileAppearanceConfig, skinId: String): MobileAppearanceConfig {
        val norm = normalize(current)
        val targetSkin = byId(skinId)
        val preset = presetById(targetSkin.defaultPreset)
        val nextMaterial = if (targetSkin.id != DEFAULT_SKIN_ID && norm.surfaceMaterial == SURFACE_MATERIAL_SOLID) {
            SURFACE_MATERIAL_GLASS
        } else {
            norm.surfaceMaterial
        }
        return norm.copy(
            activeSkinId = targetSkin.id,
            surfaceMaterial = nextMaterial,
            glassPreset = preset.id,
            scrimOpacity = preset.scrimOpacity,
            glassTransparency = preset.glassTransparency,
        )
    }

    fun applyGlassPreset(current: MobileAppearanceConfig, presetId: String): MobileAppearanceConfig {
        val norm = normalize(current)
        val preset = presetById(presetId)
        return norm.copy(
            glassPreset = preset.id,
            scrimOpacity = preset.scrimOpacity,
            glassTransparency = preset.glassTransparency,
        )
    }
}

/**
 * 解析当前生效的外观上下文（含归一化配置、皮肤定义、圆角与护眼遮罩色）。
 */
fun resolveMihomoAppearance(
    isDark: Boolean,
    appearance: MobileAppearanceConfig,
): MihomoResolvedAppearance {
    val norm = MihomoSkins.normalize(appearance)
    val skin = MihomoSkins.byId(norm.activeSkinId)
    val hasOpticalBackdrop = skin.id != DEFAULT_SKIN_ID &&
        ((if (isDark) skin.darkBackdrop else skin.lightBackdrop) != null)
    val scrimColor = if (hasOpticalBackdrop) {
        val base = if (isDark) DarkMihomoColors.rootBg else LightMihomoColors.rootBg
        base.copy(alpha = norm.scrimOpacity / 100f)
    } else {
        Color.Transparent
    }
    return MihomoResolvedAppearance(
        config = norm,
        skin = skin,
        isDark = isDark,
        hasOpticalBackdrop = hasOpticalBackdrop,
        cardCornerRadius = norm.cardRadiusDp.dp,
        scrimColor = scrimColor,
    )
}

/**
 * 基于深浅模式、皮肤与材质光学参数动态推导完整语义色板。
 * - 原生默认（default）零覆写，直接返回既有 LightMihomoColors / DarkMihomoColors。
 * - 非默认皮肤 + 纯色（solid）仅注入皮肤强调色与高对比 accentText，表面保持不透明。
 * - 非默认皮肤 + 液态玻璃 / 云母按透明参数动态计算卡片、栏位、弹窗与 1dp 镜面高光边框。
 */
fun resolveMihomoColors(
    isDark: Boolean,
    appearance: MobileAppearanceConfig,
): MihomoColors {
    val norm = MihomoSkins.normalize(appearance)
    val base = if (isDark) DarkMihomoColors else LightMihomoColors
    val skin = MihomoSkins.byId(norm.activeSkinId)

    if (skin.id == DEFAULT_SKIN_ID) {
        return base
    }

    val accent = if (isDark) skin.darkAccent else skin.lightAccent
    val accentText = selectHighContrastOnAccent(accent)
    val accentBg = accent.copy(alpha = if (isDark) 0.18f else 0.12f)
    val accentBorder = accent.copy(alpha = if (isDark) 0.42f else 0.34f)
    val rowSelected = accent.copy(alpha = if (isDark) 0.16f else 0.11f)

    if (norm.surfaceMaterial == SURFACE_MATERIAL_SOLID) {
        return base.copy(
            accent = accent,
            accentBg = accentBg,
            accentBorder = accentBorder,
            accentText = accentText,
            rowSelected = rowSelected,
            barBg = base.cardBg,
            cardSpecularBorder = base.border,
        )
    }

    val t = norm.glassTransparency / 100f
    val isMica = norm.surfaceMaterial == SURFACE_MATERIAL_MICA
    val micaBoost = if (isMica) 0.14f else 0f

    val cardAlpha = if (isDark) {
        (0.84f - t * 0.44f + micaBoost).coerceIn(0.36f, 0.92f)
    } else {
        (0.88f - t * 0.42f + micaBoost).coerceIn(0.42f, 0.94f)
    }
    val cardHoverAlpha = if (isDark) {
        (cardAlpha + 0.06f).coerceIn(0.42f, 0.95f)
    } else {
        (cardAlpha + 0.04f).coerceIn(0.46f, 0.96f)
    }
    val barAlpha = if (isDark) {
        (cardAlpha + 0.05f).coerceIn(0.41f, 0.95f)
    } else {
        (cardAlpha + 0.05f).coerceIn(0.47f, 0.96f)
    }
    val insetAlpha = if (isDark) {
        (0.76f - t * 0.34f + micaBoost * 0.5f).coerceIn(0.42f, 0.88f)
    } else {
        (0.76f - t * 0.28f + micaBoost * 0.5f).coerceIn(0.46f, 0.88f)
    }
    val insetHoverAlpha = (insetAlpha + 0.08f).coerceIn(0.50f, 0.92f)
    val modalAlpha = if (isDark) {
        (0.95f - t * 0.03f + micaBoost * 0.07f).coerceIn(0.92f, 0.96f)
    } else {
        (0.96f - t * 0.04f + micaBoost * 0.07f).coerceIn(0.92f, 0.96f)
    }

    val cardBg = if (isDark) {
        Color(0xFF111114).copy(alpha = cardAlpha)
    } else {
        Color(0xFFFFFFFF).copy(alpha = cardAlpha)
    }
    val cardBgHover = if (isDark) {
        Color(0xFF18181D).copy(alpha = cardHoverAlpha)
    } else {
        Color(0xFFF5F5F7).copy(alpha = cardHoverAlpha)
    }
    val barBg = if (isDark) {
        Color(0xFF111114).copy(alpha = barAlpha)
    } else {
        Color(0xFFFFFFFF).copy(alpha = barAlpha)
    }
    val insetBg = if (isDark) {
        Color(0xFF1C1C22).copy(alpha = insetAlpha)
    } else {
        Color(0xFFF1F2F6).copy(alpha = insetAlpha)
    }
    val insetBgHover = if (isDark) {
        Color(0xFF26262E).copy(alpha = insetHoverAlpha)
    } else {
        Color(0xFFE7E8EE).copy(alpha = insetHoverAlpha)
    }
    val modalSurface = base.modalSurface.copy(alpha = modalAlpha)

    val border = if (isDark) {
        Color.White.copy(alpha = if (isMica) 0.09f else 0.11f)
    } else {
        Color(0xFF18181B).copy(alpha = if (isMica) 0.09f else 0.10f)
    }
    val borderStrong = if (isDark) {
        Color.White.copy(alpha = if (isMica) 0.15f else 0.19f)
    } else {
        Color(0xFF18181B).copy(alpha = if (isMica) 0.15f else 0.17f)
    }
    val cardSpecularBorder = if (isDark) {
        val specularAlpha = if (isMica) {
            (0.09f + t * 0.05f).coerceIn(0.09f, 0.14f)
        } else {
            (0.12f + t * 0.10f).coerceIn(0.12f, 0.22f)
        }
        Color.White.copy(alpha = specularAlpha)
    } else {
        if (isMica) {
            Color(0xFF18181B).copy(alpha = (0.10f + t * 0.03f).coerceIn(0.10f, 0.14f))
        } else {
            val tintedContour = lerp(Color(0xFF18181B), accent, 0.20f)
            tintedContour.copy(alpha = (0.12f + t * 0.05f).coerceIn(0.12f, 0.18f))
        }
    }

    return base.copy(
        cardBg = cardBg,
        cardBgHover = cardBgHover,
        insetBg = insetBg,
        insetBgHover = insetBgHover,
        rowSelected = rowSelected,
        border = border,
        borderStrong = borderStrong,
        accent = accent,
        accentBg = accentBg,
        accentBorder = accentBorder,
        accentText = accentText,
        modalSurface = modalSurface,
        barBg = barBg,
        cardSpecularBorder = cardSpecularBorder,
    )
}

/**
 * 依据相对亮度为强调色前景自动选取高对比度文字/图标色。
 */
internal fun selectHighContrastOnAccent(accent: Color): Color {
    return if (accent.luminance() > 0.27f) Color(0xFF09090B) else Color(0xFFFFFFFF)
}

/**
 * 原生 Skia 光学皮肤背景容器：单次硬件加速绘制线性渐变底色、多层径向光斑与护眼遮罩。
 * 原生默认皮肤直接绘制纯色 rootBg，零额外绘制与位图内存开销。
 */
@Composable
fun MihomoSkinBackdrop(
    modifier: Modifier = Modifier,
    skin: MihomoSkinSpec = MihomoTheme.appearance.skin,
    isDark: Boolean = MihomoTheme.colors.isDark,
    scrimOpacity: Int = MihomoTheme.appearance.config.scrimOpacity,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.drawSkinBackdrop(
            skin = skin,
            isDark = isDark,
            scrimOpacity = scrimOpacity,
        ),
        content = content,
    )
}

/**
 * 用于设置页缩略图、皮肤卡片与实时预览框的纯光学背景画布。
 */
@Composable
fun MihomoSkinPreviewCanvas(
    skin: MihomoSkinSpec,
    isDark: Boolean,
    scrimOpacity: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.drawSkinBackdrop(
            skin = skin,
            isDark = isDark,
            scrimOpacity = scrimOpacity,
        ),
    )
}

private fun Modifier.drawSkinBackdrop(
    skin: MihomoSkinSpec,
    isDark: Boolean,
    scrimOpacity: Int,
): Modifier = drawWithCache {
    val rootColor = if (isDark) DarkMihomoColors.rootBg else LightMihomoColors.rootBg
    val backdrop = if (skin.id == DEFAULT_SKIN_ID) {
        null
    } else if (isDark) {
        skin.darkBackdrop ?: skin.lightBackdrop
    } else {
        skin.lightBackdrop ?: skin.darkBackdrop
    }

    if (backdrop == null || size.width <= 0f || size.height <= 0f) {
        onDrawBehind {
            drawRect(color = rootColor)
        }
    } else {
        val baseBrush = buildLinearBackdropBrush(
            colors = backdrop.baseColors,
            angleDegrees = backdrop.angleDegrees,
            size = size,
        )
        val baseExtent = (size.width + size.height) * 0.5f
        val orbBrushes = backdrop.orbs.map { orb ->
            val center = Offset(size.width * orb.cxFraction, size.height * orb.cyFraction)
            val radius = (baseExtent * orb.radiusFraction).coerceAtLeast(1f)
            Brush.radialGradient(
                colorStops = arrayOf(
                    0f to orb.color.copy(alpha = orb.alpha),
                    0.70f to orb.color.copy(alpha = 0f),
                    1f to Color.Transparent,
                ),
                center = center,
                radius = radius,
            )
        }
        val clampedScrim = scrimOpacity.coerceIn(MIN_SCRIM_OPACITY, MAX_SCRIM_OPACITY)
        val scrimColor = if (clampedScrim > 0) {
            rootColor.copy(alpha = clampedScrim / 100f)
        } else {
            Color.Transparent
        }

        onDrawBehind {
            drawRect(brush = baseBrush)
            for (orbBrush in orbBrushes) {
                drawRect(brush = orbBrush)
            }
            if (scrimColor.alpha > 0f) {
                drawRect(color = scrimColor)
            }
        }
    }
}

private fun buildLinearBackdropBrush(
    colors: List<Color>,
    angleDegrees: Float,
    size: Size,
): Brush {
    val safeColors = when {
        colors.isEmpty() -> listOf(DarkMihomoColors.rootBg, DarkMihomoColors.rootBg)
        colors.size == 1 -> listOf(colors[0], colors[0])
        else -> colors
    }
    val rad = angleDegrees.toDouble() * PI / 180.0
    val dx = sin(rad).toFloat()
    val dy = -cos(rad).toFloat()
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val halfLength = (abs(dx) * size.width + abs(dy) * size.height) * 0.5f
    val start = Offset(cx - dx * halfLength, cy - dy * halfLength)
    val end = Offset(cx + dx * halfLength, cy + dy * halfLength)

    return if (safeColors.size == 3) {
        Brush.linearGradient(
            colorStops = arrayOf(
                0f to safeColors[0],
                0.52f to safeColors[1],
                1f to safeColors[2],
            ),
            start = start,
            end = end,
        )
    } else {
        Brush.linearGradient(
            colors = safeColors,
            start = start,
            end = end,
        )
    }
}
