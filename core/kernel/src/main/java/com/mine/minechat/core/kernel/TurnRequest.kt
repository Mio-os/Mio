package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart

/**
 * 一次「会话任务」的**纯数据请求**（P7 收官：内核只收数据、只执行数据——闭包 TurnJob 已退役）。
 *
 * sealed 家族——每条 turn 一种数据形状，executor 按种类分派：
 * - [Send]：发送一轮。UI 主路径（用户行已预落库 + 提示词历史预解析）与程序化/外部（执行器全权）共用；
 * - [Regenerate]：消息重生成（助手目标 = 同组新版本原位替换；用户目标 = 删本版本分支下游重答）；
 * - [Subagent]：子代理回合（[SessionTurnRequest] 回调包随请求**透传**——内核只存储不执行）。
 *
 * 可序列化口径：Send / Regenerate 全是基础类型 + 模型消息（AppFunctions / 落盘重放的地基）；
 * Subagent 携带进程内回调，只走进程内提交。
 */
sealed interface TurnRequest {
    val sessionId: String
    val source: RunSource

    /** UI 气泡锚（内核在飞态据此关联 [KernelLive.replyId]）；Subagent 无锚 = null。 */
    val replyId: String?
        get() = null

    data class Send(
        override val sessionId: String,
        val input: List<ChatMessagePart>,
        override val source: RunSource = RunSource.USER,
        /** 子代理可覆盖模型；null = 用会话自己的模型。 */
        val modelOverride: String? = null,
        /** UI 乐观气泡锚（UI 预生成并已登记在飞态）；null = 执行器自生成。 */
        override val replyId: String? = null,
        /** UI 主路径 ⑨ 已落库的用户行 id（提交前完成）；null = 执行器负责落用户行。 */
        val persistedUserId: String? = null,
        /** UI 主路径预解析的提示词历史（⑧ 压缩 + 分页回补后的链）；null = 执行器自解析。 */
        val promptHistory: List<ChatMessage>? = null,
        /** 点击时刻快照的助手 id（防中途切换后执行器解析错助手）；null = 从会话行解析。 */
        val assistantId: String? = null,
    ) : TurnRequest

    data class Regenerate(
        override val sessionId: String,
        val targetMessageId: String,
        override val source: RunSource = RunSource.USER,
        /** 新版本行 id（UI 预生成并已登记在飞态）。 */
        override val replyId: String = "",
        /** 点击时刻快照的助手 id。 */
        val assistantId: String = "",
        /** 目标行之前的历史前缀（UI 预算：分页回补 + 截到目标行）。 */
        val promptHistory: List<ChatMessage> = emptyList(),
    ) : TurnRequest

    data class Subagent(
        override val sessionId: String,
        val spec: SessionTurnRequest,
    ) : TurnRequest {
        override val source: RunSource get() = RunSource.SUBAGENT
    }
}

/**
 * TurnRequest 的执行管道（宿主装配期注入内核）。内核只排队/串行/取消/记账；
 * 解析会话→（按需）落用户行→生成→落库→回报 messageId 全在实现里。
 */
fun interface TurnExecutor {
    suspend fun execute(request: TurnRequest, listener: AgentLoopListener)
}
