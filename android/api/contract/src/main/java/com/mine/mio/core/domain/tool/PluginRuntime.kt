package com.mine.mio.core.domain.tool

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// 全系统统一信号灯事件表（同步钩子 manifest.hooks 与异步后台订阅 manifest.runtime.events 唯一真相源）。
// 彻底废弃旧版割裂命名（turn.ended / turn.failed / session.delete），全端统一使用一套标准灯号与 custom.* 自定义灯。
object PluginSignalEvents {
    // ---- 回合灯 ----
    const val TURN_BEFORE = "turn.before"
    const val TURN_STOPPING = "turn.stopping"
    const val TURN_AFTER = "turn.after"
    const val TURN_COMMITTED = "turn.committed"
    const val TURN_ERROR = "turn.error"
    const val TURN_SETTLED = "turn.settled"

    // ---- 执行灯（步 / 请求 / 工具 / 压缩） ----
    const val STEP_BEFORE = "step.before"
    const val STEP_AFTER = "step.after"
    const val REQUEST_BEFORE = "request.before"
    const val REQUEST_AFTER = "request.after"
    const val REQUEST_ERROR = "request.error"
    const val TOOL_BEFORE = "tool.before"
    const val TOOL_AFTER = "tool.after"
    const val TOOL_ADDITIONAL_CONTEXT = "tool.additional_context"
    const val TOOL_ERROR = "tool.error"
    const val PERMISSION_REQUEST = "permission.request"
    const val COMPACT_BEFORE = "compact.before"
    const val COMPACT_DONE = "compact.done"
    const val COMPACT_ERROR = "compact.error"

    // ---- 子代理灯 ----
    const val SUBAGENT_START = "subagent.start"
    const val SUBAGENT_END = "subagent.end"

    // ---- 会话与成品交付灯 ----
    const val SESSION_EVENT = "session.event"
    const val SESSION_CREATED = "session.created"
    const val SESSION_UPDATED = "session.updated"
    const val SESSION_DELETED = "session.deleted"
    const val SESSION_STARTUP = "session.startup"
    const val SESSION_RESUME = "session.resume"
    const val SESSION_COMPACT = "session.compact"
    const val OUTPUT_READY = "output.ready"

    // ---- 提示词编译钩子 ----
    const val PROMPT_CONTRIBUTE = "prompt.contribute"
    const val PROMPT_TRANSFORM = "prompt.transform"
    const val PROMPT_PREFIX_REVISION = "prompt.prefix_revision"
    const val PROMPT_MACROS = "prompt.macros"

    // ---- 定向连接灯（单插件自有 WebSocket） ----
    const val WS_OPEN = "ws.open"
    const val WS_MESSAGE = "ws.message"
    const val WS_CLOSED = "ws.closed"
    const val WS_ERROR = "ws.error"

    val TURN_EVENTS: Set<String> = setOf(
        TURN_BEFORE, TURN_STOPPING, TURN_AFTER, TURN_COMMITTED, TURN_ERROR, TURN_SETTLED,
    )
    val STEP_TOOL_EVENTS: Set<String> = setOf(
        STEP_BEFORE, STEP_AFTER, REQUEST_BEFORE, REQUEST_AFTER, REQUEST_ERROR,
        TOOL_BEFORE, TOOL_AFTER, TOOL_ADDITIONAL_CONTEXT, TOOL_ERROR, PERMISSION_REQUEST,
        COMPACT_BEFORE, COMPACT_ERROR,
    )
    val SUBAGENT_EVENTS: Set<String> = setOf(SUBAGENT_START, SUBAGENT_END)
    val SESSION_HOOK_EVENTS: Set<String> = setOf(
        SESSION_EVENT, SESSION_STARTUP, SESSION_RESUME, SESSION_COMPACT, SESSION_DELETED,
    )
    val PROMPT_EVENTS: Set<String> = setOf(PROMPT_CONTRIBUTE, PROMPT_TRANSFORM, PROMPT_PREFIX_REVISION)
    val MACRO_EVENTS: Set<String> = setOf(PROMPT_MACROS)
    val WS_EVENTS: Set<String> = setOf(WS_OPEN, WS_MESSAGE, WS_CLOSED, WS_ERROR)

    // 允许在 manifest.hooks 中声明的同步钩子事件（不含纯异步的 ws.* / output.ready / session.created / session.updated / compact.done）。
    val HOOK_EVENTS: Set<String> =
        TURN_EVENTS + STEP_TOOL_EVENTS + SUBAGENT_EVENTS + SESSION_HOOK_EVENTS + PROMPT_EVENTS + MACRO_EVENTS

    // 允许在 manifest.runtime.events 中订阅的异步信号灯集合（含回合/执行/子代理/会话/交付/WS；不含同步提示词编译钩子）。
    val RUNTIME_EVENTS: Set<String> = setOf(
        TURN_BEFORE, TURN_STOPPING, TURN_AFTER, TURN_COMMITTED, TURN_ERROR, TURN_SETTLED,
        STEP_BEFORE, STEP_AFTER, REQUEST_BEFORE, REQUEST_AFTER, REQUEST_ERROR,
        TOOL_BEFORE, TOOL_AFTER, TOOL_ERROR, COMPACT_BEFORE, COMPACT_DONE, COMPACT_ERROR,
        SUBAGENT_START, SUBAGENT_END,
        SESSION_CREATED, SESSION_UPDATED, SESSION_DELETED, SESSION_STARTUP, SESSION_RESUME, SESSION_COMPACT,
        OUTPUT_READY,
        WS_OPEN, WS_MESSAGE, WS_CLOSED, WS_ERROR,
    )

