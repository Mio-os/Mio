package com.mine.mio.core.datastore

import com.mine.mio.core.model.StartupSnapshot

// 启动指针四键的同步镜像：模型/助手/会话三指针 + restoreLastSession 开关
internal class StartupMirror(private val prefs: SyncMirrorPrefs) {

    fun writeModelId(id: String) {
        prefs.edit(FILE_NAME) { putString(KEY_MODEL_ID, id) }
    }

    fun writeAssistantId(id: String) {
        prefs.edit(FILE_NAME) { putString(KEY_ASSISTANT_ID, id) }
    }

    fun writeSessionId(id: String) {
        prefs.edit(FILE_NAME) { putString(KEY_SESSION_ID, id) }
    }

    fun writeAssistantAndSession(assistantId: String, sessionId: String) {
        prefs.edit(FILE_NAME) {
            putString(KEY_ASSISTANT_ID, assistantId)
            putString(KEY_SESSION_ID, sessionId)
        }
    }

    fun writeRestoreLastSession(enabled: Boolean) {
        prefs.edit(FILE_NAME) { putBoolean(KEY_RESTORE_LAST_SESSION, enabled) }
    }

    fun writeAll(snapshot: StartupSnapshot) {
        prefs.edit(FILE_NAME) {
            putString(KEY_MODEL_ID, snapshot.modelId)
            putString(KEY_ASSISTANT_ID, snapshot.assistantId)
            putString(KEY_SESSION_ID, snapshot.sessionId)
            putBoolean(KEY_RESTORE_LAST_SESSION, snapshot.restoreLastSession)
        }
    }

    fun snapshot(): StartupSnapshot = StartupSnapshot(
        modelId = prefs.getString(FILE_NAME, KEY_MODEL_ID, "") ?: "",
        assistantId = prefs.getString(FILE_NAME, KEY_ASSISTANT_ID, "") ?: "",
        sessionId = prefs.getString(FILE_NAME, KEY_SESSION_ID, "") ?: "",
        restoreLastSession = prefs.getBoolean(FILE_NAME, KEY_RESTORE_LAST_SESSION, true),
    )

    private companion object {
        const val FILE_NAME = UI_STARTUP_MIRROR_FILE
        const val KEY_MODEL_ID = "model_id"
        const val KEY_ASSISTANT_ID = "assistant_id"
        const val KEY_SESSION_ID = "session_id"
        const val KEY_RESTORE_LAST_SESSION = "restore_last_session"
    }
}
