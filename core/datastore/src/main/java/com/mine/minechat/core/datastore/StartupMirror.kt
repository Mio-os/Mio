package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.StartupSnapshot

/**
 * 启动指针四键的 SharedPreferences 镜像（2026-09-21 冷启动提速，模式同 [ThemeMirror]）：
 * 模型 / 助手 / 会话三指针（权威源 selection DataStore）+ restoreLastSession 开关
 * （权威源 settings DataStore）。
 *
 * 旧链路：冷启动首帧 ChatSelection 三指针全空 → 聊天页先摆「新聊天」懒播种态，
 * 等 BootstrapService 异步跑完（DataStore 双文件冷首读 + Room 播种 + 会话校验）才
 * restoreSession → 二次切换 + 全量渲染，用户感知 ~2s「加载」。MR 的同场景 ~0.5s，
 * 快在**首帧组合期就同步读 SP 定路由身份**（readStringPreference("lastConversationId")），
 * 内容随后流式补。本镜像即复刻该「先上屏、后纠偏」顺序：ChatSelection 构造期经
 * [snapshot] 同步读四键直接预填，BootstrapService 权威校验只做纠偏。
 *
 * 写入时机：① 各指针落盘处顺写（SelectionDataStore 三 set / SettingsDataStore 开关 set，
 * apply() 内存态立即可见）；② 每次冷启动 BootstrapService 以 DataStore 权威值整体回填
 * （覆盖升级后首启镜像空白与任何漂移）。镜像失效最坏 = 该次启动退回旧异步路径，无害。
 */
internal class StartupMirror(context: Context) {

    // SP 实例按文件进程内缓存：SelectionDataStore 与 SettingsDataStore 各持一个本类实例，
    // 底层同一 SP 对象，读写互见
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

    /**
     * 助手 + 会话两键**单次提交**（2026-09-25）：切助手原先分两次 `apply()` 写两键，
     * 崩在两次之间的窗口会让镜像呈现「新助手 + 旧会话」的错配组合（镜像领先权威源的窗口内被首帧读到）。
     */
    fun writeAssistantAndSession(assistantId: String, sessionId: String) {
        prefs.edit()
            .putString(KEY_ASSISTANT_ID, assistantId)
            .putString(KEY_SESSION_ID, sessionId)
            .apply()
    }

    fun writeRestoreLastSession(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RESTORE_LAST_SESSION, enabled).apply()
    }

    /** 权威回填（BootstrapService 每次冷启动调用）：单次提交整体覆盖四键。 */
    fun writeAll(snapshot: StartupSnapshot) {
        prefs.edit()
            .putString(KEY_MODEL_ID, snapshot.modelId)
            .putString(KEY_ASSISTANT_ID, snapshot.assistantId)
            .putString(KEY_SESSION_ID, snapshot.sessionId)
            .putBoolean(KEY_RESTORE_LAST_SESSION, snapshot.restoreLastSession)
            .apply()
    }

    /** 同步快照：镜像未写入（装机/升级后首启）回 [StartupSnapshot] 默认值，预填不生效等同旧行为。 */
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
