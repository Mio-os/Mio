package com.mine.minechat.core.domain.task.agent

import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.TokenUsage
import kotlinx.coroutines.withContext

/**
 * 任务代理唯一运行时（方案 D1）：把一个 LLM 型任务跑完——单发（tools 空 + maxSteps=1，如压缩块）
 * 与带工具回环（如沉淀）共用同一体，退化形态显式合法（D2）。
 *
 * **薄约束（D1 防腐化硬门）**：本类只管「怎么跑」（流式 collect / 工具回环 / 步数闸 / usage 透出 /
 * 进度事件），「跑什么」（prompt / 工具集 / 模型 / 失败语义 / 产物落点）全在消费者的 Spec 与壳——
 * runner 内出现任何消费者名或业务特判 = 腐化信号。
 *
 * 红线（方案 §3.3，与压缩引擎三条同源）：
 *  1. 永不进 PromptBuilder / ST 管线——种子消息零加工零宏。
 *  2. 与主生成状态机隔离——独立 collect，只认 TextDelta / ToolCalls / Failed / Done，
 *     不共用 onDelta 与「生成中」态（ThinkingDelta 等事件一律忽略）。
 *  3. usage 必捞：Done 事件逐轮累积、多步求和（本底座对现有两回环的唯一行为修正——原实现均吞账）。
 *
 * 超时归编排层（压缩批级 `withTimeout` 先例；方案 §3.3 契约微调记 §6）：步数闸
 * [TaskAgentSpec.maxSteps] 是单代理的天然边界。
 *
 * 异常契约：**本类不吞任何异常**——流层抛出的 Throwable（含取消 / 超时）原样上抛，
 * 由消费者壳按各自失败语义裁定（压缩透传取消、沉淀吞成失败行——两现状各自平移）。
 */
class TaskAgentRunner(private val streams: ChatStreamRepository) {

    /** 跑一次任务代理。单发形态（tools 空）忽略一切 ToolCalls 事件（模型幻觉调用当没看见，压缩现状口径）。 */
    suspend fun run(spec: TaskAgentSpec): TaskAgentOutcome {
        val definitions = spec.tools.map { it.definition }
        val history = spec.seed.toMutableList()
        var usageTotal: TokenUsage? = null
        var step = 0
        while (step < spec.maxSteps) {
            step++
            spec.stats?.onRoundStart(System.currentTimeMillis())
            spec.onProgress?.invoke(TaskAgentProgress(step = step, toolName = null, resultText = null))
            // 每请求前的完整历史快照（T4：消费方可增量持久化子会话 transcript；顺序 = 发送顺序）
            spec.onHistory?.invoke(history.toList())
            val text = StringBuilder()
            var calls: List<ToolCall> = emptyList()
            var failure: String? = null
            var usage: TokenUsage? = null
            var roundHasDelta = false
            streams.stream(
                ChatStreamRequest(
                    messages = history,
                    modelId = spec.wireModelId,
                    provider = spec.provider,
                    tools = definitions,
                    extraBody = spec.extraBody,
                ),
            ).collect { event ->
                when (event) {
                    is ChatStreamEvent.TextDelta -> {
                        if (!roundHasDelta) { roundHasDelta = true; spec.stats?.onFirstToken(System.currentTimeMillis()) }
                        text.append(event.text)
                        spec.onTextDelta?.invoke(event.text)
                    }
                    is ChatStreamEvent.ThinkingDelta -> {
                        if (!roundHasDelta) { roundHasDelta = true; spec.stats?.onFirstToken(System.currentTimeMillis()) }
                        spec.onThinkingDelta?.invoke(event.text)
                    }
                    is ChatStreamEvent.ToolCalls -> if (definitions.isNotEmpty()) calls = event.calls
                    is ChatStreamEvent.Failed -> failure = event.message
                    is ChatStreamEvent.Done -> {
                        usage = event.usage
                        event.usage?.let { spec.stats?.onUsage(it) }
                    }
                    else -> Unit
                }
            }
            if (failure == null) spec.stats?.onRoundEnd(System.currentTimeMillis())
            usage?.let { usageTotal = accumulate(usageTotal, it) }
            failure?.let { return TaskAgentOutcome.Failed(it) }
            if (calls.isEmpty()) {
                return TaskAgentOutcome.Success(
                    TaskAgentResult(text = text.toString(), usage = usageTotal, steps = step),
                )
            }
            // assistant 回合（带 toolCalls）+ 各工具结果 role=tool 回填
            history += PromptMessage(role = "assistant", texts = listOf(text.toString()), toolCalls = calls)
            for (call in calls) {
                val tool = spec.tools.find { it.definition.name == call.name }
                // 工具起跑事件（名到、结果未回）：消费方可即显「执行中」行（子代理页 running 工具行，
                // 主聊天 ToolCallStart 同款语义的回环版）；结果字段 null 与步始/结果两态区分。
                spec.onProgress?.invoke(TaskAgentProgress(step = step, toolName = call.name, resultText = null))
                val toolStart = System.currentTimeMillis()
                // 派发身份透传（归属修正 2026-10-22）：消费者经 Spec 注入的上下文原样套在工具执行上，
                // 工具（如子代理派发）从协程上下文读到正确归属；null = 零包裹零开销（薄约束：runner 不解读内容）。
                val context = spec.toolContext
                val result = if (context == null) {
                    tool?.invoke(call.arguments)
                } else {
                    withContext(context) { tool?.invoke(call.arguments) }
                } ?: ToolResultContent("❌ 未知工具 ${call.name}。", isError = true)
                spec.stats?.onToolRun(System.currentTimeMillis() - toolStart)
                spec.onProgress?.invoke(
                    TaskAgentProgress(step = step, toolName = call.name, resultText = result.text),
                )
                history += PromptMessage(
                    role = "tool",
                    texts = listOf(result.text),
                    toolCallId = call.id,
                    toolName = call.name,
                )
            }
        }
        return TaskAgentOutcome.StepsExhausted(
            TaskAgentResult(text = "", usage = usageTotal, steps = step),
        )
    }

    /** 多步 usage 求和（首轮直接采用；全 null 保持 null——服务端不回就不硬造账）。 */
    private fun accumulate(total: TokenUsage?, add: TokenUsage): TokenUsage {
        if (total == null) return add
        return TokenUsage(
            promptTokens = total.promptTokens + add.promptTokens,
            cachedTokens = total.cachedTokens + add.cachedTokens,
            completionTokens = total.completionTokens + add.completionTokens,
        )
    }
}
