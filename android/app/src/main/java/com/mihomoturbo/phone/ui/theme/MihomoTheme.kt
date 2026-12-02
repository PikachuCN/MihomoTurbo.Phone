package com.mihomoturbo.phone.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.mihomoturbo.phone.core.MobileAppearanceConfig

/**
 * Linear / Apple 风格的克制中性色板与语义微底色 Token。
 * 精确对齐参考项目 liteui/theme.go 的浅色与深色定义。
 */
@Immutable
data class MihomoColors(
    val isDark: Boolean,
    val rootBg: Color,
    val cardBg: Color,
    val cardBgHover: Color,
    val insetBg: Color,
    val insetBgHover: Color,
    val rowSelected: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentBg: Color,
    val accentBorder: Color,
    val accentText: Color,
    val emerald: Color,
    val emeraldBg: Color,
    val emeraldBorder: Color,
    val amber: Color,
    val amberBg: Color,
    val amberBorder: Color,
    val rose: Color,
    val roseBg: Color,
    val roseBorder: Color,
    val violet: Color,
    val violetBg: Color,
    val violetBorder: Color,
    val modalSurface: Color,
    val modalBackdrop: Color,
    val barBg: Color = cardBg,
    val cardSpecularBorder: Color = border,
)

val LightMihomoColors = MihomoColors(
    isDark = false,
    rootBg = Color(0xFFFBFBFD),
    cardBg = Color(0xFFFFFFFF),
    cardBgHover = Color(0xFFF5F5F7),
    insetBg = Color(0xFFF4F4F6),
    insetBgHover = Color(0xFFEAEAEE),
    rowSelected = Color(0xFF2563EB).copy(alpha = 0.10f),
    border = Color(0xFF18181B).copy(alpha = 0.09f),
    borderStrong = Color(0xFF18181B).copy(alpha = 0.15f),
    textPrimary = Color(0xFF18181B),
    textSecondary = Color(0xFF3F3F46),
    textMuted = Color(0xFF71717A),
    accent = Color(0xFF2563EB),
    accentBg = Color(0xFF2563EB).copy(alpha = 0.10f),
    accentBorder = Color(0xFF2563EB).copy(alpha = 0.30f),
    accentText = Color(0xFFFFFFFF),
    emerald = Color(0xFF059669),
    emeraldBg = Color(0xFF10B981).copy(alpha = 0.11f),
    emeraldBorder = Color(0xFF10B981).copy(alpha = 0.30f),
    amber = Color(0xFFD97706),
    amberBg = Color(0xFFF59E0B).copy(alpha = 0.12f),
    amberBorder = Color(0xFFD97706).copy(alpha = 0.30f),
    rose = Color(0xFFE11D48),
    roseBg = Color(0xFFF43F5E).copy(alpha = 0.10f),
    roseBorder = Color(0xFFE11D48).copy(alpha = 0.28f),
    violet = Color(0xFF7C3AED),
    violetBg = Color(0xFF7C3AED).copy(alpha = 0.10f),
    violetBorder = Color(0xFF7C3AED).copy(alpha = 0.28f),
    modalSurface = Color(0xFFFFFFFF),
    modalBackdrop = Color(0xFF09090B).copy(alpha = 0.35f),
    barBg = Color(0xFFFFFFFF),
    cardSpecularBorder = Color(0xFF18181B).copy(alpha = 0.09f),
)

val DarkMihomoColors = MihomoColors(
    isDark = true,
    rootBg = Color(0xFF09090B),
    cardBg = Color(0xFF111114),
    cardBgHover = Color(0xFF18181D),
    insetBg = Color(0xFF18181C),
    insetBgHover = Color(0xFF202026),
    rowSelected = Color(0xFF3B82F6).copy(alpha = 0.14f),
    border = Color(0xFFFFFFFF).copy(alpha = 0.08f),
    borderStrong = Color(0xFFFFFFFF).copy(alpha = 0.14f),
    textPrimary = Color(0xFFF4F4F5),
    textSecondary = Color(0xFFD4D4D8),
    textMuted = Color(0xFF8E8E98),
    accent = Color(0xFF60A5FA),
    accentBg = Color(0xFF3B82F6).copy(alpha = 0.16f),
    accentBorder = Color(0xFF60A5FA).copy(alpha = 0.36f),
    accentText = Color(0xFFFFFFFF),
    emerald = Color(0xFF34D399),
    emeraldBg = Color(0xFF10B981).copy(alpha = 0.14f),
    emeraldBorder = Color(0xFF34D399).copy(alpha = 0.32f),
    amber = Color(0xFFFBBF24),
    amberBg = Color(0xFFF59E0B).copy(alpha = 0.14f),
    amberBorder = Color(0xFFFBBF24).copy(alpha = 0.32f),
    rose = Color(0xFFFB7185),
    roseBg = Color(0xFFF43F5E).copy(alpha = 0.15f),
    roseBorder = Color(0xFFFB7185).copy(alpha = 0.34f),
    violet = Color(0xFFA78BFA),
    violetBg = Color(0xFF8B5CF6).copy(alpha = 0.15f),
    violetBorder = Color(0xFFA78BFA).copy(alpha = 0.34f),
    modalSurface = Color(0xFF141418),
    modalBackdrop = Color(0xFF000000).copy(alpha = 0.56f),
    barBg = Color(0xFF111114),
    cardSpecularBorder = Color(0xFFFFFFFF).copy(alpha = 0.08f),
)

