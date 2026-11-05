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

// 偏好开关域的 DataStore 读写（与 SettingsDataStore 共用同一 settings 文件），供 SettingsRepositoryImpl 调用
class PreferenceSettingsDataStore(private val context: Context) {

    // 偏好（渲染 / 交互 / 展示 / 功能）开关
    private val keyMarkdown = booleanPreferencesKey("markdown")
    private val keyLatex = booleanPreferencesKey("latex")
    private val keyMermaid = booleanPreferencesKey("mermaid")
    private val keyHtml = booleanPreferencesKey("html")
    // 代码块 HTML 富渲染门（≠ keyHtml 正文白名单）
    private val keyRichHtml = booleanPreferencesKey("rich_html")
    private val keyAutoScroll = booleanPreferencesKey("auto_scroll")
    private val keyHaptic = booleanPreferencesKey("haptic")
    private val keyNavButton = booleanPreferencesKey("nav_button")
    private val keyRestoreLastSession = booleanPreferencesKey("restore_last_session")
    private val keyUserAvatar = booleanPreferencesKey("user_avatar")
    // 显示消息气泡（用户+助手归一）
    private val keyMessageBubble = booleanPreferencesKey("message_bubble")
    private val keyAssistantHeader = stringPreferencesKey("assistant_header")
    private val keyDateTime = booleanPreferencesKey("date_time")
    private val keyTokenStats = booleanPreferencesKey("token_stats")
    private val keyFoldThinking = booleanPreferencesKey("fold_thinking")
    private val keyHttpBody = booleanPreferencesKey("http_body")

    // 偏好开关 SP 镜像：随 preferenceSettings 每次发射同步写入
    private val preferenceMirror = PreferenceMirror(context)

    // 启动指针 SP 镜像（三指针键由 SelectionDataStore 侧顺写，同一镜像文件）
    private val startupMirror = StartupMirror(context)

    // 读偏好开关，脏数据兜底回默认值；每次发射顺写镜像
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

    // 首帧同步快照（读 SP 镜像，非 suspend）：供聊天页重进首帧 initialValue
    fun preferenceSettingsSnapshot(): PreferenceSettings = preferenceMirror.snapshot()

    suspend fun setMarkdown(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyMarkdown] = enabled } }

    suspend fun setLatex(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyLatex] = enabled } }

    suspend fun setMermaid(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyMermaid] = enabled } }

    // 正文白名单 HTML 开关（≠ 代码块富渲染 setRichHtml）
    suspend fun setHtml(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyHtml] = enabled } }

    // 代码块 HTML 富渲染开关
    suspend fun setRichHtml(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyRichHtml] = enabled } }

    suspend fun setAutoScroll(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyAutoScroll] = enabled } }

    suspend fun setHaptic(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyHaptic] = enabled } }

    suspend fun setNavButton(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyNavButton] = enabled } }

    // 写入「启动时回到原会话」开关；顺写启动镜像
    suspend fun setRestoreLastSession(enabled: Boolean) {
        startupMirror.writeRestoreLastSession(enabled)
        context.settingsDataStore.edit { prefs -> prefs[keyRestoreLastSession] = enabled }
    }

    suspend fun setUserAvatar(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyUserAvatar] = enabled } }

    // 用户 + 助手消息气泡同开同关
    suspend fun setMessageBubble(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyMessageBubble] = enabled } }

    // 助手头像显示二选一（enum.name 落盘）
    suspend fun setAssistantHeader(display: AssistantHeaderDisplay) { context.settingsDataStore.edit { prefs -> prefs[keyAssistantHeader] = display.name } }

    suspend fun setDateTime(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyDateTime] = enabled } }

    suspend fun setTokenStats(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyTokenStats] = enabled } }

    suspend fun setFoldThinking(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyFoldThinking] = enabled } }

    suspend fun setHttpBody(enabled: Boolean) { context.settingsDataStore.edit { prefs -> prefs[keyHttpBody] = enabled } }
}
