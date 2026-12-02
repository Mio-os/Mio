package com.mine.mio.core.datastore

import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeSettings
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// 主题四键的同步镜像：DataStore 为唯一权威源，Android 端经 SyncMirrorPrefs 写 SharedPreferences 供首帧同步快照；
// 带内存相等短路：冷启动读取未变更时零序列化、零 apply() 写盘。
internal class ThemeMirror(private val prefs: SyncMirrorPrefs) {

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var synced: ThemeSettings? = null

    fun write(settings: ThemeSettings) {
        val current = synced ?: readFromPrefs().also { synced = it }
        if (current == settings) return
        prefs.edit(FILE_NAME) {
            putString(KEY_COLOR_MODE, settings.colorMode.name)
            putString(KEY_THEME_ID, settings.themeId)
            putBoolean(KEY_DYNAMIC_COLOR, settings.dynamicColor)
            putString(KEY_CUSTOM_THEMES, json.encodeToString(settings.customThemes))
        }
        synced = settings
    }

    fun snapshot(): ThemeSettings = synced ?: readFromPrefs().also { synced = it }

    private fun readFromPrefs(): ThemeSettings = ThemeSettings(
        colorMode = prefs.getString(FILE_NAME, KEY_COLOR_MODE, null)
            ?.let { runCatching { ColorMode.valueOf(it) }.getOrNull() }
            ?: ColorMode.System,
        themeId = prefs.getString(FILE_NAME, KEY_THEME_ID, null) ?: ThemeSettings.DEFAULT_THEME_ID,
        dynamicColor = prefs.getBoolean(FILE_NAME, KEY_DYNAMIC_COLOR, false),
        customThemes = prefs.getString(FILE_NAME, KEY_CUSTOM_THEMES, null)
            ?.let { runCatching { json.decodeFromString<List<CustomTheme>>(it) }.getOrNull() }
            ?: emptyList(),
    )

    private companion object {
        const val FILE_NAME = UI_STARTUP_MIRROR_FILE
        const val KEY_COLOR_MODE = "color_mode"
        const val KEY_THEME_ID = "theme_id"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_CUSTOM_THEMES = "custom_themes"
    }
}
