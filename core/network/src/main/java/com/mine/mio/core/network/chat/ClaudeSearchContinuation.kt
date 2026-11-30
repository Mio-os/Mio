package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withTimeoutOrNull

// Claude 专有内置网页搜索多轮续跑逻辑（自 ChatStreamRepositoryImpl 下沉归位至 Claude 协议适配器内部）。
internal fun continueClaudeSearch(
    request: ChatStreamRequest,
    executeOnce: (ChatStreamRequest) -> Flow<ChatStreamEvent>,
): Flow<ChatStreamEvent> = channelFlow {
    val result = withTimeoutOrNull(180_000L) {
        streamClaudeTurns(request, executeOnce) { send(it) }
        true
    }
    if (result == null) send(ChatStreamEvent.Failed("Claude 网页搜索继续超时"))
}

private suspend fun streamClaudeTurns(
    request: ChatStreamRequest,
    executeOnce: (ChatStreamRequest) -> Flow<ChatStreamEvent>,
    send: suspend (ChatStreamEvent) -> Unit,
) {
    var current = request
    var report: NativeSearchReport? = null
    var usage: TokenUsage? = null
    val previousBlocks = mutableListOf<NativeBlock>()
    var finished = false
    for (attempt in 0..2) {
        val blocks = mutableListOf<NativeBlock>()
        executeOnce(current).collect { event ->
            when (event) {
                is ChatStreamEvent.NativeBlockReceived -> blocks.add(event.block)
                is ChatStreamEvent.SearchReport -> if (event.report.running) {
                    if (report == null && previousBlocks.isEmpty()) send(event)
                } else {
                    val prior = report
                    val next = event.report
                    report = next.copy(
                        used = next.used || prior?.used == true,
                        citations = (prior?.citations.orEmpty() + next.citations).distinct().take(40),
                        error = next.error ?: prior?.error,
                    )
                }
                is ChatStreamEvent.Done -> {
                    usage = mergeSearchUsage(usage, event.usage)
                    if (!event.paused) {
                        val all = previousBlocks + blocks
                        all.forEach { send(ChatStreamEvent.NativeBlockReceived(it)) }
                        report?.let { send(ChatStreamEvent.SearchReport(it.copy(claudeReplay = all.map(NativeBlock::payload)))) }
                        send(event.copy(usage = usage))
                        finished = true
                    }
                }
                is ChatStreamEvent.Failed -> {
                    send(event)
                    finished = true
                }
                else -> send(event)
            }
        }
        if (finished) return
        if (blocks.isEmpty()) break
        previousBlocks.addAll(blocks)
        current = current.copy(messages = current.messages + PromptMessage("assistant", emptyList(), nativeBlocks = blocks))
    }
    send(ChatStreamEvent.Failed("Claude 网页搜索超过继续次数"))
}

private fun mergeSearchUsage(previous: TokenUsage?, next: TokenUsage?): TokenUsage? {
    if (previous == null || next == null) return previous ?: next
    return TokenUsage(
        previous.promptTokens + next.promptTokens,
        previous.cachedTokens + next.cachedTokens,
        previous.completionTokens + next.completionTokens,
    )
}
