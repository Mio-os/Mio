package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow

// 「当前选中」持久化接口（实现在 data 模块）：模型 / 助手 / 会话指针跨重启恢复
interface SelectionStore {
    val modelId: Flow<String>
    val assistantId: Flow<String>
    val sessionId: Flow<String>

    suspend fun setModelId(id: String)
    suspend fun setAssistantId(id: String)
    suspend fun setSessionId(id: String)

    // 助手 + 会话指针一次落盘，供切助手用
    suspend fun setAssistantAndSession(assistantId: String, sessionId: String)

    // 首帧预填快照（同步读 SP 镜像，非 suspend）
    fun startupSnapshot(): StartupSnapshot

    // 权威回填镜像（每次冷启动以 DataStore 读出值整体覆盖）
    fun syncStartupMirror(snapshot: StartupSnapshot)
}