package com.mihomoturbo.phone.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.mihomoturbo.phone.core.MobileAppearanceConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class MihomoSkinTest {

    @Test
    fun builtinSkinsAndPresets_matchDesktopRegistryWithZeroEmoji() {
        assertEquals(4, MihomoSkins.all.size)
        assertEquals(
            listOf(DEFAULT_SKIN_ID, SKIN_ID_AURORA, SKIN_ID_AMBER, SKIN_ID_EMERALD),
            MihomoSkins.all.map { it.id },
        )

        assertEquals(3, MihomoSkins.glassPresets.size)
        val clear = MihomoSkins.presetById("clear")
        assertEquals(20, clear.scrimOpacity)
        assertEquals(72, clear.glassTransparency)
        val balanced = MihomoSkins.presetById("balanced")
        assertEquals(34, balanced.scrimOpacity)
        assertEquals(52, balanced.glassTransparency)
        val frosted = MihomoSkins.presetById("frosted")
        assertEquals(50, frosted.scrimOpacity)
        assertEquals(32, frosted.glassTransparency)
        // 未知预设回退均衡护眼
        assertEquals("balanced", MihomoSkins.presetById("unknown-preset").id)

        // 检查材质文案
        assertEquals("液态玻璃", MihomoSkins.surfaceMaterialLabel("glass"))
        assertEquals("云母", MihomoSkins.surfaceMaterialLabel("mica"))
        assertEquals("纯色", MihomoSkins.surfaceMaterialLabel("solid"))
        assertEquals("液态玻璃", MihomoSkins.surfaceMaterialLabel("invalid"))

        // 零表情符号审计：全部皮肤名称、简介、默认预设文案均不包含 emoji / 国旗符
        for (skin in MihomoSkins.all) {
            assertFalse("皮肤名不得包含表情符号: ${skin.name}", containsEmoji(skin.name))
            assertFalse("皮肤简介不得包含表情符号: ${skin.description}", containsEmoji(skin.description))
            assertFalse("默认预设标签不得包含表情符号: ${skin.defaultPresetLabel}", containsEmoji(skin.defaultPresetLabel))
            if (skin.id == DEFAULT_SKIN_ID) {
                assertNull(skin.darkBackdrop)
                assertNull(skin.lightBackdrop)
            } else {
                assertNotNull(skin.darkBackdrop)
                assertNotNull(skin.lightBackdrop)
                assertEquals(3, skin.darkBackdrop!!.baseColors.size)
                assertEquals(3, skin.lightBackdrop!!.baseColors.size)
                assertTrue(skin.darkBackdrop!!.orbs.isNotEmpty())
                assertTrue(skin.lightBackdrop!!.orbs.isNotEmpty())
            }
        }
        for (preset in MihomoSkins.glassPresets) {
            assertFalse(containsEmoji(preset.label))
            assertFalse(containsEmoji(preset.shortHint))
        }
    }

    @Test
    fun normalizeAndSelectionLinkage_enforcesBoundsAndSolidAutoUpgrade() {
        val raw = MobileAppearanceConfig(
            activeSkinId = "NON_EXISTENT",
            surfaceMaterial = "UNKNOWN",
            glassPreset = "INVALID",
            scrimOpacity = 120,
            glassTransparency = -10,
            cardRadiusDp = 4,
        )
        val normalized = MihomoSkins.normalize(raw)
        assertEquals(DEFAULT_SKIN_ID, normalized.activeSkinId)
        assertEquals(SURFACE_MATERIAL_GLASS, normalized.surfaceMaterial)
        assertEquals(GLASS_PRESET_BALANCED, normalized.glassPreset)
        assertEquals(MAX_SCRIM_OPACITY, normalized.scrimOpacity)
        assertEquals(MIN_GLASS_TRANSPARENCY, normalized.glassTransparency)
        assertEquals(MIN_CARD_RADIUS_DP, normalized.cardRadiusDp)

        // 显式 0 滑块值必须保留
        val explicitZero = MihomoSkins.normalize(
            MobileAppearanceConfig(
                activeSkinId = SKIN_ID_AURORA,
                surfaceMaterial = SURFACE_MATERIAL_GLASS,
                glassPreset = GLASS_PRESET_CUSTOM,
                scrimOpacity = 0,
                glassTransparency = 0,
                cardRadiusDp = 25,
            ),
        )
        assertEquals(0, explicitZero.scrimOpacity)
        assertEquals(0, explicitZero.glassTransparency)
        assertEquals(MAX_CARD_RADIUS_DP, explicitZero.cardRadiusDp)

        // isDefault 检查
        assertTrue(MihomoSkins.isDefault(MobileAppearanceConfig()))
        assertFalse(MihomoSkins.isDefault(MobileAppearanceConfig(cardRadiusDp = 16)))
        assertFalse(MihomoSkins.isDefault(MobileAppearanceConfig(activeSkinId = SKIN_ID_AMBER)))

        // 切皮肤联动：纯色切至非默认皮肤时自动升为液态玻璃，并套用目标皮肤默认预设
        val solidStart = MobileAppearanceConfig(
            activeSkinId = DEFAULT_SKIN_ID,
            surfaceMaterial = SURFACE_MATERIAL_SOLID,
            cardRadiusDp = 16,
        )
        val aurora = MihomoSkins.applySkinSelection(solidStart, SKIN_ID_AURORA)
        assertEquals(SKIN_ID_AURORA, aurora.activeSkinId)
        assertEquals(SURFACE_MATERIAL_GLASS, aurora.surfaceMaterial)
        assertEquals(GLASS_PRESET_CLEAR, aurora.glassPreset)
        assertEquals(20, aurora.scrimOpacity)
        assertEquals(72, aurora.glassTransparency)
        assertEquals(16, aurora.cardRadiusDp)

        // 云母材质切皮肤应保留云母，但套用新皮肤默认预设
        val micaAmber = MihomoSkins.applySkinSelection(
            aurora.copy(surfaceMaterial = SURFACE_MATERIAL_MICA),
            SKIN_ID_EMERALD,
        )
        assertEquals(SKIN_ID_EMERALD, micaAmber.activeSkinId)
        assertEquals(SURFACE_MATERIAL_MICA, micaAmber.surfaceMaterial)
        assertEquals(GLASS_PRESET_FROSTED, micaAmber.glassPreset)
        assertEquals(50, micaAmber.scrimOpacity)
        assertEquals(32, micaAmber.glassTransparency)

        // 切回原生默认时保留纯色（不强改材质），并套用默认预设 balanced
        val backToDefault = MihomoSkins.applySkinSelection(
            MobileAppearanceConfig(
                activeSkinId = SKIN_ID_AMBER,
                surfaceMaterial = SURFACE_MATERIAL_SOLID,
            ),
            DEFAULT_SKIN_ID,
        )
        assertEquals(DEFAULT_SKIN_ID, backToDefault.activeSkinId)
        assertEquals(SURFACE_MATERIAL_SOLID, backToDefault.surfaceMaterial)
        assertEquals(GLASS_PRESET_BALANCED, backToDefault.glassPreset)
        assertEquals(34, backToDefault.scrimOpacity)
        assertEquals(52, backToDefault.glassTransparency)

        // 应用光学预设
        val presetApplied = MihomoSkins.applyGlassPreset(aurora, GLASS_PRESET_FROSTED)
        assertEquals(GLASS_PRESET_FROSTED, presetApplied.glassPreset)
        assertEquals(50, presetApplied.scrimOpacity)
        assertEquals(32, presetApplied.glassTransparency)
    }

    @Test
    fun resolveColorsAndAppearance_allSkinsThemesAndMaterialsMeetTransparencyAndContrastBounds() {
        val materials = listOf(SURFACE_MATERIAL_GLASS, SURFACE_MATERIAL_MICA, SURFACE_MATERIAL_SOLID)
        val themes = listOf(false, true)

        for (skin in MihomoSkins.all) {
            for (isDark in themes) {
                for (material in materials) {
                    val cfg = MobileAppearanceConfig(
                        activeSkinId = skin.id,
                        surfaceMaterial = material,
                        glassPreset = skin.defaultPreset,
                        scrimOpacity = MihomoSkins.presetById(skin.defaultPreset).scrimOpacity,
                        glassTransparency = MihomoSkins.presetById(skin.defaultPreset).glassTransparency,
                        cardRadiusDp = 14,
                    )
                    val colors = resolveMihomoColors(isDark = isDark, appearance = cfg)
                    val resolved = resolveMihomoAppearance(isDark = isDark, appearance = cfg)

                    assertEquals(isDark, colors.isDark)
                    assertEquals(14.dp, resolved.cardCornerRadius)

                    if (skin.id == DEFAULT_SKIN_ID) {
                        val expectedBase = if (isDark) DarkMihomoColors else LightMihomoColors
                        assertEquals(expectedBase, colors)
                        assertEquals(colors.cardBg, colors.barBg)
                        assertEquals(colors.border, colors.cardSpecularBorder)
                        assertFalse(resolved.hasOpticalBackdrop)
                        assertEquals(Color.Transparent, resolved.scrimColor)
                    } else {
                        assertTrue(resolved.hasOpticalBackdrop)
                        assertEquals(
                            cfg.scrimOpacity / 100f,
                            resolved.scrimColor.alpha,
                            0.005f,
                        )
                        val expectedAccent = if (isDark) skin.darkAccent else skin.lightAccent
                        assertEquals(expectedAccent, colors.accent)

                        // 强调色前景色对比度校验
                        val contrast = contrastRatio(colors.accent, colors.accentText)
                        assertTrue(
                            "皮肤 ${skin.id} (dark=$isDark) 强调色对比度不足: $contrast",
                            contrast >= 3.5,
                        )

                        when (material) {
                            SURFACE_MATERIAL_SOLID -> {
                                assertEquals(1f, colors.cardBg.alpha, 0.005f)
                                assertEquals(1f, colors.barBg.alpha, 0.005f)
                                assertEquals(1f, colors.modalSurface.alpha, 0.005f)
                            }
                            SURFACE_MATERIAL_GLASS, SURFACE_MATERIAL_MICA -> {
                                // Compose Color 内部按 8-bit sRGB 量化 alpha，需留半 LSB 容差
                                val quantEps = 0.005f
                                val minCard = (if (isDark) 0.36f else 0.42f) - quantEps
                                val maxCard = (if (isDark) 0.92f else 0.94f) + quantEps
                                assertTrue(
                                    "cardBg alpha 超界: ${colors.cardBg.alpha}",
                                    colors.cardBg.alpha in minCard..maxCard,
                                )
                                assertTrue(
                                    "barBg 应不低于 cardBg 不透明度",
                                    colors.barBg.alpha >= colors.cardBg.alpha,
                                )
                                assertTrue(
                                    "modalSurface 应维持 0.92..0.96 高可读性: ${colors.modalSurface.alpha}",
                                    colors.modalSurface.alpha in (0.92f - quantEps)..(0.96f + quantEps),
                                )
                                assertTrue(colors.cardSpecularBorder.alpha > 0f)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun transparencySliderAndMicaBoost_behaveMonotonicallyWithHighContrastAccentText() {
        for (isDark in listOf(false, true)) {
            val frostedGlass = resolveMihomoColors(
                isDark = isDark,
                appearance = MobileAppearanceConfig(
                    activeSkinId = SKIN_ID_AURORA,
                    surfaceMaterial = SURFACE_MATERIAL_GLASS,
                    glassTransparency = 0,
                ),
            )
            val clearGlass = resolveMihomoColors(
                isDark = isDark,
                appearance = MobileAppearanceConfig(
                    activeSkinId = SKIN_ID_AURORA,
                    surfaceMaterial = SURFACE_MATERIAL_GLASS,
                    glassTransparency = 100,
                ),
            )
            val clearMica = resolveMihomoColors(
                isDark = isDark,
                appearance = MobileAppearanceConfig(
                    activeSkinId = SKIN_ID_AURORA,
                    surfaceMaterial = SURFACE_MATERIAL_MICA,
                    glassTransparency = 100,
                ),
            )

            assertTrue(
                "更高通透度应降低卡片不透明度",
                clearGlass.cardBg.alpha < frostedGlass.cardBg.alpha,
            )
            assertTrue(
                "云母材质应比同通透度液态玻璃更厚实",
                clearMica.cardBg.alpha > clearGlass.cardBg.alpha,
            )
        }

        // 高亮琥珀/翡翠深色强调色应自动采用深墨色文字，深蓝采用纯白文字
        val lightAurora = resolveMihomoColors(
            isDark = false,
            appearance = MobileAppearanceConfig(activeSkinId = SKIN_ID_AURORA),
        )
        assertEquals(Color(0xFFFFFFFF), lightAurora.accentText)

        val darkAmber = resolveMihomoColors(
            isDark = true,
            appearance = MobileAppearanceConfig(activeSkinId = SKIN_ID_AMBER),
        )
        assertEquals(Color(0xFF09090B), darkAmber.accentText)
        assertTrue(contrastRatio(darkAmber.accent, darkAmber.accentText) >= 8.0)

        val darkEmerald = resolveMihomoColors(
            isDark = true,
            appearance = MobileAppearanceConfig(activeSkinId = SKIN_ID_EMERALD),
        )
        assertEquals(Color(0xFF09090B), darkEmerald.accentText)
        assertTrue(contrastRatio(darkEmerald.accent, darkEmerald.accentText) >= 7.0)
    }

    private fun contrastRatio(c1: Color, c2: Color): Double {
        val l1 = c1.luminance().toDouble()
        val l2 = c2.luminance().toDouble()
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun containsEmoji(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val isEmoji = (cp in 0x1F300..0x1FAFF) ||
                (cp in 0x2600..0x27BF) ||
                (cp in 0x1F1E6..0x1F1FF) ||
                cp == 0xFE0F
            if (isEmoji) return true
            i += Character.charCount(cp)
        }
        return false
    }
}
