package com.mine.mio.core.tools.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

private const val TASK_CANCEL_TIMEOUT_MS = 3_000L
private const val TASK_POLL_RPC_CAP_MS = 30_000L
private const val TASK_DEFAULT_POLL_MS = 2_000L
private const val TASK_MIN_POLL_MS = 500L
private const val TASK_MAX_POLL_MS = 15_000L

// MCP 2026-07-28 io.modelcontextprotocol/tasks 扩展轮询器：
// 按 pollIntervalMs 轮询 tasks/get，终态直接返回内联 result；协程取消时尽力发送 tasks/cancel。
internal suspend fun pollMcpTask(
    session: McpSession,
    taskId: String,
    initial: JsonObject,
    timeoutMs: Long,
): JsonElement = pollMcpTask(taskId, initial, timeoutMs) { method, params, rpcTimeoutMs ->
    session.request(method, params, rpcTimeoutMs)
}

internal suspend fun pollMcpTask(
    taskId: String,
    initial: JsonObject,
    timeoutMs: Long,
    request: suspend (method: String, params: JsonObject?, callTimeoutMs: Long) -> JsonElement,
): JsonElement {
    var current = initial
    try {
        while (true) {
            when (val st = current["status"]?.str()) {
                "completed" -> return current["result"] ?: current
                "failed", "cancelled" -> {
                    val msg = current["statusMessage"]?.str().orEmpty().ifBlank { "远端任务$st" }
                    return taskErrorJson(msg)
                }
                "input_required" -> {
                    val msg = current["statusMessage"]?.str().orEmpty()
                        .ifBlank { "远端任务需要额外用户输入，当前暂不支持交互式任务续接" }
                    return taskErrorJson(msg)
                }
            }
            val pollMs = (current["pollIntervalMs"]?.num() ?: TASK_DEFAULT_POLL_MS)
                .coerceIn(TASK_MIN_POLL_MS, TASK_MAX_POLL_MS)
            delay(pollMs)
            current = request(
                "tasks/get",
                buildJsonObject { put("taskId", taskId) },
                minOf(timeoutMs, TASK_POLL_RPC_CAP_MS),
            ).obj() ?: throw McpException(-1, "tasks/get 返回非对象")
        }
    } catch (e: CancellationException) {
        withContext(NonCancellable) {
            runSuspendCatching {
                withTimeout(TASK_CANCEL_TIMEOUT_MS) {
                    request("tasks/cancel", buildJsonObject { put("taskId", taskId) }, TASK_CANCEL_TIMEOUT_MS)
                }
            }
        }
        throw e
    }
}

private fun taskErrorJson(message: String): JsonObject = buildJsonObject {
    put("isError", true)
    put("content", buildJsonArray {
        add(buildJsonObject { put("type", "text"); put("text", message) })
    })
}
