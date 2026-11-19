package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.core.model.EffectSettings
import com.mine.minechat.core.model.NavBarMode
import com.mine.minechat.core.model.SidebarMode

// 特效五键的 SP 镜像：DataStore 为唯一权威源，本镜像供 ChatScreen 重进首帧同步快照
internal class EffectMirror(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // 随特效流发射写镜像
    fun write(e: EffectSettings) {
        prefs.edit()
            .putBoolean(KEY_AVATAR_SURGE, e.avatarSurge)
            .putBoolean(KEY_MESSAGE_ANIMATION, e.messageAnimation)
            .putBoolean(KEY_GLASS_BLUR, e.glassBlur)
            .putString(KEY_SIDEBAR_MODE, e.sidebarMode.name)
            .putString(KEY_NAV_BAR_MODE, e.navBarMode.name)
            .putString(KEY_CHAT_HEADER_STYLE, e.chatHeaderStyle.name)
            .putBoolean(KEY_SCROLL_BOUNCE, e.scrollBounce)
            .apply()
    }

    // 同步快照：镜像未写入时回默认值；enum 坏值回默认档
    fun snapshot(): EffectSettings = EffectSettings(
        avatarSurge = prefs.getBoolean(KEY_AVATAR_SURGE, true),
        messageAnimation = prefs.getBoolean(KEY_MESSAGE_ANIMATION, false),
        glassBlur = prefs.getBoolean(KEY_GLASS_BLUR, false),
        sidebarMode = prefs.getString(KEY_SIDEBAR_MODE, null)
            ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
            ?: SidebarMode.Overlay,
        navBarMode = prefs.getString(KEY_NAV_BAR_MODE, null)
            ?.let { runCatching { NavBarMode.valueOf(it) }.getOrNull() }
            ?: NavBarMode.Normal,
        chatHeaderStyle = prefs.getString(KEY_CHAT_HEADER_STYLE, null)
            ?.let { runCatching { ChatHeaderStyle.valueOf(it) }.getOrNull() }
            ?: ChatHeaderStyle.Simple,
        scrollBounce = prefs.getBoolean(KEY_SCROLL_BOUNCE, false),
    )

    private companion object {
        const val FILE_NAME = "effect_mirror"
        const val KEY_AVATAR_SURGE = "avatar_surge"
        const val KEY_MESSAGE_ANIMATION = "message_animation"
        const val KEY_GLASS_BLUR = "glass_blur"
        const val KEY_SIDEBAR_MODE = "sidebar_mode"
        const val KEY_NAV_BAR_MODE = "nav_bar_mode"
        const val KEY_CHAT_HEADER_STYLE = "chat_header_style"
        const val KEY_SCROLL_BOUNCE = "scroll_bounce"
    }
}
