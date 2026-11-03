package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow

/**
 * 会话仓库（仅定义接口，实现在 data 模块）。会话归属于某个助手。
 */
interface SessionRepository {
    /** 某助手的会话列表。 */
    fun observeByAssistant(assistantId: String): Flow<List<ChatSession>>

    /** 子代理面板：某父会话名下的子代理会话。 */
    fun observeChildren(parentSessionId: String): Flow<List<ChatSession>>

    /**
     * 某助手名下全部会话 id（含 SUBAGENT 子会话；无 = 空表）。
     * 用途 = **删助手前收集**：助手行一删，session 行随 FK 级联消失，删后无法再枚举——
     * 会话级附属存储（memory / schedule / todo，独立桶与文件）只能靠删前拿到的这份清单逐会话清理。
     */
    suspend fun sessionIdsOfAssistant(assistantId: String): List<String>

    suspend fun getById(id: String): ChatSession?

    /** 订阅单个会话行（重命名 / 置顶等行内变化随库热更新；会话不存在或被删 = null） */
    fun observeById(id: String): Flow<ChatSession?>

    /** 新增或更新（按 id 覆盖；新建时保留传入的 assistantId/modelId） */
    suspend fun upsert(session: ChatSession)

    /**
     * 就地改会话 config 快照（#47 分流写的**会话侧唯一写口**：读-改-写一跳，保 createdAt/其余列原样）。
     * [transform] 收原 config（null = 新聊天未落库 / 坏 JSON 哨兵，回退定型由调用方定——
     * 常规 = `SessionConfig.of(助手当前值)`）；会话不存在 = 静默跳过（删除竞态不炸）。
     * **transform 原样返回（同值）= 零变化 ⇒ 不落库**（幂等：高频同值回调不产生无效写与 Flow 重发）。
     * ⚠ 判据只能比本次传入的 config：调用方要判「值没变」必须用 transform 里的 `c`，
     * 不得拿助手出厂值当对照。
     */
    suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig)

    /** 删会话级联删其全部消息（Room FK CASCADE） */
    suspend fun delete(id: String)

    /** 批量删会话（级联删各自消息） */
    suspend fun delete(ids: List<String>)

    /** 置顶 / 取消置顶 */
    suspend fun setPinned(id: String, pinned: Boolean)

    /** 批量置顶 / 取消置顶 */
    suspend fun setPinned(ids: List<String>, pinned: Boolean)

    /** 重命名会话标题 */
    suspend fun rename(id: String, title: String)

    /** 刷新「最后活跃时间」（收发消息后调用，用于会话列表排序） */
    suspend fun touch(id: String)

    /**
     * 孤儿扫除（v36 行随消息存亡）：出生锚已指向不存在消息的子会话行整行删除。
     * 三个时机统一走这里：删消息后 / resetAfter 后（消息仓储触发）、启动对账（Bootstrap）。
     */
    suspend fun sweepOrphanChildren()

    /**
     * P9 空行扫除：零消息的 MAIN 会话行整行删除（急建「新聊天」被放弃的尸体；启动时清一次）。
     * [keep] = 保活 id（当前选中）；[graceMs] = 宽限线（创建早于 now-grace 才扫，防误伤刚建的行）。
     */
    suspend fun sweepEmptySessions(keep: Collection<String> = emptyList(), graceMs: Long = 60_000)
}