package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.session.traceInterval
import com.mine.mio.core.domain.session.withTraceFields
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.ToolExecutionSegment
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.tool.partitionToolBatches
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put

// 一次工具调用的完成体：结果按原调用顺序回填，用时各自计量。
data class ToolOutcome(
    val call: ToolCall,
    val result: ToolResultContent,
    val elapsedMs: Long,
)

// 工具批派发：按连续并行段限流并发、遇独占写工具形成串行屏障后再继续并发，结果永远按原调用序回填。
// identity = 本轮生成身份快照，随每次派发下传（身份即数据）。
suspend fun runToolCalls(
    dispatcher: ToolDispatcher,
    calls: List<ToolCall>,
    identity: TurnIdentity,
    concurrency: Int = DEFAULT_TOOL_CONCURRENCY,
    parallelTools: Set<String> = emptySet(),
    onOutcome: (ToolOutcome) -> Unit = {},
): List<ToolOutcome> = coroutineScope {
    if (calls.isEmpty()) return@coroutineScope emptyList()
    val parentCall = coroutineContext[com.mine.mio.core.domain.session.SessionTrace]?.context()?.get("callId")
    suspend fun dispatch(call: ToolCall): ToolOutcome = withTraceFields({
        parentCall?.let { put("parentCallId", it) }; put("step", identity.toolRound); put("callId", call.id); put("name", call.name)
    }) {
        val start = System.nanoTime()
        val result = traceInterval("tool/dispatch", { if (it.isError) "failed" else "completed" }, { result ->
            put("resultChars", result.text.length)
            if (result.isError) put("error", result.text.take(240))
        }) {
            dispatcher.dispatch(call.name, call.arguments, identity, call.id)
        }
        ToolOutcome(call, result, (System.nanoTime() - start) / 1_000_000)
    }
    val segments = partitionToolBatches(calls) { name -> name in parallelTools }
    val semaphore = Semaphore(concurrency.coerceAtLeast(1))
    val lock = Any()
    val out = ArrayList<ToolOutcome>(calls.size)
    for (segment in segments) {
        when (segment) {
            is ToolExecutionSegment.Exclusive -> {
                out += dispatch(segment.call).also { outcome -> synchronized(lock) { onOutcome(outcome) } }
            }
            is ToolExecutionSegment.Parallel -> {
                if (segment.calls.size == 1) {
                    out += dispatch(segment.calls[0]).also { outcome -> synchronized(lock) { onOutcome(outcome) } }
                } else {
                    out += segment.calls.map { call ->
                        async {
                            semaphore.withPermit {
                                dispatch(call).also { outcome -> synchronized(lock) { onOutcome(outcome) } }
                            }
                        }
                    }.awaitAll()
                }
            }
        }
    }
    out
}

const val DEFAULT_TOOL_CONCURRENCY = 6
