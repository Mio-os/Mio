package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.PreferenceSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

// 偏好开关域的 DataStore 读写（与 SettingsDataStore 共用同一 settings 文件），供 SettingsRepositoryImpl 调用
class PreferenceSettingsDataStore(
    private val store: DataStore<Preferences>,
    mirrors: SyncMirrorPrefs = NoOpSyncMirrorPrefs,
) {

    private val keyMarkdown = booleanPreferencesKey("markdown")
    private val keyLatex = booleanPreferencesKey("latex")
    private val keyMermaid = booleanPreferencesKey("mermaid")
    private val keyHtml = booleanPreferencesKey("html")
    private val keyAutoScroll = booleanPreferencesKey("auto_scroll")
    private val keyPinUserMessage = booleanPreferencesKey("pin_user_message")
    private val keyHaptic = booleanPreferencesKey("haptic")
    private val keyNavButton = booleanPreferencesKey("nav_button")
    private val keyRestoreLastSession = booleanPreferencesKey("restore_last_session")
    private val keyUserAvatar = booleanPreferencesKey("user_avatar")
    private val keyMessageBubble = booleanPreferencesKey("message_bubble")
    private val keyAssistantHeader = stringPreferencesKey("assistant_header")
    private val keyDateTime = booleanPreferencesKey("date_time")
    private val keyTokenStats = booleanPreferencesKey("token_stats")
    private val keyHttpBody = booleanPreferencesKey("http_body")
    private val keyLiveUpdateNotification = booleanPreferencesKey("live_update_notification")

    private val preferenceMirror = PreferenceMirror(mirrors)
    private val startupMirror = StartupMirror(mirrors)

    val preferenceSettings: Flow<PreferenceSettings> = store.data.map { prefs ->
        PreferenceSettings(
            markdown = prefs[keyMarkdown] ?: true,
            latex = prefs[keyLatex] ?: true,
            mermaid = prefs[keyMermaid] ?: false,
            html = prefs[keyHtml] ?: false,
            autoScroll = prefs[keyAutoScroll] ?: true,
            pinUserMessage = prefs[keyPinUserMessage] ?: false,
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
            httpBody = prefs[keyHttpBody] ?: false,
            liveUpdateNotification = prefs[keyLiveUpdateNotification] ?: true,
        )
    }.onEach { preferenceMirror.write(it) }

    fun preferenceSettingsSnapshot(): PreferenceSettings = preferenceMirror.snapshot()

    suspend fun setMarkdown(enabled: Boolean) { store.edit { prefs -> prefs[keyMarkdown] = enabled } }

    suspend fun setLatex(enabled: Boolean) { store.edit { prefs -> prefs[keyLatex] = enabled } }

    suspend fun setMermaid(enabled: Boolean) { store.edit { prefs -> prefs[keyMermaid] = enabled } }

    suspend fun setHtml(enabled: Boolean) { store.edit { prefs -> prefs[keyHtml] = enabled } }

    suspend fun setAutoScroll(enabled: Boolean) { store.edit { prefs -> prefs[keyAutoScroll] = enabled } }

    suspend fun setPinUserMessage(enabled: Boolean) { store.edit { prefs -> prefs[keyPinUserMessage] = enabled } }

    suspend fun setHaptic(enabled: Boolean) { store.edit { prefs -> prefs[keyHaptic] = enabled } }

    suspend fun setNavButton(enabled: Boolean) { store.edit { prefs -> prefs[keyNavButton] = enabled } }

    suspend fun setRestoreLastSession(enabled: Boolean) {
        startupMirror.writeRestoreLastSession(enabled)
        store.edit { prefs -> prefs[keyRestoreLastSession] = enabled }
    }

    suspend fun setUserAvatar(enabled: Boolean) { store.edit { prefs -> prefs[keyUserAvatar] = enabled } }

    suspend fun setMessageBubble(enabled: Boolean) { store.edit { prefs -> prefs[keyMessageBubble] = enabled } }

    suspend fun setAssistantHeader(display: AssistantHeaderDisplay) { store.edit { prefs -> prefs[keyAssistantHeader] = display.name } }

    suspend fun setDateTime(enabled: Boolean) { store.edit { prefs -> prefs[keyDateTime] = enabled } }

    suspend fun setTokenStats(enabled: Boolean) { store.edit { prefs -> prefs[keyTokenStats] = enabled } }

    suspend fun setHttpBody(enabled: Boolean) { store.edit { prefs -> prefs[keyHttpBody] = enabled } }

    suspend fun setLiveUpdateNotification(enabled: Boolean) {
        store.edit { prefs -> prefs[keyLiveUpdateNotification] = enabled }
    }
}
