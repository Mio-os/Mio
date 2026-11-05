package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.StartupSnapshot

// 启动指针四键的 SP 镜像：模型/助手/会话三指针（权威源 selection DataStore）+ restoreLastSession 开关（权威源 settings DataStore）
// 供 ChatSelection 构造期同步读做首帧预填；BootstrapService 每次冷启动以 DataStore 权威值整体回填
internal class StartupMirror(context: Context) {

    // SP 实例按文件进程内缓存，多实例底层同一 SP 对象，读写互见
    private val prefs: SharedPreferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun writeModelId(id: String) {
        prefs.edit().putString(KEY_MODEL_ID, id).apply()
    }

    fun writeAssistantId(id: String) {
        prefs.edit().putString(KEY_ASSISTANT_ID, id).apply()
    }

    fun writeSessionId(id: String) {
        prefs.edit().putString(KEY_SESSION_ID, id).apply()
    }

    // 助手 + 会话两键单次提交，避免错配中间态
    fun writeAssistantAndSession(assistantId: String, sessionId: String) {
        prefs.edit()
            .putString(KEY_ASSISTANT_ID, assistantId)
            .putString(KEY_SESSION_ID, sessionId)
            .apply()
    }

    fun writeRestoreLastSession(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RESTORE_LAST_SESSION, enabled).apply()
    }

    // 权威回填（BootstrapService 每次冷启动调用）：单次提交整体覆盖四键
    fun writeAll(snapshot: StartupSnapshot) {
        prefs.edit()
            .putString(KEY_MODEL_ID, snapshot.modelId)
            .putString(KEY_ASSISTANT_ID, snapshot.assistantId)
            .putString(KEY_SESSION_ID, snapshot.sessionId)
            .putBoolean(KEY_RESTORE_LAST_SESSION, snapshot.restoreLastSession)
            .apply()
    }

    // 同步快照：镜像未写入时回默认值，预填不生效
    fun snapshot(): StartupSnapshot = StartupSnapshot(
        modelId = prefs.getString(KEY_MODEL_ID, "") ?: "",
        assistantId = prefs.getString(KEY_ASSISTANT_ID, "") ?: "",
        sessionId = prefs.getString(KEY_SESSION_ID, "") ?: "",
        restoreLastSession = prefs.getBoolean(KEY_RESTORE_LAST_SESSION, true),
    )

    private companion object {
        const val FILE_NAME = "startup_mirror"
        const val KEY_MODEL_ID = "model_id"
        const val KEY_ASSISTANT_ID = "assistant_id"
        const val KEY_SESSION_ID = "session_id"
        const val KEY_RESTORE_LAST_SESSION = "restore_last_session"
    }
}
