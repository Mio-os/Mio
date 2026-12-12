package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.observability.FlowHandle
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowPorts
import java.util.Locale

/**
 * 单步模型请求与实时推流的双通道探针追踪器（`prompt -> llm` + `llm -> client` 思考/正文双端口）：
 * - 独立于 `RoundStreamApplier`，保持 Android O(delta) 热路径零退化；
 * - 思考流（`llm.thinking -> client.thinking`）与正文流（`llm.reply -> client.reply`）分轨闭合；
 * - 任何正常/取消/异常退出均经 [close] 幂等闭合全部在飞连线，绝不遗留僵尸活跃连线。
 */
internal class LlmStreamFlowTracker(
    private val flowHub: FlowTelemetryHub,
    private val sessionId: String,
    private val parentSessionId: String? = null,
    private val runId: String?,
    private val modelLabel: String,
    providerType: String,
    messageCount: Int,
    private val roundStartMs: Long,
) : AutoCloseable {

    private val llmFlow: FlowHandle = flowHub.begin(
        from = FlowModules.PROMPT,
        to = FlowModules.LLM,
        label = "请求 $modelLabel",
        sessionId = sessionId,
        parentSessionId = parentSessionId,
        runId = runId,
        fromPort = FlowPorts.BUS_OUT,
        toPort = FlowPorts.LLM_REQUEST,
        subTarget = providerType,
        count = messageCount.toLong(),
    )
    private var thinkingStreamFlow: FlowHandle? = null
    private var replyStreamFlow: FlowHandle? = null
    private var thinkingChars: Long = 0L
    private var replyChars: Long = 0L

    fun onEvent(event: ChatStreamEvent, stats: GenerationStatsCollector) {
        val elapsedSec = ((System.currentTimeMillis() - roundStartMs).coerceAtLeast(1L)) / 1000.0
        when (event) {
            is ChatStreamEvent.ThinkingDelta -> {
                thinkingChars += event.text.length
                val active = thinkingStreamFlow ?: flowHub.begin(
                    from = FlowModules.LLM,
                    to = FlowModules.CLIENT,
                    label = "正在推送思考流",
                    sessionId = sessionId,
                    parentSessionId = parentSessionId,
                    runId = runId,
                    fromPort = FlowPorts.LLM_THINKING,
                    toPort = FlowPorts.CLIENT_THINKING,
                    subTarget = "thinking_stream",
                ).also { thinkingStreamFlow = it }
                val approxTok = (thinkingChars / 3L).coerceAtLeast(1L)
                val tps = approxTok / elapsedSec
                val rateLabel = if (tps > 0.1) {
                    "推送思考 · ${String.format(Locale.US, "%.1f", tps)} tok/s"
                } else {
                    "正在推送思考流"
                }
                active.pulse(label = rateLabel, bytes = thinkingChars, count = approxTok)
            }
            is ChatStreamEvent.TextDelta -> {
                thinkingStreamFlow?.let {
                    it.finish(FlowPhase.OK, label = "思考流完成", bytes = thinkingChars)
                    thinkingStreamFlow = null
                }
                replyChars += event.text.length
                val active = replyStreamFlow ?: flowHub.begin(
                    from = FlowModules.LLM,
                    to = FlowModules.CLIENT,
                    label = "正在推送回复",
                    sessionId = sessionId,
                    parentSessionId = parentSessionId,
                    runId = runId,
                    fromPort = FlowPorts.LLM_REPLY,
                    toPort = FlowPorts.CLIENT_REPLY,
                    subTarget = "text_stream",
                ).also { replyStreamFlow = it }
                val approxTok = stats.usageLive().completionTokens.toLong()
                    .coerceAtLeast((replyChars / 3L).coerceAtLeast(1L))
                val tps = approxTok / elapsedSec
                val rateLabel = if (tps > 0.1) {
                    "推送回复 · ${String.format(Locale.US, "%.1f", tps)} tok/s"
                } else {
                    "正在推送回复"
                }
                active.pulse(label = rateLabel, bytes = replyChars, count = approxTok)
            }
            is ChatStreamEvent.ToolCallStart, is ChatStreamEvent.ToolCalls -> {
                thinkingStreamFlow?.let {
                    it.finish(FlowPhase.OK, label = "思考流完成", bytes = thinkingChars)
                    thinkingStreamFlow = null
                }
                replyStreamFlow?.let {
                    it.finish(FlowPhase.OK, label = "回复片段完成", bytes = replyChars)
                    replyStreamFlow = null
                }
            }
            else -> return
        }
    }

    fun finishOk(usage: TokenUsage?) {
        val totalTok = usage?.let { (it.promptTokens + it.completionTokens).toLong() }?.takeIf { it > 0L }
        llmFlow.finish(FlowPhase.OK, label = "推理完成 ($modelLabel)", bytes = thinkingChars + replyChars, count = totalTok)
        thinkingStreamFlow?.finish(FlowPhase.OK, label = "思考流完成", bytes = thinkingChars)
        replyStreamFlow?.finish(FlowPhase.OK, label = "本步流式推送完成", bytes = replyChars)
    }

    fun finishCancelled() {
        llmFlow.finish(FlowPhase.CANCELLED)
        thinkingStreamFlow?.finish(FlowPhase.CANCELLED)
        replyStreamFlow?.finish(FlowPhase.CANCELLED)
    }

    fun finishError(error: Throwable) {
        llmFlow.finish(FlowPhase.ERROR, detail = { error.message })
        thinkingStreamFlow?.finish(FlowPhase.ERROR, detail = { error.message })
        replyStreamFlow?.finish(FlowPhase.ERROR, detail = { error.message })
    }

    override fun close() {
        llmFlow.close()
        thinkingStreamFlow?.close()
        replyStreamFlow?.close()
    }
}
