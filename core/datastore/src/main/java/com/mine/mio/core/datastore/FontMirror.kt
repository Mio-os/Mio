package com.mine.mio.core.datastore

import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.FontSettings
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// 字体设置的同步镜像：合入统一 ui_startup_mirror 文件（零新增 XML 句柄），供首帧 LocalBodyFonts 直接命中，
// 防止自定义字体冷启动首帧用系统字、次帧切字形导致全屏折行与表格缓存击穿；带内存相等短路，未变更零写盘。
internal class FontMirror(private val prefs: SyncMirrorPrefs) {

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var synced: FontSettings? = null

    fun write(settings: FontSettings) {
        val current = synced ?: readFromPrefs().also { synced = it }
        if (current == settings) return
        prefs.edit(UI_STARTUP_MIRROR_FILE) {
            putString(KEY_FONT_GROUP_ID, settings.fontGroupId)
            putString(KEY_CUSTOM_FONTS, json.encodeToString(settings.customFontGroups))
            putString(KEY_FONT_SIZE, settings.fontSize.toString())
            putString(KEY_FONT_WEIGHT, settings.fontWeight.toString())
        }
        synced = settings
    }

    fun snapshot(): FontSettings = synced ?: readFromPrefs().also { synced = it }

    private fun readFromPrefs(): FontSettings = FontSettings(
        fontGroupId = prefs.getString(UI_STARTUP_MIRROR_FILE, KEY_FONT_GROUP_ID, null)
            ?: FontSettings.DEFAULT_FONT_GROUP_ID,
        customFontGroups = prefs.getString(UI_STARTUP_MIRROR_FILE, KEY_CUSTOM_FONTS, null)
            ?.let { runCatching { json.decodeFromString<List<CustomFontGroup>>(it) }.getOrNull() }
            ?: emptyList(),
        fontSize = (prefs.getString(UI_STARTUP_MIRROR_FILE, KEY_FONT_SIZE, null)?.toIntOrNull()
            ?: FontSettings.DEFAULT_FONT_SIZE)
            .coerceIn(FontSettings.MIN_FONT_SIZE, FontSettings.MAX_FONT_SIZE),
        fontWeight = (prefs.getString(UI_STARTUP_MIRROR_FILE, KEY_FONT_WEIGHT, null)?.toIntOrNull()
            ?: FontSettings.DEFAULT_FONT_WEIGHT)
            .let { if (it in FontSettings.FONT_WEIGHTS) it else FontSettings.DEFAULT_FONT_WEIGHT },
    )

    private companion object {
        const val KEY_FONT_GROUP_ID = "font_group_id"
        const val KEY_CUSTOM_FONTS = "font_custom_groups"
        const val KEY_FONT_SIZE = "font_size"
        const val KEY_FONT_WEIGHT = "font_weight"
    }
}
