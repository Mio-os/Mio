package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.model.BlockKind
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.GenerationStatsCollector
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.ToolCall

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
) {
    val texts = mutableListOf<String>()
    // 本轮思考原文：思考回传开时随 in-loop assistant 消息发回（DeepSeek 系工具序列要求 reasoning_content）
    val thinking = StringBuilder()
    val toolCalls = mutableListOf<ToolCall>()
    val nativeBlocks = mutableListOf<NativeBlock>()
    var blockOrder: List<BlockKind> = emptyList()
    var usage: TokenUsage? = null
        private set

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
                texts.add(event.text)
                appendPart(parts, ChatMessagePart.Text(event.text))
                onDelta(parts.toList())
                stats.onStreamDelta()
                streamListener.onTextDelta(event.text)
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
            is ChatStreamEvent.ToolCalls -> toolCalls.addAll(event.calls)
            is ChatStreamEvent.NativeBlockReceived -> {
                nativeBlocks.add(event.block)
                attachThinkingSignature(parts, event.block)
            }
            is ChatStreamEvent.ContentOrder -> blockOrder = event.kinds
            is ChatStreamEvent.Done -> {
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
}

// 流式期实时统计快照上报（表盘实时跳动的事实源；ports 与 applier 共用）：
// 与 parts 快照同一事件通道、同一合并窗口节奏，不落库。
internal fun emitLiveStats(stats: GenerationStatsCollector, listener: AgentLoopListener) =
    listener.onLiveStats(stats.usageLive(), stats.statsLive(System.currentTimeMillis()))
