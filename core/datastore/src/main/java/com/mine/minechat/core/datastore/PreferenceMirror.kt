package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.core.model.PreferenceSettings

/**
 * 偏好开关十六键的 SharedPreferences 镜像（模式同 [ThemeMirror] / [ProfileMirror]；2026-10-14
 * 双击往返重进「富路由两门首帧误判」根治）。
 *
 * **症状**（真机取证实证，RichRepro 路由日志）：双击输入栏进 Home 再返回聊天页——整页组合销毁重建，
 * ChatScreenData 的 `preferenceSettings.collectAsStateWithLifecycle(initialValue = PreferenceSettings())`
 * 以**默认值**起步，而 mermaid / richHtml 两门默认**关** ⇒ 富内容路由首帧判「开关关」把 html / mermaid
 * 围栏渲染成**源码卡**，约 36ms 后 DataStore 真值到位才翻成快照卡——每个富块每次重进都闪一遍
 * 「代码块 → 图片」（取证 3/3 次重进复现；冷启动反而无症状：DataStore 首读先于聊天组合完成）。
 *
 * **修法**：镜像在 [PreferenceSettingsDataStore.preferenceSettings] 每次发射时同步写入微型 SP 文件，
 * 首帧经 [snapshot] 同步读出直接做消费方 `initialValue`：第一帧即真门值，源码卡闪现不再上屏。
 * DataStore 仍是唯一权威源，镜像只是只读缓存——写失败 / 未写入（装机或升级后首启）的最坏结果
 * = 该次上屏闪一帧源码卡（等同旧行为），无害。
 */
internal class PreferenceMirror(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** 随偏好流发射写镜像：apply() 内存态立即可见，后续 [snapshot] 同步读即最新值。 */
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

    /** 同步快照：镜像未写入（装机/升级后首启）回 [PreferenceSettings] 默认值，等同旧行为；
     * 脏数据兜底与 DataStore 流同款（enum 坏值回默认档）。 */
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
