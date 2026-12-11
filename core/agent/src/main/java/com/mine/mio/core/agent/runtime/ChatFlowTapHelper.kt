package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.observability.FlowHandle
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import java.util.Locale

/**
 * 单步模型请求与实时推流的双通道探针追踪器（`prompt -> llm` + `llm -> client`）：
 * - 独立于 `RoundStreamApplier`，保持 Android O(delta) 热路径零退化；
 * - 任何正常/取消/异常退出均经 [close] 幂等闭合双线，绝不遗留僵尸活跃连线。
 */
internal class LlmStreamFlowTracker(
    private val flowHub: FlowTelemetryHub,
    private val sessionId: String,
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
        runId = runId,
        subTarget = providerType,
        count = messageCount.toLong(),
    )
    private var clientStreamFlow: FlowHandle? = null
    private var streamedChars: Long = 0L

    fun onEvent(event: ChatStreamEvent, stats: GenerationStatsCollector) {
        val deltaLen = when (event) {
            is ChatStreamEvent.TextDelta -> event.text.length
            is ChatStreamEvent.ThinkingDelta -> event.text.length
            else -> return
        }
        streamedChars += deltaLen
        val activeClient = clientStreamFlow ?: flowHub.begin(
            from = FlowModules.LLM,
            to = FlowModules.CLIENT,
            label = "正在推送回复",
            sessionId = sessionId,
            runId = runId,
            subTarget = if (event is ChatStreamEvent.ThinkingDelta) "thinking_stream" else "text_stream",
        ).also { clientStreamFlow = it }
        val elapsedSec = ((System.currentTimeMillis() - roundStartMs).coerceAtLeast(1L)) / 1000.0
        val approxTok = stats.usageLive().completionTokens.toLong().coerceAtLeast((streamedChars / 3L).coerceAtLeast(1L))
        val tps = approxTok / elapsedSec
        val rateLabel = if (tps > 0.1) {
            "推送回复 · ${String.format(Locale.US, "%.1f", tps)} tok/s"
        } else {
            "正在推送回复"
        }
        activeClient.pulse(label = rateLabel, bytes = streamedChars, count = approxTok)
    }

    fun finishOk(usage: TokenUsage?) {
        val totalTok = usage?.let { (it.promptTokens + it.completionTokens).toLong() }?.takeIf { it > 0L }
        llmFlow.finish(FlowPhase.OK, label = "推理完成 ($modelLabel)", count = totalTok)
        clientStreamFlow?.finish(FlowPhase.OK, label = "本步流式推送完成", bytes = streamedChars)
    }

    fun finishCancelled() {
        llmFlow.finish(FlowPhase.CANCELLED)
        clientStreamFlow?.finish(FlowPhase.CANCELLED)
    }

    fun finishError(error: Throwable) {
        llmFlow.finish(FlowPhase.ERROR, detail = { error.message })
        clientStreamFlow?.finish(FlowPhase.ERROR, detail = { error.message })
    }

    override fun close() {
        llmFlow.close()
        clientStreamFlow?.close()
    }
}
