package com.mine.mio.core.agent.runtime

import com.mine.mio.core.a2ui.A2uiSplitEvent
import com.mine.mio.core.a2ui.A2uiStreamSplitter
import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.model.A2uiProtocol
import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall

// 一轮流式事件应用器（自 ChatAgentPorts 拆出守 300 硬门）：逐事件落 parts、累积轮内文本/思考/工具调用，
// 并上报实时统计。ports 只留请求/重试/收尾编排；重试判据（sawRoundContent）与首 token 相位（markStreamStarted）
// 是 ports 的跨重试状态，经 [onContent] 回调上交。
internal class RoundStreamApplier(
    // 全量 parts（与 ports 共享同一可变表——事件落进去，ports 收尾用）
    private val parts: MutableList<ChatMessagePart>,
    private val stats: GenerationStatsCollector,
    private val onDelta: (List<ChatMessagePart>) -> Unit,
    private val streamListener: AgentLoopListener,
    // 任一内容事件到达（Thinking/Text/ToolCallStart）：ports 侧置 sawRoundContent + markStreamStarted
    private val onContent: () -> Unit,
    private val geminiGrounding: Boolean = false,
) {
    val texts = mutableListOf<String>()
    // 本轮思考原文：思考回传开时随 in-loop assistant 消息发回（DeepSeek 系工具序列要求 reasoning_content）
    val thinking = StringBuilder()
    val toolCalls = mutableListOf<ToolCall>()
    val nativeBlocks = mutableListOf<NativeBlock>()
    var blockOrder: List<BlockKind> = emptyList()
    var usage: TokenUsage? = null
        private set

    // A2UI 流分裂器（per-round）：TextDelta 经它分派——块外正文照旧落 Text part，
    // <a2ui-json> 块落 A2ui part（raw 含标签全文）；texts 原样累积不受影响（轮内历史含块原文）。
    private val a2ui = A2uiStreamSplitter()
    private var searchPlaceholder: Int? = null
    private val groundedText = StringBuilder()

    fun apply(event: ChatStreamEvent) {
        when (event) {
            is ChatStreamEvent.ThinkingDelta -> {
                onContent()
                thinking.append(event.text)
                appendPart(parts, ChatMessagePart.Thinking(event.text, createdAt = System.currentTimeMillis()))
                onDelta(parts.toList())
                stats.onStreamDelta()
                streamListener.onThinkingDelta(event.text)
                streamListener.onPartsSnapshot(parts.toList())
                emitLiveStats(stats, streamListener)
            }
            is ChatStreamEvent.TextDelta -> {
                onContent()
                if (geminiGrounding) {
                    groundedText.append(event.text)
                    updateGeminiReport(NativeSearchReport(
                        NativeWebSearch.GEMINI, used = false, running = true,
                    ))
                } else {
                    texts.add(event.text)
                    applyA2ui(a2ui.feed(event.text))
                    streamListener.onTextDelta(event.text)
                }
                onDelta(parts.toList())
                stats.onStreamDelta()
                streamListener.onPartsSnapshot(parts.toList())
                emitLiveStats(stats, streamListener)
            }
            is ChatStreamEvent.ToolCallStart -> {
                onContent()
                closeOpenThinking(parts)
                parts.add(ChatMessagePart.Tool(event.name, running = true))
                onDelta(parts.toList())
                streamListener.onToolCallStart(event.name, "")
                // 工具占位帧必须进投影（否则工具行不出现、思考块计时不停）
                streamListener.onPartsSnapshot(parts.toList())
            }
            is ChatStreamEvent.ToolCalls -> {
                onContent()
                toolCalls.addAll(event.calls)
                bindToolCalls(parts, event.calls)
                onDelta(parts.toList())
                streamListener.onPartsSnapshot(parts.toList())
            }
            is ChatStreamEvent.NativeBlockReceived -> {
                nativeBlocks.add(event.block)
                attachThinkingSignature(parts, event.block)
            }
            is ChatStreamEvent.SearchReport -> {
                onContent()
                closeOpenThinking(parts)
                if (geminiGrounding) {
                    updateGeminiReport(event.report)
                    onDelta(parts.toList())
                    streamListener.onPartsSnapshot(parts.toList())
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
                onDelta(parts.toList())
                streamListener.onPartsSnapshot(parts.toList())
            }
            is ChatStreamEvent.ContentOrder -> blockOrder = event.kinds
            is ChatStreamEvent.Done -> {
                // 收口：扣住的尾巴放行（块未闭 → raw 半截，closed=false 终态，渲染面降级源码块）
                applyA2ui(a2ui.close())
                usage = event.usage
                event.usage?.let { stats.onUsage(it) }
                // 真实 usage 落地：估算被顶掉，缓存%此刻显形
                emitLiveStats(stats, streamListener)
            }
            // 带状态码抛出（LlmRetryPolicy 据此分类重试）
            is ChatStreamEvent.Failed -> throw LlmRetryPolicy.LlmRequestFailed(
                event.statusCode, event.retryAfterMs, "生成失败：${event.message}",
            )
        }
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
                    applyA2ui(a2ui.feed(text))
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

    // 分裂事件落 parts：Prose 走既有合并刀路；块事件维护末位 A2ui part 的 raw（closed 由尾标签推导）
    private fun applyA2ui(events: List<A2uiSplitEvent>) {
        if (events.isEmpty()) return
        for (event in events) when (event) {
            is A2uiSplitEvent.Prose -> appendPart(parts, ChatMessagePart.Text(event.text))
            A2uiSplitEvent.BlockOpened -> {
                closeOpenThinking(parts)
                parts.add(ChatMessagePart.A2ui(A2uiProtocol.OPEN_TAG))
            }
            is A2uiSplitEvent.BlockAppended -> {
                val last = parts.lastOrNull() as? ChatMessagePart.A2ui ?: continue
                parts[parts.lastIndex] = last.copy(raw = last.raw + event.text)
            }
            A2uiSplitEvent.BlockClosed -> Unit // 闭标签已随最后一次 BlockAppended 进 raw
        }
    }
}

// 流式期实时统计快照上报（表盘实时跳动的事实源；ports 与 applier 共用）：
// 与 parts 快照同一事件通道、同一合并窗口节奏，不落库。
internal fun emitLiveStats(stats: GenerationStatsCollector, listener: AgentLoopListener) =
    listener.onLiveStats(stats.usageLive(), stats.statsLive(System.currentTimeMillis()))
