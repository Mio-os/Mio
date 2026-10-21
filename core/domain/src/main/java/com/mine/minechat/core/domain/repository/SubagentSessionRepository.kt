package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentSession
import kotlinx.coroutines.flow.Flow

/**
 * 子代理会话仓库（工具异步 T4；实现在 core:subagent 的独立桶 subagent.db）。
 * 依据 = 父聊天会话；锚 = 子代理会话 id；生命周期 = 持久（父会话删除级联、进程死启动对账改 INTERRUPTED）。
 */
interface SubagentSessionRepository {

    suspend fun create(session: SubagentSession)

    suspend fun update(session: SubagentSession)

    suspend fun getById(id: String): SubagentSession?

    /** 按父会话列出子代理会话（新→旧）。 */
    fun observeByParent(parentSessionId: String): Flow<List<SubagentSession>>

    /** 追加消息（按传入顺序，seq 由调用方递增）。 */
    suspend fun appendMessages(messages: List<SubagentMessage>)

    /** 按 seq 升序取全量消息（续聊重建历史用）。 */
    suspend fun getMessages(subagentId: String): List<SubagentMessage>

    /** 只读查看页实时观察消息流（运行中逐步刷新）。 */
    fun observeMessages(subagentId: String): Flow<List<SubagentMessage>>

    /** 父会话删除时级联清理。 */
    suspend fun deleteByParent(parentSessionId: String)

    /** 启动对账：上次进程死亡时仍在 RUNNING 的子代理会话 → INTERRUPTED。 */
    suspend fun markRunningAsInterrupted()

    /** 每父会话保留帽：只留最新 [keep] 条（日志型清理）。 */
    suspend fun prune(parentSessionId: String, keep: Int)
}
