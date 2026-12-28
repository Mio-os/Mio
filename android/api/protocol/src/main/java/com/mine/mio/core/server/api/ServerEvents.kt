package com.mine.mio.core.server.api

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.core.model.TodoItem
import com.mine.mio.core.model.TokenUsage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

object InvalidateScopes {
    const val ALL = "all"
    const val PROVIDERS = "providers"
    const val MODELS = "models"
    const val ASSISTANTS = "assistants"
    const val SESSIONS = "sessions"
    const val MESSAGES = "messages"
    const val CONFIG = "config"
    const val SELECTION = "selection"
    const val WORKENV = "workenv"
    const val WORKSPACE = "workspace"
    const val KNOWLEDGE = "knowledge"
    const val MEMORY = "memory"
    const val PRESETS = "presets"
    const val REGEX = "regex"
    const val SKILLS = "skills"
    const val MCP = "mcp"
    const val AUTOMATIONS = "automations"
    const val AUTOMATION_DELIVERIES = "automation_deliveries"
    const val PLUGINS = "plugins"
    const val MEDIA = "media"
    const val TOOLS = "tools"
    const val WEB_SEARCH = "web_search"
    const val LINUX_ENV = "linux_env"
    const val NET_LOG = "net_log"
    const val VOICE = "voice"
    const val IMAGE_GEN = "image_gen"
    const val VIDEO_GEN = "video_gen"
    const val BACKGROUND_JOBS = "background_jobs"
    const val ACTIVE_AUTOMATIONS = "active_automations"
    const val USER_PROFILE = "user_profile"
    const val NODE_BACKGROUND = "node_background"
    const val MCP_RUNTIME = "mcp_runtime"
    const val TOOL_CATALOG = "tool_catalog"
}

@Serializable
data class ServerEventEnvelope(
    val seq: Long,
    val timestampMs: Long,
    val event: ServerEvent,
)

@Serializable
sealed interface ServerEvent {
    @Serializable
    @SerialName("heartbeat")
    data class Heartbeat(
        val serverTimeMs: Long,
        // 服务端已支持 Last-Event-ID 环形缓冲续传且受理了本次断点请求时为 true（默认 false 兼容老服务端）。
        val resumed: Boolean = false,
    ) : ServerEvent

    @Serializable
    @SerialName("invalidate")
    data class Invalidate(
        val scope: String,
        val id: String? = null,
        // 可选回复锚点（默认值 null 保持协议向后兼容）：用于通知多段/终态回复已落库，客户端精准摘除对应在飞气泡。
        val replyId: String? = null,
        // 可选权威终态消息与同槽版本列表（全默认 null 保持向后兼容）：客户端据此 0ms 原位升格，免收尾 HTTP 重拉。
        val message: ChatMessage? = null,
        val versions: List<String>? = null,
    ) : ServerEvent

    @Serializable
    @SerialName("display_started")
    data class DisplayStarted(
        val sessionId: String,
        val replyId: String? = null,
    ) : ServerEvent

    @Serializable
    @SerialName("display_ended")
    data class DisplayEnded(
        val sessionId: String,
        val replyId: String? = null,
    ) : ServerEvent

    @Serializable
    @SerialName("display_failed")
    data class DisplayFailed(
        val sessionId: String,
        val message: String,
        val runId: String? = null,
    ) : ServerEvent

    @Serializable
    @SerialName("display_parts")
    data class DisplayParts(
        val sessionId: String,
        val replyId: String? = null,
        val parts: List<ChatMessagePart>,
    ) : ServerEvent

    // 增量分片补丁流：替代每帧全量序列化 List<ChatMessagePart>（O(N²) → O(delta)），
    // baseRev -> rev 严格递增链供客户端 O(1) 连续性校验与异常跳号自愈。
    @Serializable
    @SerialName("display_parts_delta")
    data class DisplayPartsDelta(
        val sessionId: String,
        val replyId: String? = null,
        val baseRev: Long,
        val rev: Long,
        val ops: List<PartPatch>,
    ) : ServerEvent

    @Serializable
    @SerialName("display_stats")
    data class DisplayStats(
        val sessionId: String,
        val replyId: String? = null,
        val usage: TokenUsage,
        val stats: GenerationStats,
    ) : ServerEvent

    @Serializable
    @SerialName("terminal")
    data class Terminal(
        val sessionId: String,
        val runId: String,
        val kind: String,
        val replyId: String? = null,
        val message: String? = null,
    ) : ServerEvent

    @Serializable
    @SerialName("live_state")
    data class LiveState(
        val sessionId: String,
        val running: Boolean,
        val live: LiveViewDto? = null,
        val goal: Goal? = null,
    ) : ServerEvent

    @Serializable
    @SerialName("interactions")
    data class InteractionsSnapshot(
        val sessionId: String,
        val approvals: List<ToolApprovalDto> = emptyList(),
        val questions: List<PendingQuestionDto> = emptyList(),
    ) : ServerEvent

    @Serializable
    @SerialName("permission_state")
    data class PermissionState(
        val sessionId: String,
        val state: SessionPermissionState,
    ) : ServerEvent

    @Serializable
    @SerialName("pending_queue")
    data class PendingQueueState(
        val sessionId: String,
        val items: List<PendingMessageDto> = emptyList(),
    ) : ServerEvent

    @Serializable
    @SerialName("todo_state")
    data class TodoState(
        val sessionId: String,
        val items: List<TodoItem> = emptyList(),
    ) : ServerEvent

    @Serializable
    @SerialName("session_snapshot")
    data class SessionSnapshot(
        val snapshot: SessionSnapshotDto,
    ) : ServerEvent

    // 钩子执行轨迹投影（P0-3：经唯一 SSE 事件流同步给全部连接端）。
    @Serializable
    @SerialName("hook_executed")
    data class HookExecuted(
        val sessionId: String,
        val hookId: String,
        val event: String,
        val outcome: String,
        val durationMs: Long,
        val detail: String? = null,
        val runId: String? = null,
    ) : ServerEvent
}

// 增量分片补丁原语（纯数据，由 PartPatchCodec 在服务端编码/合并、客户端 O(1) 重建）。
@Serializable
sealed interface PartPatch {
    @Serializable
    @SerialName("append_text")
    data class AppendText(val index: Int, val delta: String) : PartPatch

    @Serializable
    @SerialName("append_thinking")
    data class AppendThinking(val index: Int, val delta: String, val finishedAt: Long? = null) : PartPatch

    @Serializable
    @SerialName("append_tool_arguments")
    data class AppendToolArguments(val index: Int, val delta: String) : PartPatch

    @Serializable
    @SerialName("append_part")
    data class AppendPart(val part: ChatMessagePart) : PartPatch

    @Serializable
    @SerialName("replace_part")
    data class ReplacePart(val index: Int, val part: ChatMessagePart) : PartPatch

    @Serializable
    @SerialName("reset")
    data class Reset(val parts: List<ChatMessagePart>) : PartPatch
}
