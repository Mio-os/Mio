package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.AgentConfigBaseline
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow

// 会话仓库接口（实现在 data 模块）：管理归属于某助手的会话
interface SessionRepository {
    // 某助手的会话列表
    fun observeByAssistant(assistantId: String): Flow<List<ChatSession>>

    // 全部主会话（自动化任务「指定会话」锚选择器）
    fun observeMainSessions(): Flow<List<ChatSession>>

    // 某父会话名下的真子代理会话，子代理面板用（2026-11-09 面板分家：只列 SUBAGENT）
    fun observeChildren(parentSessionId: String): Flow<List<ChatSession>>

    // 沉淀会话列表（记忆页/后台中心消费）：parentSessionId 非空 = 会话域（源会话名下）；
    // 空 = 全局域（挂 builtin_system 名下）；助手域走 observeMemorySessionsOfAssistant。
    fun observeMemorySessions(parentSessionId: String?): Flow<List<ChatSession>>

    // 沉淀会话列表（助手域）：源会话属于该助手的 MEMORY 子会话并集。
    fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<ChatSession>>

    // 某助手名下全部会话 id（含子会话），删助手前收集附属存储清单用
    suspend fun sessionIdsOfAssistant(assistantId: String): List<String>

    // 全部主会话 id（Rounds 触发器冷启补评：逐会话查待整理轮次）
    suspend fun mainSessionIds(): List<String>

    suspend fun getById(id: String): ChatSession?

    // 订阅单个会话行（不存在或被删 = null）
    fun observeById(id: String): Flow<ChatSession?>

    // 某助手最近一条有真实消息的会话（删除回退口；无则 null）
    suspend fun latestWithMessages(assistantId: String): ChatSession?

    // 新增或更新（按 id 覆盖）
    suspend fun upsert(session: ChatSession)

    suspend fun createSession(session: ChatSession, initialize: (SessionConfig) -> SessionConfig): ChatSession {
        val config = initialize(session.config ?: SessionConfig())
        val created = session.copy(config = config)
        upsert(created)
        return created
    }

    /** 新会话的出生配置由独立来源提供，parentSessionId 仍负责谱系。 */
    suspend fun createWithBaseline(session: ChatSession, baseline: AgentConfigBaseline, origin: AgentConfigSource) {
        upsert(session.copy(config = baseline.values, modelId = baseline.values.chatModelId.ifBlank { null }))
    }

    // 就地改会话 config 快照（读-改-写一跳；会话不存在静默跳过；同值不落库）
    fun observesLocalInterventions(sessionId: String): Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false)

    suspend fun setLocalInterventions(sessionId: String, value: List<com.mine.minechat.core.model.RunIntervention>?) {
        error("此会话仓库未实现干预配置")
    }

    suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig)

    // 删会话（级联删其全部消息）
    suspend fun delete(id: String)

    // 批量删会话（级联删各自消息）
    suspend fun delete(ids: List<String>)

    // 置顶 / 取消置顶
    suspend fun setPinned(id: String, pinned: Boolean)

    // 批量置顶 / 取消置顶
    suspend fun setPinned(ids: List<String>, pinned: Boolean)

    // 重命名会话标题
    suspend fun rename(id: String, title: String)

    // 刷新「最后活跃时间」，用于会话列表排序
    suspend fun touch(id: String)

    // 孤儿扫除：删除出生锚已失效的子会话行
    suspend fun sweepOrphanChildren()

    // TTL 扫除：删除 updated_at 早于宽限线的派生会话（子代理/记忆沉淀），返回清扫数
    suspend fun sweepDerivedSessions(cutoff: Long): Int

    // 空行扫除：删除零消息的 MAIN 会话行（keep=保活 id，graceMs=宽限线）
    suspend fun sweepEmptySessions(keep: Collection<String> = emptyList(), graceMs: Long = 60_000)
}