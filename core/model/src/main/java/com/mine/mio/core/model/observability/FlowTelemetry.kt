package com.mine.mio.core.model.observability

import kotlinx.serialization.Serializable

/**
 * 活体数据流可观测性（Flow Tap）的 12 个标准内核模块 ID（与 Rust `mio_model::flow_modules` 逐字对齐）。
 */
object FlowModules {
    const val CLIENT = "client"
    const val INBOX = "inbox"
    const val PROMPT = "prompt"
    const val MEMORY = "memory"
    const val KNOWLEDGE = "knowledge"
    const val COMPACTION = "compaction"
    const val GUARD = "guard"
    const val LLM = "llm"
    const val TOOLS = "tools"
    const val RUNTIME = "runtime"
    const val SUBAGENT = "subagent"
    const val STORAGE = "storage"

    val ALL: List<String> = listOf(
        CLIENT,
        INBOX,
        PROMPT,
        MEMORY,
        KNOWLEDGE,
        COMPACTION,
        GUARD,
        LLM,
        TOOLS,
        RUNTIME,
        SUBAGENT,
        STORAGE,
    )
}

/**
 * 单次数据流传输的 7 态生命周期（与 Rust `mio_model::flow_phase` 逐字对齐）。
 */
object FlowPhase {
    const val START = "start"
    const val STREAM = "stream"
    const val WAIT = "wait"
    const val OK = "ok"
    const val DENY = "deny"
    const val ERROR = "error"
    const val CANCELLED = "cancelled"

    fun isTerminal(phase: String): Boolean =
        phase == OK || phase == DENY || phase == ERROR || phase == CANCELLED
}

/**
 * 单条模块间实时数据流脉冲/边界信号。
 */
@Serializable
data class FlowSignal(
    val flowId: String,
    val seq: Long,
    val ts: Long,
    val sessionId: String? = null,
    val runId: String? = null,
    val from: String,
    val to: String,
    val subTarget: String? = null,
    val phase: String,
    val label: String,
    val bytes: Long? = null,
    val count: Long? = null,
    val durationMs: Long? = null,
    val detail: String? = null,
)

/**
 * 订阅 `/api/v1/flow/stream` 时首帧推送的完整运行快照，保证中途打开观测页立即可见当下在飞连线。
 */
@Serializable
data class FlowSnapshot(
    val topologyVersion: Int = 1,
    val serverTimeMs: Long,
    val activeFlows: List<FlowSignal> = emptyList(),
    val recentFlows: List<FlowSignal> = emptyList(),
)

/**
 * 客户端（进程内直连或远端 SSE）统一的活体数据流事件联合体。
 */
sealed interface FlowStreamEvent {
    data class Snapshot(val snapshot: FlowSnapshot) : FlowStreamEvent
    data class Signal(val signal: FlowSignal) : FlowStreamEvent
}

/**
 * 根据工具名统一归类执行舱细分标识（与 Rust `classify_tool_sub_target` 完全一致）。
 */
fun classifyToolSubTarget(toolName: String): String {
    val name = toolName.trim()
    val lower = name.lowercase()
    return when {
        lower == "workenv_shell" || lower.contains("shell") || lower.contains("terminal") -> "workenv.shell"
        lower.startsWith("workenv_") -> "workenv.file"
        lower.startsWith("browser_") -> "browser.cdp"
        lower.startsWith("device_") -> "device.desktop"
        lower.startsWith("mobile_") || lower.startsWith("android_") -> "device.mobile"
        lower.startsWith("mcp__") || lower.startsWith("mcp_") -> {
            val suffix = name.removePrefix("mcp__").removePrefix("mcp_")
            val server = suffix.substringBefore("__").substringBefore("_").ifBlank { "server" }
            "mcp.$server"
        }
        lower.startsWith("plugin_") || lower.startsWith("plugin:") -> {
            val id = name.substringAfter('_').substringAfter(':').substringBefore('_').ifBlank { "sandbox" }
            "plugin.$id"
        }
        lower.contains("web_search") || lower == "web_fetch" || lower == "fetch_url" -> "web_search"
        lower.startsWith("memory_") -> "memory"
        lower.startsWith("knowledge_") -> "knowledge"
        lower.startsWith("subagent") || lower == "dispatch_subagent" -> "subagent"
        lower.contains("image") || lower.contains("video") || lower.contains("comfy") -> "creation"
        name.isNotBlank() -> "tool.$name"
        else -> "tool.unknown"
    }
}
