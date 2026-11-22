package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.EffectSettings
import com.mine.minechat.core.model.PageLayoutMode
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.SurfaceStyleMode

// 特效与布局设置的 SP 镜像：DataStore 为唯一权威源，本镜像供首帧同步快照
internal class EffectMirror(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // 随特效流发射写镜像
    fun write(e: EffectSettings) {
        prefs.edit()
            .putBoolean(KEY_AVATAR_SURGE, e.avatarSurge)
            .putBoolean(KEY_MESSAGE_ANIMATION, e.messageAnimation)
            .putString(KEY_SURFACE_STYLE_MODE, e.surfaceStyleMode.name)
            .putString(KEY_SIDEBAR_MODE, e.sidebarMode.name)
            .putString(KEY_PAGE_LAYOUT_MODE, e.pageLayoutMode.name)
            .putBoolean(KEY_SCROLL_BOUNCE, e.scrollBounce)
            .apply()
    }

    // 同步快照：镜像未写入时回默认值（旧键平滑回退）；enum 坏值回默认档
    fun snapshot(): EffectSettings {
        val mode = prefs.getString(KEY_SURFACE_STYLE_MODE, null)
            ?.let { runCatching { SurfaceStyleMode.valueOf(it) }.getOrNull() }
            ?: legacySurfaceStyleMode()
        return EffectSettings(
            avatarSurge = prefs.getBoolean(KEY_AVATAR_SURGE, true),
            messageAnimation = prefs.getBoolean(KEY_MESSAGE_ANIMATION, false),
            surfaceStyleMode = mode,
            sidebarMode = prefs.getString(KEY_SIDEBAR_MODE, null)
                ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
                ?: SidebarMode.Overlay,
            pageLayoutMode = prefs.getString(KEY_PAGE_LAYOUT_MODE, null)
                ?.let { runCatching { PageLayoutMode.valueOf(it) }.getOrNull() }
                ?: PageLayoutMode.Simple,
            scrollBounce = prefs.getBoolean(KEY_SCROLL_BOUNCE, false),
        )
    }

    private fun legacySurfaceStyleMode(): SurfaceStyleMode {
        val legacyGlass = prefs.getBoolean(LEGACY_KEY_GLASS_BLUR, false) ||
            prefs.getString(LEGACY_KEY_NAV_BAR_MODE, null) == "Glass"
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
