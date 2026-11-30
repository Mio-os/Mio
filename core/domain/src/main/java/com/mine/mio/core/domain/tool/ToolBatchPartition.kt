package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.ToolCall

// 一轮工具批切分后的连续执行段：并行段内可按信号量并发，独占段形成串行屏障。
sealed interface ToolExecutionSegment {
    data class Parallel(val calls: List<ToolCall>) : ToolExecutionSegment
    data class Exclusive(val call: ToolCall) : ToolExecutionSegment
}

// 公共连续段切分算法（供主循环 ToolBatch 与任务循环 TaskAgentRunner 唯一共用）：
// 例如 [READ, READ, WRITE, READ, READ] → [Parallel(2), Exclusive(1), Parallel(2)]，避免单个写工具拖垮整批只读并发。
fun partitionToolBatches(
    calls: List<ToolCall>,
    isParallel: (String) -> Boolean,
): List<ToolExecutionSegment> {
    if (calls.isEmpty()) return emptyList()
    val segments = mutableListOf<ToolExecutionSegment>()
    val pendingParallel = mutableListOf<ToolCall>()
    fun flushParallel() {
        if (pendingParallel.isNotEmpty()) {
            segments += ToolExecutionSegment.Parallel(pendingParallel.toList())
            pendingParallel.clear()
        }
    }
    for (call in calls) {
        if (isParallel(call.name)) {
            pendingParallel += call
        } else {
            flushParallel()
            segments += ToolExecutionSegment.Exclusive(call)
        }
    }
    flushParallel()
    return segments
}
