package com.mine.mio.core.agent.runtime

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.LivePartBuffer
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PartDelta
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

// 一轮流式事件应用器：以 LivePartBuffer（StringBuilder）作热路径唯一缓冲，
// ThinkingDelta / TextDelta 严格 O(delta) 追加并直发 onPartDeltas，彻底消灭逐 token 全串拷贝；
// 结构边界（工具调用/搜索/轮结束/中断）通过 flushToParts() 原子回填共享 parts 表供落库与检查点使用。
internal class RoundStreamApplier(
    private val parts: MutableList<ChatMessagePart>,
    private val stats: GenerationStatsCollector,
    private val onDelta: (List<ChatMessagePart>) -> Unit,
    private val streamListener: AgentLoopListener,
    private val onContent: () -> Unit,
    private val geminiGrounding: Boolean = false,
    private val originProtocol: ProviderType? = null,
    private val originProviderId: String = "",
    private val originModelId: String = "",
) {
    val texts = mutableListOf<String>()
    val thinking = StringBuilder()
    val toolCalls = mutableListOf<ToolCall>()
    val nativeBlocks = mutableListOf<NativeBlock>()
    var blockOrder: List<BlockKind> = emptyList()
    var usage: TokenUsage? = null
        private set

    private val buffer = LivePartBuffer(parts)
    private var searchPlaceholder: Int? = null
    private val groundedText = StringBuilder()
    private var lastGroundingEmitMs: Long = 0L
    private var lastLiveStatsEmitMs: Long = 0L
    private val hasExternalDeltaObserver = onDelta !== NoopPartsDelta

    fun apply(event: ChatStreamEvent) {
        when (event) {
            is ChatStreamEvent.ThinkingDelta -> {
                onContent()
                val now = System.currentTimeMillis()
                thinking.append(event.text)
                val op = buffer.appendThinking(event.text, now)
                emitIncremental(listOf(op))
                stats.onStreamDelta()
                streamListener.onThinkingDelta(event.text)
                emitLiveStatsThrottled(now)
            }
            is ChatStreamEvent.TextDelta -> {
                onContent()
                val now = System.currentTimeMillis()
                if (geminiGrounding) {
                    groundedText.append(event.text)
                    val first = searchPlaceholder == null
                    if (first || now - lastGroundingEmitMs >= 50L) {
                        lastGroundingEmitMs = now
                        val ops = updateGeminiRunningIncremental(now)
                        emitIncremental(ops)
                    }
                } else {
                    texts.add(event.text)
                    val ops = buffer.appendText(event.text, now)
                    streamListener.onTextDelta(event.text)
                    emitIncremental(ops)
                }
                stats.onStreamDelta()
                emitLiveStatsThrottled(now)
            }
            is ChatStreamEvent.ToolCallStart -> {
                onContent()
                flushToParts()
                closeOpenThinking(parts)
                parts.add(ChatMessagePart.Tool(event.name, running = true))
                buffer.reset(parts)
                emitSnapshot()
                streamListener.onToolCallStart(event.name, "")
            }
            is ChatStreamEvent.ToolCalls -> {
                onContent()
                flushToParts()
                toolCalls.addAll(event.calls)
                bindToolCalls(parts, event.calls)
                buffer.reset(parts)
                emitSnapshot()
            }
            is ChatStreamEvent.NativeBlockReceived -> {
                flushToParts()
                nativeBlocks.add(event.block)
                attachThinkingSignature(parts, event.block)
                buffer.reset(parts)
            }
            is ChatStreamEvent.SearchReport -> {
                onContent()
                flushToParts()
                closeOpenThinking(parts)
                if (geminiGrounding) {
                    updateGeminiReport(event.report)
                    buffer.reset(parts)
                    emitSnapshot()
                    return
                }
                val part = ChatMessagePart.WebSearch(event.report)
                val prior = searchPlaceholder
                if (prior != null) {
                    if (event.report.running) return
                    parts.removeAt(prior)
                    searchPlaceholder = null
                } else if (event.report.running) {
                    searchPlaceholder = parts.size
                }
                parts.add(part)
                buffer.reset(parts)
                emitSnapshot()
            }
            is ChatStreamEvent.ContentOrder -> blockOrder = event.kinds
            is ChatStreamEvent.Done -> {
                flushToParts()
                appendNativeStatesToParts()
                usage = event.usage
                event.usage?.let { stats.onUsage(it) }
                emitLiveStats(stats, streamListener)
            }
            is ChatStreamEvent.Failed -> {
                flushToParts()
                throw LlmRetryPolicy.LlmRequestFailed(
                    statusCode = event.statusCode,
                    retryAfterMs = event.retryAfterMs,
                    message = "生成失败：${event.message}",
                    shouldRetry = event.shouldRetry,
                    errorBody = event.errorBody,
                )
            }
        }
    }

    /** Syncs StringBuilder slots back to the shared [parts] list (called at round end, error, or cancellation). */
    fun flushToParts() {
        buffer.syncTo(parts)
    }

    private fun appendNativeStatesToParts() {
        if (nativeBlocks.isEmpty()) return
        val orderStrings = blockOrder.takeIf { it.isNotEmpty() }?.map { it.name }
        var orderAttached = false
        for (block in nativeBlocks) {
            val proto = (originProtocol ?: block.protocol).name
            val isAnchor = block.payload["kind"]?.jsonPrimitive?.contentOrNull == "server_state_anchor"
            val attachedOrder = if (!isAnchor && !orderAttached) {
                orderAttached = true
                orderStrings
            } else {
                null
            }
            parts.add(
                ChatMessagePart.NativeState(
                    protocol = proto,
                    originProviderId = originProviderId,
                    originModelId = originModelId,
                    payload = block.payload,
                    blockOrder = attachedOrder,
                ),
            )
        }
        buffer.reset(parts)
    }

    private fun emitLiveStatsThrottled(nowMs: Long) {
        if (lastLiveStatsEmitMs == 0L || nowMs - lastLiveStatsEmitMs >= LIVE_STATS_THROTTLE_MS) {
            lastLiveStatsEmitMs = nowMs
            emitLiveStats(stats, streamListener, nowMs)
        }
    }

    private fun emitIncremental(ops: List<PartDelta>) {
        if (ops.isEmpty()) return
        if (hasExternalDeltaObserver) {
            onDelta(buffer.snapshot())
        }
        if (streamListener.supportsPartDeltas) {
            streamListener.onPartDeltas(ops)
        } else {
            streamListener.onPartsSnapshot(buffer.snapshot())
        }
    }

    private fun emitSnapshot() {
        val snap = buffer.snapshot()
        if (hasExternalDeltaObserver) onDelta(snap)
        streamListener.onPartsSnapshot(snap)
    }

    private fun updateGeminiRunningIncremental(nowMs: Long): List<PartDelta> {
        val ops = ArrayList<PartDelta>(2)
        val report = NativeSearchReport(NativeWebSearch.GEMINI, used = false, running = true, answer = groundedText.toString())
        val part = ChatMessagePart.WebSearch(report)
        val existing = searchPlaceholder
        if (existing == null) {
            buffer.closeOpenThinking(nowMs)?.let(ops::add)
            searchPlaceholder = buffer.size
            ops.add(buffer.appendPart(part))
        } else {
            buffer.replacePart(existing, part)?.let(ops::add)
        }
        return ops
    }

    private fun updateGeminiReport(report: NativeSearchReport) {
        if (!report.running && !report.used && report.error == null) {
            val idx = searchPlaceholder
            searchPlaceholder = null
            if (idx != null && idx < parts.size) parts.removeAt(idx)
            val text = groundedText.toString()
            if (text.isNotBlank()) {
                texts.add(text)
                if (idx != null && idx < parts.size) {
                    parts.add(idx, ChatMessagePart.Text(text))
                } else {
                    parts.add(ChatMessagePart.Text(text))
                }
                streamListener.onTextDelta(text)
            }
            if (toolCalls.isEmpty() && parts.none { it is ChatMessagePart.WebSearch && it.report.used }) {
                parts.add(ChatMessagePart.WebSearch(report))
            }
            return
        }
        val index = searchPlaceholder ?: parts.size.also { searchPlaceholder = it }
        val part = ChatMessagePart.WebSearch(report.copy(answer = groundedText.toString()))
        if (index == parts.size) {
            closeOpenThinking(parts)
            parts.add(part)
        } else {
            parts[index] = part
        }
    }
}

internal const val LIVE_STATS_THROTTLE_MS = 150L

internal fun emitLiveStats(
    stats: GenerationStatsCollector,
    listener: AgentLoopListener,
    nowMs: Long = System.currentTimeMillis(),
) = listener.onLiveStats(stats.usageLive(), stats.statsLive(nowMs))
