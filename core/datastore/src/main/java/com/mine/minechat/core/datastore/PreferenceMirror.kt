package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.core.model.PreferenceSettings

// 偏好开关十六键的 SP 镜像：DataStore 仍是唯一权威源，本镜像供首帧同步快照，避免重进首帧以默认值起步闪烁
internal class PreferenceMirror(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // 随偏好流发射写镜像
    fun write(p: PreferenceSettings) {
        prefs.edit()
            .putBoolean(KEY_MARKDOWN, p.markdown)
            .putBoolean(KEY_LATEX, p.latex)
            .putBoolean(KEY_MERMAID, p.mermaid)
            .putBoolean(KEY_HTML, p.html)
            .putBoolean(KEY_RICH_HTML, p.richHtml)
            .putBoolean(KEY_AUTO_SCROLL, p.autoScroll)
            .putBoolean(KEY_HAPTIC, p.haptic)
            .putBoolean(KEY_NAV_BUTTON, p.navButton)
            .putBoolean(KEY_RESTORE_LAST_SESSION, p.restoreLastSession)
            .putBoolean(KEY_USER_AVATAR, p.userAvatar)
            .putBoolean(KEY_MESSAGE_BUBBLE, p.messageBubble)
            .putString(KEY_ASSISTANT_HEADER, p.assistantHeader.name)
            .putBoolean(KEY_DATE_TIME, p.dateTime)
            .putBoolean(KEY_TOKEN_STATS, p.tokenStats)
            .putBoolean(KEY_FOLD_THINKING, p.foldThinking)
            .putBoolean(KEY_HTTP_BODY, p.httpBody)
            .apply()
    }

    // 同步快照：镜像未写入时回默认值；enum 坏值回默认档
    fun snapshot(): PreferenceSettings = PreferenceSettings(
        markdown = prefs.getBoolean(KEY_MARKDOWN, true),
        latex = prefs.getBoolean(KEY_LATEX, true),
        mermaid = prefs.getBoolean(KEY_MERMAID, false),
        html = prefs.getBoolean(KEY_HTML, false),
        richHtml = prefs.getBoolean(KEY_RICH_HTML, false),
        autoScroll = prefs.getBoolean(KEY_AUTO_SCROLL, true),
        haptic = prefs.getBoolean(KEY_HAPTIC, false),
        navButton = prefs.getBoolean(KEY_NAV_BUTTON, false),
        restoreLastSession = prefs.getBoolean(KEY_RESTORE_LAST_SESSION, true),
        userAvatar = prefs.getBoolean(KEY_USER_AVATAR, false),
        messageBubble = prefs.getBoolean(KEY_MESSAGE_BUBBLE, true),
        assistantHeader = prefs.getString(KEY_ASSISTANT_HEADER, null)
            ?.let { runCatching { AssistantHeaderDisplay.valueOf(it) }.getOrNull() }
            ?: AssistantHeaderDisplay.Assistant,
        dateTime = prefs.getBoolean(KEY_DATE_TIME, true),
        tokenStats = prefs.getBoolean(KEY_TOKEN_STATS, true),
        foldThinking = prefs.getBoolean(KEY_FOLD_THINKING, true),
        httpBody = prefs.getBoolean(KEY_HTTP_BODY, false),
    )

    private companion object {
        const val FILE_NAME = "preference_mirror"
        const val KEY_MARKDOWN = "markdown"
        const val KEY_LATEX = "latex"
        const val KEY_MERMAID = "mermaid"
        const val KEY_HTML = "html"
        const val KEY_RICH_HTML = "rich_html"
        const val KEY_AUTO_SCROLL = "auto_scroll"
        const val KEY_HAPTIC = "haptic"
        const val KEY_NAV_BUTTON = "nav_button"
        const val KEY_RESTORE_LAST_SESSION = "restore_last_session"
        const val KEY_USER_AVATAR = "user_avatar"
        const val KEY_MESSAGE_BUBBLE = "message_bubble"
        const val KEY_ASSISTANT_HEADER = "assistant_header"
        const val KEY_DATE_TIME = "date_time"
        const val KEY_TOKEN_STATS = "token_stats"
        const val KEY_FOLD_THINKING = "fold_thinking"
        const val KEY_HTTP_BODY = "http_body"
    }
}
