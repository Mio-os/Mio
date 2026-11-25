package com.mine.mio.core.domain.tool

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.Serializable

// 宿主可向插件派发的标准事件类型。
object PluginRuntimeEventTypes {
    const val OUTPUT_READY = "output.ready"
    const val TURN_ENDED = "turn.ended"
    const val TURN_FAILED = "turn.failed"
    const val SESSION_DELETED = "session.deleted"
    const val WS_OPEN = "ws.open"
    const val WS_MESSAGE = "ws.message"
    const val WS_CLOSED = "ws.closed"
    const val WS_ERROR = "ws.error"

    val WS_EVENTS: Set<String> = setOf(WS_OPEN, WS_MESSAGE, WS_CLOSED, WS_ERROR)
    val ALL: Set<String> = setOf(
        OUTPUT_READY,
        TURN_ENDED,
        TURN_FAILED,
        SESSION_DELETED,
        WS_OPEN,
        WS_MESSAGE,
        WS_CLOSED,
        WS_ERROR,
    )
}

// 宿主发给插件 onEvent(event) 的标准事件信封。
// 隐私约束：未获批 messages.read 的插件只会收到 initiatedBySelf == true 的回合事件。
@Serializable
data class PluginRuntimeEvent(
    val type: String,
    val sessionId: String = "",
    val runId: String? = null,
    val messageId: String? = null,
    val reason: String? = null,
    val text: String = "",
    val images: List<String> = emptyList(),
    val error: String? = null,
    val initiatedBySelf: Boolean = false,
    val connectionId: String? = null,
    val code: Int? = null,
    val outputId: String? = null,
    val originRunId: String? = null,
    val artifacts: List<com.mine.mio.core.model.RunOutputArtifact> = emptyList(),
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
)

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

// 后台保活前台服务实时态（供详情页直接观测，绝不静默吞错）。
data class DaemonState(
    val running: Boolean = false,
    val lastError: String? = null,
)

// Android 后台保活控制口（app/infra 实现，feature:tools 只通过本接口展示状态与跳转系统权限页）。
interface KeepAliveControl {
    val daemonState: StateFlow<DaemonState>
    fun isBatteryOptimizationIgnored(): Boolean
    fun requestIgnoreBatteryOptimization()
    fun isNotificationAllowed(): Boolean
    fun openNotificationSettings()
    fun openAutoStartSettings()
    fun isDaemonRunning(): Boolean = daemonState.value.running
    fun syncDaemonState()
}
