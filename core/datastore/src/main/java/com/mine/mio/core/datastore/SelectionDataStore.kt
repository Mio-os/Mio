package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.mio.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 「当前选中」指针（模型 / 助手 / 会话）的 DataStore 读写，重启后恢复；供 SelectionStoreImpl 调用
class SelectionDataStore(
    private val store: DataStore<Preferences>,
    mirrors: SyncMirrorPrefs = NoOpSyncMirrorPrefs,
) {

    private val keyModelId = stringPreferencesKey("model_id")
    private val keyAssistantId = stringPreferencesKey("assistant_id")
    private val keySessionId = stringPreferencesKey("session_id")
    private val startupMirror = StartupMirror(mirrors)

    val modelId: Flow<String> = store.data.map { it[keyModelId] ?: "" }
    val assistantId: Flow<String> = store.data.map { it[keyAssistantId] ?: "" }
    val sessionId: Flow<String> = store.data.map { it[keySessionId] ?: "" }

    suspend fun setModelId(id: String) {
        startupMirror.writeModelId(id)
        store.edit { prefs -> prefs[keyModelId] = id }
    }

    suspend fun setAssistantId(id: String) {
        startupMirror.writeAssistantId(id)
        store.edit { prefs -> prefs[keyAssistantId] = id }
    }

    suspend fun setSessionId(id: String) {
        startupMirror.writeSessionId(id)
        store.edit { prefs -> prefs[keySessionId] = id }
    }

    suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
        startupMirror.writeAssistantAndSession(assistantId, sessionId)
        store.edit { prefs ->
            prefs[keyAssistantId] = assistantId
            prefs[keySessionId] = sessionId
        }
    }

    fun startupSnapshot(): StartupSnapshot = startupMirror.snapshot()

    fun syncStartupMirror(snapshot: StartupSnapshot) = startupMirror.writeAll(snapshot)
}
