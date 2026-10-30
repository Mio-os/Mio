package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.core.model.EffectSettings
import com.mine.minechat.core.model.SidebarMode

/**
 * 特效五键的 SharedPreferences 镜像（模式同 [ThemeMirror] / [ProfileMirror]；
 * [PreferenceMirror] 同轮立项——同一根因「重进首帧默认值起步」的另一现场）。
 *
 * **症状**（真机取证实证，RichPerf 气泡标记）：重进首帧 `EffectSettings()` 默认值起步——glassBlur
 * 默认关 ⇒ 开着毛玻璃的用户看到气泡**先无玻璃、下一帧玻璃才弹上**（「毛玻璃关 → 开」翻转 2/2 次
 * 重进复现）；sidebarMode / avatarSurge / messageAnimation 同理各闪一帧默认态再翻真值。
 *
 * **修法**：随 [SettingsDataStore.effectSettings] 每次发射同步写入；[snapshot] 供 ChatScreen 的
 * `initialValue` 首帧即真值。DataStore 仍是唯一权威源，镜像只是只读缓存——未写入的最坏结果
 * = 该次上屏闪一帧默认态（等同旧行为），无害。
 */
internal class EffectMirror(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** 随特效流发射写镜像：apply() 内存态立即可见，后续 [snapshot] 同步读即最新值。 */
    fun write(e: EffectSettings) {
        prefs.edit()
            .putBoolean(KEY_AVATAR_SURGE, e.avatarSurge)
            .putBoolean(KEY_MESSAGE_ANIMATION, e.messageAnimation)
            .putBoolean(KEY_GLASS_BLUR, e.glassBlur)
            .putString(KEY_SIDEBAR_MODE, e.sidebarMode.name)
            .putString(KEY_CHAT_HEADER_STYLE, e.chatHeaderStyle.name)
            .putBoolean(KEY_SCROLL_BOUNCE, e.scrollBounce)
            .apply()
    }

    /** 同步快照：镜像未写入（装机/升级后首启）回 [EffectSettings] 默认值，等同旧行为；
     * 脏数据兜底与 DataStore 流同款（enum 坏值回默认档）。 */
    fun snapshot(): EffectSettings = EffectSettings(
        avatarSurge = prefs.getBoolean(KEY_AVATAR_SURGE, true),
        messageAnimation = prefs.getBoolean(KEY_MESSAGE_ANIMATION, false),
        glassBlur = prefs.getBoolean(KEY_GLASS_BLUR, false),
        sidebarMode = prefs.getString(KEY_SIDEBAR_MODE, null)
            ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
            ?: SidebarMode.Overlay,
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
        const val KEY_CHAT_HEADER_STYLE = "chat_header_style"
        const val KEY_SCROLL_BOUNCE = "scroll_bounce"
    }
}
