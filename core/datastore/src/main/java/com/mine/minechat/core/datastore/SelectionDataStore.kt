package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// name 决定落地文件：<filesDir>/datastore/selection.preferences_pb
private val Context.selectionDataStore: DataStore<Preferences> by preferencesDataStore(name = "selection")

// 「当前选中」指针（模型 / 助手 / 会话）的 DataStore 读写，重启后恢复；供 SelectionStoreImpl 调用
// 三指针每次落盘顺写 StartupMirror SP 镜像，供 ChatSelection 构造期同步预填
class SelectionDataStore(private val context: Context) {

    private val keyModelId = stringPreferencesKey("model_id")
    private val keyAssistantId = stringPreferencesKey("assistant_id")
    private val keySessionId = stringPreferencesKey("session_id")

    // 启动指针 SP 镜像（restoreLastSession 键由 SettingsDataStore 侧顺写，同一镜像文件）
    private val startupMirror = StartupMirror(context)

    val modelId: Flow<String> = context.selectionDataStore.data.map { it[keyModelId] ?: "" }
    val assistantId: Flow<String> = context.selectionDataStore.data.map { it[keyAssistantId] ?: "" }
    val sessionId: Flow<String> = context.selectionDataStore.data.map { it[keySessionId] ?: "" }

    suspend fun setModelId(id: String) {
        startupMirror.writeModelId(id)
        context.selectionDataStore.edit { prefs -> prefs[keyModelId] = id }
    }

    suspend fun setAssistantId(id: String) {
        startupMirror.writeAssistantId(id)
        context.selectionDataStore.edit { prefs -> prefs[keyAssistantId] = id }
    }

    suspend fun setSessionId(id: String) {
        startupMirror.writeSessionId(id)
        context.selectionDataStore.edit { prefs -> prefs[keySessionId] = id }
    }

    // 助手 + 会话指针一次写齐（镜像单次提交 + DataStore 单次 edit，无中间态）
    suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
        startupMirror.writeAssistantAndSession(assistantId, sessionId)
        context.selectionDataStore.edit { prefs ->
            prefs[keyAssistantId] = assistantId
            prefs[keySessionId] = sessionId
        }
    }

    // 首帧预填快照（同步读 SP 镜像，非 suspend）
    fun startupSnapshot(): StartupSnapshot = startupMirror.snapshot()

    // 权威回填镜像（BootstrapService 每次冷启动以 DataStore 读出值调用）
    fun syncStartupMirror(snapshot: StartupSnapshot) = startupMirror.writeAll(snapshot)
}