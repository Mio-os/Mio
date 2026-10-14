package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.core.model.PreferenceSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/**
 * 偏好开关域的 DataStore 读写（2026-10-14 自 [SettingsDataStore] 拆出独立域仓——后者行数触 300 硬门，
 * 且偏好域新增 SP 镜像后自成一体：十六键 + 流 + 镜像 + 十六个 setter 全套）。
 * 与 SettingsDataStore 共用同一份 settings Preferences DataStore 文件（`Context.settingsDataStore`
 * internal 共享），不直接暴露给 app，只经 SettingsRepositoryImpl 调用。
 */
class PreferenceSettingsDataStore(private val context: Context) {

    // 偏好（渲染 / 交互 / 展示 / 功能）开关
    private val keyMarkdown = booleanPreferencesKey("markdown")
    private val keyLatex = booleanPreferencesKey("latex")
    private val keyMermaid = booleanPreferencesKey("mermaid")
    private val keyHtml = booleanPreferencesKey("html")
    // B 类代码块 HTML 富渲染门（≠ keyHtml 正文白名单，坑点 #15 两门各管各的；富内容渲染 T8）
    private val keyRichHtml = booleanPreferencesKey("rich_html")
    private val keyAutoScroll = booleanPreferencesKey("auto_scroll")
    private val keyHaptic = booleanPreferencesKey("haptic")
    private val keyNavButton = booleanPreferencesKey("nav_button")
    private val keyRestoreLastSession = booleanPreferencesKey("restore_last_session")
    private val keyUserAvatar = booleanPreferencesKey("user_avatar")
    // 显示消息气泡（用户+助手归一）：新 key；旧 user_bubble / assistant_bubble 已弃用不读
    private val keyMessageBubble = booleanPreferencesKey("message_bubble")
    private val keyAssistantHeader = stringPreferencesKey("assistant_header")
    private val keyDateTime = booleanPreferencesKey("date_time")
    private val keyTokenStats = booleanPreferencesKey("token_stats")
    private val keyFoldThinking = booleanPreferencesKey("fold_thinking")
    private val keyHttpBody = booleanPreferencesKey("http_body")

    // 偏好开关十六键 SP 镜像（首帧同步快照，见 PreferenceMirror KDoc）：随下方 preferenceSettings 每次发射同步写入
    private val preferenceMirror = PreferenceMirror(context)

    // 启动指针 SP 镜像（三指针键由 SelectionDataStore 侧顺写，同一镜像文件，见 StartupMirror KDoc）
    private val startupMirror = StartupMirror(context)

    /** 读偏好开关，脏数据兜底回默认值；每次发射顺写 [preferenceMirror]（首帧快照与权威源天然一致） */
    val preferenceSettings: Flow<PreferenceSettings> = context.settingsDataStore.data.map { prefs ->
        PreferenceSettings(
            markdown = prefs[keyMarkdown] ?: true,
            latex = prefs[keyLatex] ?: true,
            mermaid = prefs[keyMermaid] ?: false,
            html = prefs[keyHtml] ?: false,
            richHtml = prefs[keyRichHtml] ?: false,
            autoScroll = prefs[keyAutoScroll] ?: true,
            haptic = prefs[keyHaptic] ?: false,
            navButton = prefs[keyNavButton] ?: false,
            restoreLastSession = prefs[keyRestoreLastSession] ?: true,
            userAvatar = prefs[keyUserAvatar] ?: false,
            messageBubble = prefs[keyMessageBubble] ?: true,
            assistantHeader = prefs[keyAssistantHeader]
                ?.let { runCatching { AssistantHeaderDisplay.valueOf(it) }.getOrNull() }
                ?: AssistantHeaderDisplay.Assistant,
            dateTime = prefs[keyDateTime] ?: true,
            tokenStats = prefs[keyTokenStats] ?: true,
            foldThinking = prefs[keyFoldThinking] ?: true,
            httpBody = prefs[keyHttpBody] ?: false,
        )
    }.onEach { preferenceMirror.write(it) }

    /**
     * 首帧用偏好开关快照（同步读 SP 镜像，非 suspend）：供聊天页重进首帧 `initialValue`，
     * 富路由两门（mermaid / richHtml）不再以默认「关」起步闪一帧源码卡（见 [PreferenceMirror]）。
     */
    fun preferenceSettingsSnapshot(): PreferenceSettings = preferenceMirror.snapshot()

    /** 写入 Markdown 渲染开关 */
    suspend fun setMarkdown(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyMarkdown] = enabled } }

    /** 写入公式 / LaTeX 渲染开关 */
    suspend fun setLatex(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyLatex] = enabled } }

    /** 写入图表 / Mermaid 渲染开关 */
    suspend fun setMermaid(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyMermaid] = enabled } }

    /** 写入 HTML 渲染开关（正文白名单；≠ 代码块 B 类 [setRichHtml]） */
    suspend fun setHtml(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyHtml] = enabled } }

    /** 写入代码块 HTML 富渲染开关（B 类快照管线，富内容渲染 T8） */
    suspend fun setRichHtml(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyRichHtml] = enabled } }

    /** 写入自动滚动开关 */
    suspend fun setAutoScroll(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyAutoScroll] = enabled } }

    /** 写入触觉反馈开关 */
    suspend fun setHaptic(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyHaptic] = enabled } }

    /** 写入消息导航按钮开关 */
    suspend fun setNavButton(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyNavButton] = enabled } }

    /** 写入「启动时回到原会话」开关（启动逻辑，默认开）；顺写启动镜像（ChatSelection 首帧预填门控，见 StartupMirror KDoc） */
    suspend fun setRestoreLastSession(enabled: Boolean) {
        startupMirror.writeRestoreLastSession(enabled)
        context.settingsDataStore.edit { prefs -> prefs[keyRestoreLastSession] = enabled }
    }

    /** 写入显示用户头像开关 */
    suspend fun setUserAvatar(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyUserAvatar] = enabled } }

    /** 写入显示消息气泡开关（用户 + 助手同开同关） */
    suspend fun setMessageBubble(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyMessageBubble] = enabled } }

    /** 写入「助手头像显示」二选一（enum.name 落盘） */
    suspend fun setAssistantHeader(display: AssistantHeaderDisplay) { context.settingsDataStore.edit { prefs -> prefs[keyAssistantHeader] = display.name } }

    /** 写入显示日期时间开关 */
    suspend fun setDateTime(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyDateTime] = enabled } }

    /** 写入显示 Token 统计开关 */
    suspend fun setTokenStats(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyTokenStats] = enabled } }

    /** 写入自动折叠思考开关 */
    suspend fun setFoldThinking(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyFoldThinking] = enabled } }

    /** 写入记录 HTTP 响应体开关 */
    suspend fun setHttpBody(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyHttpBody] = enabled } }
}
