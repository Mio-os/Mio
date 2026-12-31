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
 * 模块卡片输入/输出端口针脚（Port Pin）标准命名（与 Rust `mio_model::flow_ports` 逐字对齐）。
 */
object FlowPorts {
    // 左侧数据源针脚 → 中央上下文总线（prompt）
    const val STORAGE_PRESET = "preset"
    const val STORAGE_HISTORY = "history"
    const val STORAGE_SKILLS = "skills"
    const val STORAGE_MESSAGES = "storage.messages"
    const val MEMORY_RECALL = "recall"
    const val KNOWLEDGE_SEARCH = "search"
    const val TOOLS_CATALOG = "catalog"
    const val TOOLS_RESULT = "results"

    const val BUS_ASSEMBLE = "bus.assemble"
    const val BUS_PRESET = "bus.preset"
    const val BUS_HISTORY = "bus.history"
    const val BUS_MEMORY = "bus.memory"
    const val BUS_SKILLS = "bus.skills"
    const val BUS_TOOLS = "bus.tools"
    const val BUS_KNOWLEDGE = "bus.knowledge"
    const val BUS_TOOL_RESULT = "bus.tool_result"
    const val BUS_OUT = "bus.out"

    // 入队、模型推理、客户端流式输出与落库
    const val CLIENT_SEND = "client.send"
    const val INBOX_INGRESS = "inbox.ingress"
    const val INBOX_TURN = "inbox.turn"
    const val LLM_REQUEST = "llm.request"
    const val LLM_THINKING = "llm.thinking"
    const val LLM_REPLY = "llm.reply"
    const val LLM_TOOL_CALL = "llm.tool_call"
    const val LLM_COMMIT = "llm.commit"
    const val CLIENT_THINKING = "client.thinking"
    const val CLIENT_REPLY = "client.reply"

    // 工具分发、门禁与执行舱
    const val TOOLS_DISPATCH = "tools.dispatch"
    const val TOOLS_EXEC = "tools.exec"
    const val TOOLS_SUBAGENT_RESULT = "tools.subagent_result"
    const val GUARD_APPROVAL = "guard.approval"
    const val GUARD_PERMISSION = "guard.permission"
    const val GUARD_HOOK = "guard.hook"
    const val COMPACTION_FOLD = "compaction.fold"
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
    val parentSessionId: String? = null,
    val runId: String? = null,
    val from: String,
    val to: String,
    val fromPort: String? = null,
    val toPort: String? = null,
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

private val exactSubTargets: Map<String, String> = mapOf(
    "shell" to "workspace.shell",
    "list_files" to "workspace.file",
    "read_file" to "workspace.file",
    "write_file" to "workspace.file",
    "edit_file" to "workspace.file",
    "glob" to "workspace.file",
    "grep" to "workspace.file",
    "delete_file" to "workspace.file",
    "move_file" to "workspace.file",
    "apply_patch" to "workspace.file",
    "knowledge_search" to "knowledge",
    "code_exec" to "subagent",
    "dispatch_subagent" to "subagent",
    "web_fetch" to "web_search",
    "fetch_url" to "web_search",
)

private val prefixSubTargets: List<Pair<String, String>> = listOf(
    "browser_" to "browser.cdp",
    "device_" to "device.desktop",
    "mobile_" to "device.mobile",
    "android_" to "device.mobile",
    "google_" to "web_search",
    "media_" to "creation",
    "memory_" to "memory",
    "knowledge_" to "knowledge",
    "agent_" to "subagent",
    "subagent" to "subagent",
)

private val containsSubTargets: List<Pair<String, String>> = listOf(
    "web_search" to "web_search",
    "shell" to "workspace.shell",
    "terminal" to "workspace.shell",
    "image" to "creation",
    "video" to "creation",
    "comfy" to "creation",
)

/**
 * 根据工具名统一归类执行舱细分标识（声明式有序查表，与 Rust `classify_tool_sub_target` 1:1 完全一致）。
 */
fun classifyToolSubTarget(toolName: String): String {
    val name = toolName.trim()
    if (name.isBlank()) return "tool.unknown"
    val lower = name.lowercase()
    exactSubTargets[lower]?.let { return it }
    if (lower.startsWith("mcp__") || lower.startsWith("mcp_")) {
        val suffix = name.removePrefix("mcp__").removePrefix("mcp_")
        val server = suffix.substringBefore("__").substringBefore("_").ifBlank { "server" }
        return "mcp.$server"
    }
    if (lower.startsWith("plugin_") || lower.startsWith("plugin:")) {
        val id = name.substringAfter('_').substringAfter(':').substringBefore('_').ifBlank { "sandbox" }
        return "plugin.$id"
    }
    prefixSubTargets.firstOrNull { (prefix, _) -> lower.startsWith(prefix) }?.let { return it.second }
    containsSubTargets.firstOrNull { (needle, _) -> needle in lower }?.let { return it.second }
    return "tool.$name"
}

/**
 * 生成工具目标卡片的具体端口针脚 ID（保留精确工具名/MCP 服务名，与 Rust `classify_tool_port` 完全一致）。
 */
fun classifyToolPort(toolName: String): String {
    val name = toolName.trim()
    if (name.isBlank()) return "tool.unknown"
    val lower = name.lowercase()
    return if (lower.startsWith("mcp__") || lower.startsWith("mcp_")) {
        val suffix = name.removePrefix("mcp__").removePrefix("mcp_")
        val (server, tool) = when {
            "__" in suffix -> suffix.substringBefore("__") to suffix.substringAfter("__")
            "_" in suffix -> suffix.substringBefore("_") to suffix.substringAfter("_")
            else -> "server" to suffix
        }
        "mcp.${server.ifBlank { "server" }}.${tool.ifBlank { name }}"
    } else {
        "tool.$name"
    }
}
