package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeSettings
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// 主题四键的 SP 镜像：DataStore 为唯一权威源，本镜像供 MainActivity 首帧同步快照，避免首帧闪默认主题
internal class ThemeMirror(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // 与 SettingsDataStore 同款宽松 JSON（ignoreUnknownKeys 兜底字段增删）
    private val json = Json { ignoreUnknownKeys = true }

    // 随主题流发射写镜像
    fun write(settings: ThemeSettings) {
        prefs.edit()
            .putString(KEY_COLOR_MODE, settings.colorMode.name)
            .putString(KEY_THEME_ID, settings.themeId)
            .putBoolean(KEY_DYNAMIC_COLOR, settings.dynamicColor)
            .putString(KEY_CUSTOM_THEMES, json.encodeToString(settings.customThemes))
            .apply()
    }

    // 同步快照：镜像未写入时回默认值；脏数据兜底同 DataStore 侧
    fun snapshot(): ThemeSettings = ThemeSettings(
        colorMode = prefs.getString(KEY_COLOR_MODE, null)
            ?.let { runCatching { ColorMode.valueOf(it) }.getOrNull() }
            ?: ColorMode.System,
        themeId = prefs.getString(KEY_THEME_ID, null) ?: ThemeSettings.DEFAULT_THEME_ID,
        dynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, false),
        customThemes = prefs.getString(KEY_CUSTOM_THEMES, null)
            ?.let { runCatching { json.decodeFromString<List<CustomTheme>>(it) }.getOrNull() }
            ?: emptyList(),
    )

    private companion object {
        const val FILE_NAME = "theme_mirror"
        const val KEY_COLOR_MODE = "color_mode"
        const val KEY_THEME_ID = "theme_id"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_CUSTOM_THEMES = "custom_themes"
    }
}