    private val RUNTIME_WILDCARD_PREFIXES: Set<String> = setOf(
        "turn", "step", "request", "tool", "compact", "subagent", "session", "output", "ws", "custom",
    )
    private val CUSTOM_EVENT_PATTERN = Regex("^custom\\.[a-z][a-z0-9._-]{0,63}$")
    private val CUSTOM_WILDCARD_PATTERN = Regex("^custom\\.[a-z][a-z0-9._-]{0,61}\\.\\*$")

    fun isCustomEvent(event: String): Boolean = CUSTOM_EVENT_PATTERN.matches(event.trim())

    fun isSupportedHookEvent(event: String): Boolean = event in HOOK_EVENTS || isCustomEvent(event)

    fun isSupportedRuntimeSubscription(pattern: String): Boolean {
        val p = pattern.trim()
        if (p == "*") return true
        if (p in RUNTIME_EVENTS || isCustomEvent(p)) return true
        if (p.endsWith(".*")) {
            val prefix = p.removeSuffix(".*")
            if (prefix in RUNTIME_WILDCARD_PREFIXES) return true
            if (CUSTOM_WILDCARD_PATTERN.matches(p)) return true
        }
        return false
    }

    fun matchesSubscription(pattern: String, eventType: String): Boolean {
        val p = pattern.trim()
        if (p == "*") return eventType !in WS_EVENTS
        if (p == eventType) return true
        if (p.endsWith(".*")) {
            val prefix = p.removeSuffix("*")
            return eventType.startsWith(prefix)
        }
        return false
    }

    fun requiresWebSocketPermission(pattern: String): Boolean {
        val p = pattern.trim()
        return p in WS_EVENTS || p == "ws.*"
    }

    enum class SignalPrivacy {
        OPEN,
        SELF_OR_MESSAGES_READ,
        SESSIONS_READ_OR_WRITE,
        WEBSOCKET,
    }

    fun privacyOf(eventType: String): SignalPrivacy = when {
        eventType in WS_EVENTS -> SignalPrivacy.WEBSOCKET
        isCustomEvent(eventType) -> SignalPrivacy.OPEN
        eventType == SESSION_CREATED || eventType == SESSION_UPDATED || eventType == SESSION_DELETED ||
            eventType == SESSION_STARTUP || eventType == SESSION_RESUME || eventType == SESSION_COMPACT ->
            SignalPrivacy.SESSIONS_READ_OR_WRITE
        else -> SignalPrivacy.SELF_OR_MESSAGES_READ
    }
}

// 宿主发给插件 onEvent(signal) 的统一轻信号信封：
// 除 output.ready（按批次携带成品文本/artifacts）与 ws.message（携带原始帧 text）外，标准信号只传轻量元数据与单调 seq，
// 插件按需调用 mio.messages.get / mio.sessions.get 拉取完整详情。
@Serializable
data class PluginRuntimeEvent(
    val type: String,
    val seq: Long = 0L,
    val timestamp: Long = 0L,
    val sessionId: String = "",
    val runId: String? = null,
    val messageId: String? = null,
    val assistantId: String? = null,
    val reason: String? = null,
    val text: String = "",
    val error: String? = null,
    val initiatedBySelf: Boolean = false,
    val sourcePluginId: String? = null,
    val connectionId: String? = null,
    val code: Int? = null,
    val outputId: String? = null,
    val originRunId: String? = null,
    val artifacts: List<com.mine.mio.core.model.RunOutputArtifact> = emptyList(),
    val data: JsonObject? = null,
)

// JS 插件通过 mio.events.emit 发布的自定义事件载荷（core:plugin 与 core:runtime 共享，零跨层依赖）。
data class PluginCustomEventPayload(
    val sourcePluginId: String,
    val rawJson: String,
)

// 定向发往单个插件的宿主事件（如该插件自有 WebSocket 长连接的开/收/关/错回调）。
data class PluginDirectedEvent(
    val pluginId: String,
    val event: PluginRuntimeEvent,
)

// 后台运行时描述符（core:plugin 产出，core:runtime 消费——保持单向依赖）。
data class PluginRuntimeDescriptor(
    val pluginId: String,
    val pluginName: String,
    val enabled: Boolean,
    val hasOnStart: Boolean,
    val hasOnPoll: Boolean,
    val hasOnEvent: Boolean,
    val pollIntervalMs: Long,
    val subscribedEvents: Set<String>,
    val permissions: Set<String>,
    val missingRequiredSettings: List<String>,
    val configRevision: Long,
) {
    fun subscribesTo(eventType: String): Boolean =
        subscribedEvents.any { pattern -> PluginSignalEvents.matchesSubscription(pattern, eventType) }
}

// 插件后台运行适配器（core:plugin 实现沙箱调用，core:runtime 负责纯调度与事件分发）。
interface PluginRuntimeAdapter {
    val descriptors: StateFlow<List<PluginRuntimeDescriptor>>
    val directedEvents: Flow<PluginDirectedEvent> get() = emptyFlow()
    suspend fun start(pluginId: String)
    suspend fun poll(pluginId: String)
    suspend fun dispatchEvent(pluginId: String, event: PluginRuntimeEvent)
    fun stop(pluginId: String) {}
}

// 单个后台插件的实时运行状态（供详情页只读展示）。
data class PluginRuntimeStatus(
    val pluginId: String,
    val state: State,
    val detail: String = "",
    val lastActivityAt: Long = 0L,
) {
    enum class State { IDLE, RUNNING, MISSING_CONFIG, ERROR }
}

interface PluginRuntimeStatusProvider {
    val statuses: StateFlow<Map<String, PluginRuntimeStatus>>
}
