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
 * 只读工具白名单（T5 并行安全修订，对齐 DSH「只读可并发、写独占按提交序」）：
 * 在名单内 = 可并发（上限 [runToolCalls] 的 concurrency）；名单外 = 写/未知，**独占串行**。
 * 新增工具时：只读类加入本集合；写类不要加（并发写同一状态会竞态）。
 */
private val READ_ONLY_TOOLS = setOf(
    "moegirl_search",
    "hanime_search",
    "url_content",
    "search_knowledge",
    "workenv_list_files",
    "workenv_read_file",
    "workenv_glob",
    "workenv_grep",
    "workenv_bg_status",
    "workenv_bg_output",
    "memory_read",
    "schedule_list",
)

/**
 * T5 并行派发（2026-10-22 并行安全修订）：
 *  - **整批全只读** → 并发执行（Semaphore 限流），结果按原调用顺序回填；
 *  - **批内混有写/未知工具** → 整批**串行按提交顺序**执行（写独占；避免并发写竞态与审批卡互相插队）。
 * 单调用失败沿 awaitAll 上抛（由分发层兜底）；顺序永远保持。
 */
internal suspend fun runToolCalls(
    dispatcher: ToolDispatcher,
    calls: List<ToolCall>,
    concurrency: Int = 3,
): List<ToolOutcome> = coroutineScope {
    if (calls.isEmpty()) return@coroutineScope emptyList()
    val allReadOnly = calls.all { it.name in READ_ONLY_TOOLS }
    if (!allReadOnly) {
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
