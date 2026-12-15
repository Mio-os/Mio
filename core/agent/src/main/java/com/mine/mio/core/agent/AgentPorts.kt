package com.mine.mio.core.agent

import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall

// 一次运行的身份（会话 / 助手 / 请求用模型名 / 运行 ID）。
data class AgentSessionInfo(
    val sessionId: String,
    val assistantId: String,
    val modelWireId: String,
    val runId: String? = null,
)

// 回合终局（与事件 turn/end 的 reason 一一对应）。
enum class AgentStatus { COMPLETED, ABORTED, FAILED }

data class AgentRunResult(
    val status: AgentStatus,
    val steps: Int,
    val messageId: String? = null,
)

// 一步的结果：模型产出的正文 + 工具调用 + 用量。
data class AgentStepResult(
    val text: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val usage: TokenUsage? = null,
    // 该步显式收口（工具层判定）；true 时不再等模型自然停。
    val concludesTurn: Boolean = false,
    // 原样回传的 assistant 消息（含协议专有块）；Claude 工具回环必须原样回传，那类端口要自己给。
    val assistant: PromptMessage? = null,
    // 端口改写后的新消息表（如溢出恢复）；非 null 时循环用它替换当前 messages。
    val rewritten: List<PromptMessage>? = null,
)

// 单次工具调用结果（事件 tool/result 的载荷来源）。
data class AgentToolOutcome(
    val callId: String,
    val isError: Boolean,
    val text: String,
    val requiredReceiptId: String? = null,
)

// 一次工具批次的执行结果：回填消息 + 结果字符量 + 逐调用结果。
data class AgentToolsResult(
    val messages: List<PromptMessage>,
    val resultChars: Int,
    val outcomes: List<AgentToolOutcome> = emptyList(),
)

// 循环对外部世界的全部依赖：循环只做时序，具体能力（prompt 组装/网络/工具/落库）由实现方注入。
// 纪律：实现方不要在 request 里自己发事件（事件由循环统一落）。
interface AgentPorts<I> {

    // 组装本步请求（ST 管线 / 压缩都在这层）。
    // 调用契约：step=0 首拼；step>0 时若 prefixRevision() 返回非 null 且未变化，循环冻结复用首拼前缀
    // （保 KV 缓存不击穿），仅当配置版本变化或 prefixRevision() 返回 null 时重拼前缀。
    // 唯一例外：本 RUN 被轮间瘦身/溢出恢复改写过消息表后循环冻结重拼、不再调用（AgentLoop.prefixFrozen）。
    suspend fun assemble(step: Int, input: I): List<PromptMessage>

    // 前缀配置版本号指纹（KV 静态前缀锁定）：返回非 null 时单回合内默认冻结第 0 步前缀，
    // 仅当指纹变化（如预设/角色卡/世界书/正则/模型/会话配置被修改）时才重拼前缀；
    // 返回 null 表示无版本指纹，保持每步重拼。
    suspend fun prefixRevision(): Any? = null

    // 发一次模型请求并消费流。溢出重试时，保留末尾 keepTailMessages 条尚待模型读取的输入。
    suspend fun request(step: Int, messages: List<PromptMessage>, keepTailMessages: Int = 0): AgentStepResult

    // 接收循环层已完成评估的 request 钩子裁决（含 Modify 覆写），避免端口层重复触发 onRequest。
    suspend fun request(
        step: Int,
        messages: List<PromptMessage>,
        keepTailMessages: Int,
        requestGate: com.mine.mio.core.domain.tool.RequestGateOutcome?,
    ): AgentStepResult = request(step, messages, keepTailMessages)

    // 达到显式可选 maxSteps 上限时的软着陆汇总请求：撤掉工具定义，仅让模型用纯文字汇报进度与待办。
    suspend fun requestFinalSummary(step: Int, messages: List<PromptMessage>): AgentStepResult =
        request(step, messages, 0, null)

    // 执行本步的工具调用；返回回填消息 + 逐调用结果。
    suspend fun executeTools(step: Int, calls: List<ToolCall>): AgentToolsResult

    // 工具回填后、下一步请求前的整体改写钩子（压缩/清旧用；默认恒等）。
    suspend fun beforeNextStep(step: Int, messages: List<PromptMessage>): List<PromptMessage> = messages

    // 回合收口（落库/通知由实现方做）；只对 COMPLETED 调用。
    suspend fun finish(result: AgentRunResult)

    // 分段收尾：因立即插话就地结束，半截内容作为一条完整回答落库；实现方据此不发完成通知。
    suspend fun finishSegment(result: AgentRunResult) = finish(result)

    // 支持回执切段的端口提供当前段归属；队列只领取匹配的回执前缀。
    fun receiptContext(steer: PendingInput?): com.mine.mio.core.model.RunContext? = null

    // 落步边界输入并切换回复锚。返回 false 时保留待发，交给轮末驱动。
    suspend fun onStepInputs(inputs: List<PendingInput>): Boolean = false
}
