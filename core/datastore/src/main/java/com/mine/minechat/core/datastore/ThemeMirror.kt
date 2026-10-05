package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeSettings
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 主题四键的 SharedPreferences 镜像（2026-09-21 首帧主题闪变修复，理念对齐 MR rememberColorMode 的
 * SharedPreferences 同步通道——MR 只镜像 colorMode，这里四键全镜像）：
 *
 * DataStore 首读是异步文件读（IO 调度），MainActivity 首帧只能拿 initialValue 默认主题顶替；
 * 冷启动「回到原会话」恢复重会话后，主线程被首帧组合（消息列表 markdown/LaTeX 渲染）占住，
 * 真主题的重组排队 1-2 秒才执行 = 用户看到的「先默认主题、后切真主题」。
 *
 * 镜像在 [SettingsDataStore.themeSettings] 每次发射时同步写入微型 SP 文件，首帧经 [snapshot]
 * 同步读出直接做 initialValue：第一帧即真主题、零闪变、不依赖主线程何时空闲。
 * DataStore 仍是唯一权威源，镜像只是只读缓存——写失败/未写入的最坏结果 = 该次启动闪一帧
 * 默认主题（等同旧行为），无害；装机后首次启动镜像必空，属一次性窗口。
 */
internal class ThemeMirror(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // 与 SettingsDataStore 同款宽松 JSON（ignoreUnknownKeys 兜底字段增删）
    private val json = Json { ignoreUnknownKeys = true }

    /** 随主题流发射写镜像：apply() 内存态立即可见，后续 [snapshot] 同步读即最新值。 */
    fun write(settings: ThemeSettings) {
        prefs.edit()
            .putString(KEY_COLOR_MODE, settings.colorMode.name)
            .putString(KEY_THEME_ID, settings.themeId)
            .putBoolean(KEY_DYNAMIC_COLOR, settings.dynamicColor)
            .putString(KEY_CUSTOM_THEMES, json.encodeToString(settings.customThemes))
            .apply()
    }

    /** 同步快照：镜像未写入（装机/升级后首启）回 [ThemeSettings] 默认值，等同旧行为；脏数据兜底同 DataStore 侧。 */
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
