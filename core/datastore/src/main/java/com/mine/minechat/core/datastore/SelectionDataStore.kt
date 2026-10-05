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

/**
 * 「当前选中」的 DataStore 底层读写（模型 / 助手 / 会话指针），重启后恢复。
 * 会话指针（session_id，空串 = 无）供启动恢复「回到退出前会话」消费（受设置开关门控，2026-09-21）；
 * 不直接暴露给 app，只经 SelectionStoreImpl 调用。
 *
 * 三指针每次落盘顺写 [StartupMirror] SP 镜像（2026-09-21 冷启动提速）：镜像供
 * ChatSelection 构造期同步读做首帧预填，DataStore 仍是唯一权威源（见 StartupMirror KDoc）。
 */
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

    /**
     * 助手 + 会话指针**一次写齐**（2026-09-25）：镜像单次提交 + DataStore 单次 `edit{}` 写双键
     * ⇒ 两侧**双双原子**，不存在「助手键已写、会话键未写」的中间态（上游接口 KDoc 有完整取舍说明）。
     */
    suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
        startupMirror.writeAssistantAndSession(assistantId, sessionId)
        context.selectionDataStore.edit { prefs ->
            prefs[keyAssistantId] = assistantId
            prefs[keySessionId] = sessionId
        }
    }

    /** 首帧预填快照（同步读 SP 镜像，非 suspend）：镜像空白回默认值，预填不生效等同旧行为。 */
    fun startupSnapshot(): StartupSnapshot = startupMirror.snapshot()

    /** 权威回填镜像（BootstrapService 每次冷启动以 DataStore 读出值调用，覆盖升级首启空白/漂移）。 */
    fun syncStartupMirror(snapshot: StartupSnapshot) = startupMirror.writeAll(snapshot)
}