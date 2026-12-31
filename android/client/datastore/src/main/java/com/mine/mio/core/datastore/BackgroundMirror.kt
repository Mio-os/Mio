package com.mine.mio.core.datastore

import com.mine.mio.core.model.ChatBackgroundSettings
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// 聊天背景外观偏好的首帧同步镜像，确保冷启动首帧即命中目标背景与透明度，零白屏闪烁。
internal class BackgroundMirror(private val prefs: SyncMirrorPrefs) {

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var synced: ChatBackgroundSettings? = null

    fun write(settings: ChatBackgroundSettings) {
        val current = synced ?: readFromPrefs().also { synced = it }
        if (current == settings) return
        prefs.edit(FILE_NAME) {
            putString(KEY_ACTIVE, settings.activeBackground)
            putString(KEY_SAVED, json.encodeToString(settings.savedBackgrounds))
            putBoolean(KEY_GRADIENT, settings.useGradientBackground)
            putString(KEY_OPACITY, settings.backgroundOpacity.toString())
            putString(KEY_FOLLOW_NODE, if (settings.followNodeBackground) "1" else "0")
        }
        synced = settings
    }

    fun snapshot(): ChatBackgroundSettings = synced ?: readFromPrefs().also { synced = it }

    private fun readFromPrefs(): ChatBackgroundSettings {
        val saved = prefs.getString(FILE_NAME, KEY_SAVED, null)
            ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
            ?: emptyList()
        val opacity = prefs.getString(FILE_NAME, KEY_OPACITY, null)
            ?.toFloatOrNull()
            ?.coerceIn(0f, 1f)
            ?: 1.0f
        val active = prefs.getString(FILE_NAME, KEY_ACTIVE, null).orEmpty()
        val useGradient = prefs.getBoolean(FILE_NAME, KEY_GRADIENT, false)
        val followRaw = prefs.getString(FILE_NAME, KEY_FOLLOW_NODE, null)
        val followNode = when (followRaw) {
            "1" -> true
            "0" -> false
            else -> active.isBlank() && !useGradient
        }
        return ChatBackgroundSettings(
            activeBackground = active,
            savedBackgrounds = saved,
            useGradientBackground = useGradient,
            backgroundOpacity = opacity,
            followNodeBackground = followNode,
        )
    }

    private companion object {
        const val FILE_NAME = UI_STARTUP_MIRROR_FILE
        const val KEY_ACTIVE = "chat_bg_active"
        const val KEY_SAVED = "chat_bg_saved"
        const val KEY_GRADIENT = "chat_bg_gradient"
        const val KEY_OPACITY = "chat_bg_opacity"
        const val KEY_FOLLOW_NODE = "chat_bg_follow_node"
    }
}
