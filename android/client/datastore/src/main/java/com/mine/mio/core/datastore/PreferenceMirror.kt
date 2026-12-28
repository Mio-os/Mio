package com.mine.mio.core.datastore

import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.PreferenceSettings

// 偏好开关的同步镜像：DataStore 为唯一权威源，Android 端供首帧同步快照；带内存相等短路，未变更零写盘。
internal class PreferenceMirror(private val prefs: SyncMirrorPrefs) {

    @Volatile
    private var synced: PreferenceSettings? = null

    fun write(p: PreferenceSettings) {
        val current = synced ?: readFromPrefs().also { synced = it }
        if (current == p) return
        prefs.edit(FILE_NAME) {
            putBoolean(KEY_MARKDOWN, p.markdown)
            putBoolean(KEY_LATEX, p.latex)
            putBoolean(KEY_MERMAID, p.mermaid)
            putBoolean(KEY_HTML, p.html)
            putBoolean(KEY_AUTO_SCROLL, p.autoScroll)
            putBoolean(KEY_PIN_USER_MESSAGE, p.pinUserMessage)
            putBoolean(KEY_HAPTIC, p.haptic)
            putBoolean(KEY_NAV_BUTTON, p.navButton)
            putBoolean(KEY_RESTORE_LAST_SESSION, p.restoreLastSession)
            putBoolean(KEY_USER_AVATAR, p.userAvatar)
            putBoolean(KEY_MESSAGE_BUBBLE, p.messageBubble)
            putString(KEY_ASSISTANT_HEADER, p.assistantHeader.name)
            putBoolean(KEY_DATE_TIME, p.dateTime)
            putBoolean(KEY_TOKEN_STATS, p.tokenStats)
            putBoolean(KEY_HTTP_BODY, p.httpBody)
            putBoolean(KEY_LIVE_UPDATE_NOTIFICATION, p.liveUpdateNotification)
        }
        synced = p
    }

    fun snapshot(): PreferenceSettings = synced ?: readFromPrefs().also { synced = it }

    private fun readFromPrefs(): PreferenceSettings = PreferenceSettings(
        markdown = prefs.getBoolean(FILE_NAME, KEY_MARKDOWN, true),
        latex = prefs.getBoolean(FILE_NAME, KEY_LATEX, true),
        mermaid = prefs.getBoolean(FILE_NAME, KEY_MERMAID, false),
        html = prefs.getBoolean(FILE_NAME, KEY_HTML, false),
        autoScroll = prefs.getBoolean(FILE_NAME, KEY_AUTO_SCROLL, true),
        pinUserMessage = prefs.getBoolean(FILE_NAME, KEY_PIN_USER_MESSAGE, false),
        haptic = prefs.getBoolean(FILE_NAME, KEY_HAPTIC, false),
        navButton = prefs.getBoolean(FILE_NAME, KEY_NAV_BUTTON, false),
        restoreLastSession = prefs.getBoolean(FILE_NAME, KEY_RESTORE_LAST_SESSION, true),
        userAvatar = prefs.getBoolean(FILE_NAME, KEY_USER_AVATAR, false),
        messageBubble = prefs.getBoolean(FILE_NAME, KEY_MESSAGE_BUBBLE, true),
        assistantHeader = prefs.getString(FILE_NAME, KEY_ASSISTANT_HEADER, null)
            ?.let { runCatching { AssistantHeaderDisplay.valueOf(it) }.getOrNull() }
            ?: AssistantHeaderDisplay.Assistant,
        dateTime = prefs.getBoolean(FILE_NAME, KEY_DATE_TIME, true),
        tokenStats = prefs.getBoolean(FILE_NAME, KEY_TOKEN_STATS, true),
        httpBody = prefs.getBoolean(FILE_NAME, KEY_HTTP_BODY, false),
        liveUpdateNotification = prefs.getBoolean(FILE_NAME, KEY_LIVE_UPDATE_NOTIFICATION, true),
    )

    private companion object {
        const val FILE_NAME = UI_STARTUP_MIRROR_FILE
        const val KEY_MARKDOWN = "markdown"
        const val KEY_LATEX = "latex"
        const val KEY_MERMAID = "mermaid"
        const val KEY_HTML = "html"
        const val KEY_AUTO_SCROLL = "auto_scroll"
        const val KEY_PIN_USER_MESSAGE = "pin_user_message"
        const val KEY_HAPTIC = "haptic"
        const val KEY_NAV_BUTTON = "nav_button"
        const val KEY_RESTORE_LAST_SESSION = "restore_last_session"
        const val KEY_USER_AVATAR = "user_avatar"
        const val KEY_MESSAGE_BUBBLE = "message_bubble"
        const val KEY_ASSISTANT_HEADER = "assistant_header"
        const val KEY_DATE_TIME = "date_time"
        const val KEY_TOKEN_STATS = "token_stats"
        const val KEY_HTTP_BODY = "http_body"
        const val KEY_LIVE_UPDATE_NOTIFICATION = "live_update_notification"
    }
}
