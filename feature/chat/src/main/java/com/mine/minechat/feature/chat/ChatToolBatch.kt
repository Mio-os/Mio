package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 一次工具调用的完成体（T5 并行派发）：结果按原调用顺序回填，用时各自计量。 */
internal data class ToolOutcome(
    val call: ToolCall,
    val result: ToolResultContent,
    val elapsedMs: Long,
)

/**
 * T5 并行工具派发（方案 §1 D8/T5）：同一轮里的多个工具调用**并发执行**（上限 [concurrency]=3），
 * 返回值保持**原调用顺序**（回填 messages/parts 的顺序不变 ⇒ 协议与展示零改动）。
 * 审批类工具安全：WorkEnvApprovalGate 本身是挂卡队列（按到达序逐张弹），并发 await 各自排队。
 * 单调用失败不互相取消（dispatch 内部已收敛为 ToolResultContent；异常工具由 dispatch 兜底）。
 */
internal suspend fun runToolCalls(
    dispatcher: ToolDispatcher,
    calls: List<ToolCall>,
    concurrency: Int = 3,
): List<ToolOutcome> = coroutineScope {
    if (calls.size <= 1) {
        return@coroutineScope calls.map { call ->
            val started = System.currentTimeMillis()
            ToolOutcome(call, dispatcher.dispatch(call.name, call.arguments), System.currentTimeMillis() - started)
        }
    }
    val semaphore = Semaphore(concurrency)
    calls.map { call ->
        async {
            semaphore.withPermit {
                val started = System.currentTimeMillis()
                ToolOutcome(call, dispatcher.dispatch(call.name, call.arguments), System.currentTimeMillis() - started)
            }
        }
    }.awaitAll()
}
