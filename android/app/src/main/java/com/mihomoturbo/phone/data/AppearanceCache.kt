package com.mihomoturbo.phone.data

import android.content.Context
import android.content.SharedPreferences
import com.mihomoturbo.phone.core.CoreJson
import com.mihomoturbo.phone.core.MobileAppearanceConfig
import com.mihomoturbo.phone.ui.theme.MihomoSkins

/**
 * 冷启动首帧外观缓存契约，便于在 JVM 单测中替换内存实现。
 */
interface AppearanceSnapshotCache {
    fun load(): Pair<String, MobileAppearanceConfig>?
    fun save(themeMode: String, appearance: MobileAppearanceConfig)
}

/**
 * 基于轻量 SharedPreferences("mihomo_appearance_cache") 的同步外观快照缓存。
 * 用于应用冷启动首帧渲染防止皮肤与深浅主题闪烁；Go 侧 config.json 仍为唯一权威来源。
 */
class SharedPrefsAppearanceCache(
    private val prefs: SharedPreferences,
) : AppearanceSnapshotCache {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    override fun load(): Pair<String, MobileAppearanceConfig>? {
        return runCatching {
            val rawTheme = prefs.getString(KEY_THEME_MODE, null)?.trim()?.lowercase()
                ?: return null
            val themeMode = when (rawTheme) {
                "light" -> "light"
                "dark" -> "dark"
                "system" -> "system"
                else -> return null
            }
            val rawJson = prefs.getString(KEY_APPEARANCE_JSON, null)
            val appearance = if (!rawJson.isNullOrBlank()) {
                MihomoSkins.normalize(
                    CoreJson.decodeFromString(MobileAppearanceConfig.serializer(), rawJson),
                )
            } else {
                MobileAppearanceConfig()
            }
            themeMode to appearance
        }.getOrNull()
    }

    override fun save(themeMode: String, appearance: MobileAppearanceConfig) {
        runCatching {
            val normalizedTheme = when (themeMode.trim().lowercase()) {
                "light" -> "light"
                "dark" -> "dark"
                else -> "system"
            }
            val normalizedAppearance = MihomoSkins.normalize(appearance)
            val encoded = CoreJson.encodeToString(
                MobileAppearanceConfig.serializer(),
                normalizedAppearance,
            )
            prefs.edit()
                .putString(KEY_THEME_MODE, normalizedTheme)
                .putString(KEY_APPEARANCE_JSON, encoded)
                .apply()
        }
    }

    companion object {
        const val PREFS_NAME = "mihomo_appearance_cache"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_APPEARANCE_JSON = "appearance_json"
    }
}
