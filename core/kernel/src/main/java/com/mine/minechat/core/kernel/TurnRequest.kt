package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.model.ChatMessagePart

/**
 * 一次「会话任务」的**纯数据请求**（P7 引擎化：外部调用方只传数据，不传代码）。
 *
 * 与 [TurnJob]（闭包）的关系：`submit(TurnRequest)` 内部把本对象交给注入的
 * [TurnExecutor] 执行（执行管道在 feature/core 层装配）；内核只负责调度。
 *
 * 可序列化：`sessionId` + `input` + `source` + `modelOverride` 全部是基础类型。
 */
data class TurnRequest(
    val sessionId: String,
    val input: List<ChatMessagePart>,
    val source: RunSource = RunSource.USER,
    /** 子代理可覆盖模型；null = 用会话自己的模型。 */
    val modelOverride: String? = null,
)

/**
 * TurnRequest 的执行管道（P7）：由宿主在装配期注入内核。
 *
 * 实现负责：解析会话（session → assistant → model → config → tools → history）
 * → 落库 user 消息 → 生成 → 落库 assistant 消息 → 回报 messageId。
 * 内核只负责：排队 / 串行 / 取消 / observe / 持久化运行态。
 */
fun interface TurnExecutor {
    suspend fun execute(request: TurnRequest, listener: AgentLoopListener)
}
