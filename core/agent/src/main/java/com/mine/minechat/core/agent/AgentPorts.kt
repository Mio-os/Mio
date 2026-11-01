package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.ToolCall

/** 一次运行的身份（会话 / 助手 / 请求用模型名）。 */
data class AgentSessionInfo(
    val sessionId: String,
    val assistantId: String,
    val modelWireId: String,
)

/** 回合终局（与事件 `turn/end` 的 reason 一一对应）。 */
enum class AgentStatus { COMPLETED, ABORTED, FAILED }

data class AgentRunResult(
    val status: AgentStatus,
    val steps: Int,
    val messageId: String? = null,
)

/** 一步的结果：模型产出的正文 + 工具调用 + 用量。 */
data class AgentStepResult(
    val text: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val usage: TokenUsage? = null,
    /** 该步显式收口（工具层判定，如 `concludesTurn`）；true 时不再等模型自然停。 */
    val concludesTurn: Boolean = false,
    /**
     * 原样回传的 assistant 消息（含 nativeBlocks / blockOrder 等协议专有块）。
     * 为 null 时循环按「正文 + toolCalls」合成一条——**Claude 工具回环必须原样回传**，那类端口要自己给。
     */
    val assistant: PromptMessage? = null,
    /**
     * 请求被端口改写后的新消息表（如上下文溢出的恢复重试）；
     * 非 null 时循环用它替换当前 messages，保证下一步看到的是改写过的那份。
     */
    val rewritten: List<PromptMessage>? = null,
)

/** 单次工具调用结果（事件 `tool/result` 的载荷来源）。 */
data class AgentToolOutcome(
    val callId: String,
    val isError: Boolean,
    val text: String,
)

/** 一次工具批次的执行结果：要回填的消息 + 结果字符量 + 逐调用结果（供落事件）。 */
data class AgentToolsResult(
    val messages: List<PromptMessage>,
    val resultChars: Int,
    val outcomes: List<AgentToolOutcome> = emptyList(),
)

/**
 * 循环对外部世界的**全部**依赖（M1：循环只做时序，具体能力由实现方注入）。
 *
 * 这样切分的目的：`AgentLoop` 变成纯 JVM 状态机——不碰网络/数据库/Android，可完整单测；
 * 生产侧（`feature:chat`）实现这五个方法即可复用既有生成管线。
 *
 * 纪律：实现方**不要**在 [request] 里自己发事件（事件由循环统一落），否则重放会出现重复步。
 */
interface AgentPorts<I> {

    /** 组装本步请求（ST 管线 / 压缩都在这层；循环不关心 prompt 长什么样，也不关心输入是什么形态）。 */
    suspend fun assemble(step: Int, input: I): List<PromptMessage>

    /** 发一次模型请求并消费流；返回正文 + 工具调用 + 用量。 */
    suspend fun request(step: Int, messages: List<PromptMessage>): AgentStepResult

    /** 执行本步的工具调用；返回回填消息 + 逐调用结果。 */
    suspend fun executeTools(step: Int, calls: List<ToolCall>): AgentToolsResult

    /**
     * 工具回填后、下一步请求前的**整体改写**钩子（默认恒等）。
     *
     * 为什么需要它：压缩 / 清旧改的是「整张消息表」，不是「追加一条」——`executeTools` 只能追加，
     * 把它塞进那里等于让端口越权改循环持有的状态。挂在这里，语义干净：进 = 上一步结束，出 = 下一步请求。
     */
    suspend fun beforeNextStep(step: Int, messages: List<PromptMessage>): List<PromptMessage> = messages

    /**
     * 步边界**领取**到插话（steer）时上报本批（三处领取点：回合开局预领 / 每步步边界 / 收口前重读）。
     *
     * 为什么挂在领取时刻（DSH 同构：steer 在此成为 user/message、历史的一部分）：
     * 早于此写 = 撤回会留幽灵行；晚于此 = 请求已发、只能回头补。实现方落库失败自行吞掉，
     * **不得**让插话落库失败打断生成。默认空实现 = 不关心的实现方零改动。
     */
    suspend fun onSteerClaimed(steers: List<PromptMessage>) {}

    /** 回合收口（落库/通知由实现方做）；只对 COMPLETED 调用，失败/中断由实现方自行收尾。 */
    suspend fun finish(result: AgentRunResult)
}