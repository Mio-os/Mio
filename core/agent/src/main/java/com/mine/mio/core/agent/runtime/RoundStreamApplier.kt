package com.mine.mio.core.agent.runtime

import com.mine.mio.core.a2ui.A2uiSplitEvent
import com.mine.mio.core.a2ui.A2uiStreamSplitter
import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.model.A2uiProtocol
import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.LivePartBuffer
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PartDelta
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall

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
) {
    val texts = mutableListOf<String>()
    val thinking = StringBuilder()
    val toolCalls = mutableListOf<ToolCall>()
    val nativeBlocks = mutableListOf<NativeBlock>()
    var blockOrder: List<BlockKind> = emptyList()
    var usage: TokenUsage? = null
        private set

    private val buffer = LivePartBuffer(parts)
    private val a2ui = A2uiStreamSplitter()
    private var activeA2uiIndex: Int = -1
    private val activeA2uiRaw = StringBuilder()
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
                    val ops = applyA2ui(a2ui.feed(event.text))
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
                val closeOps = applyA2ui(a2ui.close())
                if (closeOps.isNotEmpty()) emitIncremental(closeOps)
                flushToParts()
                usage = event.usage
                event.usage?.let { stats.onUsage(it) }
                emitLiveStats(stats, streamListener)
            }
            is ChatStreamEvent.Failed -> {
                flushToParts()
                throw LlmRetryPolicy.LlmRequestFailed(
                    event.statusCode, event.retryAfterMs, "生成失败：${event.message}",
                )
            }
        }
    }

    /** Syncs StringBuilder slots back to the shared [parts] list (called at round end, error, or cancellation). */
    fun flushToParts() {
        buffer.syncTo(parts)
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
                if (idx != null && idx < parts.size && !text.contains(A2uiProtocol.OPEN_TAG)) {
                    parts.add(idx, ChatMessagePart.Text(text))
                } else {
                    buffer.reset(parts)
                    applyA2ui(a2ui.feed(text))
                    flushToParts()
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

    private fun applyA2ui(events: List<A2uiSplitEvent>): List<PartDelta> {
        if (events.isEmpty()) return emptyList()
        val ops = ArrayList<PartDelta>(events.size * 2)
        val now = System.currentTimeMillis()
        for (event in events) when (event) {
            is A2uiSplitEvent.Prose -> {
                activeA2uiIndex = -1
                activeA2uiRaw.setLength(0)
                ops.addAll(buffer.appendText(event.text, now))
            }
            A2uiSplitEvent.BlockOpened -> {
                buffer.closeOpenThinking(now)?.let(ops::add)
                activeA2uiIndex = buffer.size
                activeA2uiRaw.setLength(0)
                activeA2uiRaw.append(A2uiProtocol.OPEN_TAG)
                ops.add(buffer.appendPart(ChatMessagePart.A2ui(A2uiProtocol.OPEN_TAG)))
            }
            is A2uiSplitEvent.BlockAppended -> {
                if (activeA2uiIndex < 0) continue
                activeA2uiRaw.append(event.text)
                buffer.replacePart(activeA2uiIndex, ChatMessagePart.A2ui(activeA2uiRaw.toString()))?.let(ops::add)
            }
            A2uiSplitEvent.BlockClosed -> {
                activeA2uiIndex = -1
                activeA2uiRaw.setLength(0)
            }
        }
        return ops
    }
}

internal const val LIVE_STATS_THROTTLE_MS = 150L

internal fun emitLiveStats(
    stats: GenerationStatsCollector,
    listener: AgentLoopListener,
    nowMs: Long = System.currentTimeMillis(),
) = listener.onLiveStats(stats.usageLive(), stats.statsLive(nowMs))
