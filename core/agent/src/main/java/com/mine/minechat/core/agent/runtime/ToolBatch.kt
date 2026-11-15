package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// 一次工具调用的完成体：结果按原调用顺序回填，用时各自计量。
data class ToolOutcome(
    val call: ToolCall,
    val result: ToolResultContent,
    val elapsedMs: Long,
)

// 只读工具白名单：名单内可并发，名单外（写/未知）独占串行。写类工具不要加进来。
private val READ_ONLY_TOOLS = setOf(
    "moegirl_search",
    "hanime_search",
    "google_search",
    "google_news",
    "google_images",
    "google_lens",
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

// 工具批派发：整批全只读 → 并发执行（限流）；含写/未知 → 整批按提交顺序串行。结果永远保序。
// identity = 本轮生成身份快照，随每次派发下传（身份即数据）。
suspend fun runToolCalls(
    dispatcher: ToolDispatcher,
    calls: List<ToolCall>,
    identity: TurnIdentity,
    concurrency: Int = 3,
    configuredReads: Set<String> = emptySet(),
): List<ToolOutcome> = coroutineScope {
    if (calls.isEmpty()) return@coroutineScope emptyList()
    val allReadOnly = calls.all { it.name in READ_ONLY_TOOLS || it.name in configuredReads }
    if (!allReadOnly) {
        return@coroutineScope calls.map { call ->
            val started = System.currentTimeMillis()
            ToolOutcome(call, dispatcher.dispatch(call.name, call.arguments, identity, call.id), System.currentTimeMillis() - started)
        }
    }
    val semaphore = Semaphore(concurrency)
    calls.map { call ->
        async {
            semaphore.withPermit {
                val started = System.currentTimeMillis()
                ToolOutcome(call, dispatcher.dispatch(call.name, call.arguments, identity, call.id), System.currentTimeMillis() - started)
            }
        }
    }.awaitAll()
}
