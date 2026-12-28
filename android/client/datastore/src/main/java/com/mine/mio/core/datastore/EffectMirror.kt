package com.mine.mio.core.datastore

import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.SurfacePackRecipe
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// 特效与外观设置的同步镜像：DataStore 为唯一权威源，Android 端供首帧同步快照；带内存相等短路，未变更零写盘。
internal class EffectMirror(private val prefs: SyncMirrorPrefs) {

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var synced: EffectSettings? = null

    fun write(e: EffectSettings) {
        val normalized = e.copy(
            styleKitId = EffectSettings.normalizeStyleKitId(e.styleKitId),
            surfaceByStyleKit = e.surfaceByStyleKit.filterKeys { it != EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID },
        )
        val current = synced ?: readFromPrefs().also { synced = it }
        if (current == normalized) return
        prefs.edit(FILE_NAME) {
            putBoolean(KEY_AVATAR_SURGE, normalized.avatarSurge)
            putBoolean(KEY_MESSAGE_ANIMATION, normalized.messageAnimation)
            putString(KEY_STYLE_KIT_ID, normalized.styleKitId)
            putString(KEY_SURFACE_BY_STYLE, json.encodeToString(normalized.surfaceByStyleKit))
            putString(KEY_SIDEBAR_MODE, normalized.sidebarMode.name)
            putBoolean(KEY_SCROLL_BOUNCE, normalized.scrollBounce)
        }
        synced = normalized
    }

    fun snapshot(): EffectSettings = synced ?: readFromPrefs().also { synced = it }

    private fun readFromPrefs(): EffectSettings {
        val surfaceByStyle = prefs.getString(FILE_NAME, KEY_SURFACE_BY_STYLE, null)
            ?.let { raw ->
                runCatching { json.decodeFromString<Map<String, SurfacePackRecipe>>(raw) }.getOrNull()
            }
            ?.filterKeys { it != EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID }
            ?.mapValues { (kitId, recipe) ->
                recipe.copy(id = "$kitId-surface", builtIn = false).normalized("$kitId-surface")
            }
            ?: emptyMap()
        return EffectSettings(
            avatarSurge = prefs.getBoolean(FILE_NAME, KEY_AVATAR_SURGE, true),
            messageAnimation = prefs.getBoolean(FILE_NAME, KEY_MESSAGE_ANIMATION, false),
            styleKitId = EffectSettings.normalizeStyleKitId(prefs.getString(FILE_NAME, KEY_STYLE_KIT_ID, null)),
            surfaceByStyleKit = surfaceByStyle,
            sidebarMode = prefs.getString(FILE_NAME, KEY_SIDEBAR_MODE, null)
                ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
                ?: SidebarMode.Overlay,
            scrollBounce = prefs.getBoolean(FILE_NAME, KEY_SCROLL_BOUNCE, false),
        )
    }

    private companion object {
        const val FILE_NAME = UI_STARTUP_MIRROR_FILE
        const val KEY_AVATAR_SURGE = "avatar_surge"
        const val KEY_MESSAGE_ANIMATION = "message_animation"
        const val KEY_STYLE_KIT_ID = "style_kit_id"
        const val KEY_SURFACE_BY_STYLE = "surface_by_style_v2"
        const val KEY_SIDEBAR_MODE = "sidebar_mode"
        const val KEY_SCROLL_BOUNCE = "scroll_bounce"
    }
}