val LocalMihomoColors = staticCompositionLocalOf { LightMihomoColors }

val LocalMihomoAppearance = staticCompositionLocalOf {
    resolveMihomoAppearance(isDark = false, appearance = MobileAppearanceConfig())
}

/**
 * 等宽数字（Tabular Figures）排版特性常量，用于速率、延迟、端口、内存等动态数值。
 */
const val TABULAR_NUMS_FEATURE = "tnum"

val MihomoTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.1).sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 14.sp,
    ),
)

/**
 * 常用等宽数字与等宽代码辅助样式。
 */
object MihomoTextStyles {
    val tabularBody: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = TABULAR_NUMS_FEATURE,
    )

    val tabularSmall: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = TABULAR_NUMS_FEATURE,
    )

    val monoCode: TextStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = TABULAR_NUMS_FEATURE,
    )
}

val MihomoShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

object MihomoTheme {
    val colors: MihomoColors
        @Composable
        @ReadOnlyComposable
        get() = LocalMihomoColors.current

    val appearance: MihomoResolvedAppearance
        @Composable
        @ReadOnlyComposable
        get() = LocalMihomoAppearance.current
}

/**
 * 根据主题配置字符串（"system" / "light" / "dark"）解析当前是否启用深色模式。
 */
fun resolveDarkTheme(themeMode: String, systemDark: Boolean): Boolean {
    return when (themeMode.trim().lowercase()) {
        "dark" -> true
        "light" -> false
        else -> systemDark
    }
}

private fun MihomoColors.toMaterialColorScheme() = if (isDark) {
    darkColorScheme(
        primary = accent,
        onPrimary = accentText,
        primaryContainer = accentBg,
        onPrimaryContainer = accent,
        secondary = violet,
        onSecondary = accentText,
        secondaryContainer = violetBg,
        onSecondaryContainer = violet,
        tertiary = emerald,
        onTertiary = accentText,
        tertiaryContainer = emeraldBg,
        onTertiaryContainer = emerald,
        background = rootBg,
        onBackground = textPrimary,
        surface = cardBg,
        onSurface = textPrimary,
        surfaceVariant = insetBg,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = rootBg,
        surfaceContainerLow = cardBg,
        surfaceContainer = modalSurface,
        surfaceContainerHigh = insetBg,
        surfaceContainerHighest = insetBgHover,
        outline = border,
        outlineVariant = borderStrong,
        error = rose,
        onError = accentText,
        errorContainer = roseBg,
        onErrorContainer = rose,
        scrim = modalBackdrop,
    )
} else {
    lightColorScheme(
        primary = accent,
        onPrimary = accentText,
        primaryContainer = accentBg,
        onPrimaryContainer = accent,
        secondary = violet,
        onSecondary = accentText,
        secondaryContainer = violetBg,
        onSecondaryContainer = violet,
        tertiary = emerald,
        onTertiary = accentText,
        tertiaryContainer = emeraldBg,
        onTertiaryContainer = emerald,
        background = rootBg,
        onBackground = textPrimary,
        surface = cardBg,
        onSurface = textPrimary,
        surfaceVariant = insetBg,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = cardBg,
        surfaceContainerLow = rootBg,
        surfaceContainer = modalSurface,
        surfaceContainerHigh = insetBg,
        surfaceContainerHighest = insetBgHover,
        outline = border,
        outlineVariant = borderStrong,
        error = rose,
        onError = accentText,
        errorContainer = roseBg,
        onErrorContainer = rose,
        scrim = modalBackdrop,
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * MihomoTurbo 全局主题入口。
 * 支持 "system" / "light" / "dark" 与内置光学皮肤配置，自动同步状态栏与导航栏图标深浅反色。
 */
@Composable
fun MihomoTheme(
    themeMode: String = "system",
    appearance: MobileAppearanceConfig = MobileAppearanceConfig(),
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = resolveDarkTheme(themeMode, systemDark)
    val resolvedAppearance = remember(isDark, appearance) {
        resolveMihomoAppearance(isDark = isDark, appearance = appearance)
    }
    val mihomoColors = remember(isDark, appearance) {
        resolveMihomoColors(isDark = isDark, appearance = appearance)
    }
    val colorScheme = remember(mihomoColors) {
        mihomoColors.toMaterialColorScheme()
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !isDark
            controller.isAppearanceLightNavigationBars = !isDark
        }
    }

    CompositionLocalProvider(
        LocalMihomoColors provides mihomoColors,
        LocalMihomoAppearance provides resolvedAppearance,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MihomoTypography,
            shapes = MihomoShapes,
        ) {
            CompositionLocalProvider(LocalContentColor provides mihomoColors.textPrimary) {
                content()
            }
        }
    }
}
