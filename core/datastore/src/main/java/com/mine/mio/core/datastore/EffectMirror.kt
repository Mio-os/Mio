package com.mine.mio.core.datastore

import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.PageLayoutMode
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.SurfaceStyleMode

// 特效与布局设置的同步镜像：DataStore 为唯一权威源，Android 端供首帧同步快照
internal class EffectMirror(private val prefs: SyncMirrorPrefs) {

    fun write(e: EffectSettings) {
        prefs.edit(FILE_NAME) {
            putBoolean(KEY_AVATAR_SURGE, e.avatarSurge)
            putBoolean(KEY_MESSAGE_ANIMATION, e.messageAnimation)
            putString(KEY_SURFACE_STYLE_MODE, e.surfaceStyleMode.name)
            putString(KEY_SIDEBAR_MODE, e.sidebarMode.name)
            putString(KEY_PAGE_LAYOUT_MODE, e.pageLayoutMode.name)
            putBoolean(KEY_SCROLL_BOUNCE, e.scrollBounce)
        }
    }

    fun snapshot(): EffectSettings {
        val mode = prefs.getString(FILE_NAME, KEY_SURFACE_STYLE_MODE, null)
            ?.let { runCatching { SurfaceStyleMode.valueOf(it) }.getOrNull() }
            ?: legacySurfaceStyleMode()
        return EffectSettings(
            avatarSurge = prefs.getBoolean(FILE_NAME, KEY_AVATAR_SURGE, true),
            messageAnimation = prefs.getBoolean(FILE_NAME, KEY_MESSAGE_ANIMATION, false),
            surfaceStyleMode = mode,
            sidebarMode = prefs.getString(FILE_NAME, KEY_SIDEBAR_MODE, null)
                ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
                ?: SidebarMode.Overlay,
            pageLayoutMode = prefs.getString(FILE_NAME, KEY_PAGE_LAYOUT_MODE, null)
                ?.let { runCatching { PageLayoutMode.valueOf(it) }.getOrNull() }
                ?: PageLayoutMode.Simple,
            scrollBounce = prefs.getBoolean(FILE_NAME, KEY_SCROLL_BOUNCE, false),
        )
    }

    private fun legacySurfaceStyleMode(): SurfaceStyleMode {
        val legacyGlass = prefs.getBoolean(FILE_NAME, LEGACY_KEY_GLASS_BLUR, false) ||
            prefs.getString(FILE_NAME, LEGACY_KEY_NAV_BAR_MODE, null) == "Glass"
        return if (legacyGlass) SurfaceStyleMode.Glass else SurfaceStyleMode.Texture
    }

    private companion object {
        const val FILE_NAME = "effect_mirror"
        const val KEY_AVATAR_SURGE = "avatar_surge"
        const val KEY_MESSAGE_ANIMATION = "message_animation"
        const val KEY_SURFACE_STYLE_MODE = "surface_style_mode"
        const val KEY_SIDEBAR_MODE = "sidebar_mode"
        const val KEY_PAGE_LAYOUT_MODE = "page_layout_mode"
        const val KEY_SCROLL_BOUNCE = "scroll_bounce"
        const val LEGACY_KEY_GLASS_BLUR = "glass_blur"
        const val LEGACY_KEY_NAV_BAR_MODE = "nav_bar_mode"
    }
}
