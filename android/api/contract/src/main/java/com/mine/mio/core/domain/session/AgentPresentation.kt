package com.mine.mio.core.domain.session

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

// 后台正在运行的非当前会话自动化 Run 摘要（供后台中心展示与直达会话）。
data class ActiveBackgroundRun(
    val runId: String,
    val sessionId: String,
    val title: String,
    val startedAt: Long,
)

data class AgentRetry(val attempt: Int, val maxAttempts: Int, val reason: String, val delayMs: Long)

// 当前在飞回合内正在执行的可插拔钩子/阶段活动（如插件前置/后置步骤或回合自动化）。
data class AgentActivity(val hookId: String, val stage: String, val label: String)

enum class AgentOutputKind { THINKING, TOOL, REPLY }

data class AgentLiveView(
    val replyId: String?,
    val phase: Phase,
    val flowNode: String?,
    val retry: AgentRetry?,
    val runId: String? = null,
    val output: AgentOutputKind? = null,
    val awaitingConfirmation: Boolean = false,
    val activity: AgentActivity? = null,
) {
    enum class Phase { ASSEMBLING, AWAITING_FIRST, STREAMING, TOOL_EXECUTING, AWAITING_ROUND, COMPLETED, FAILED }
}

enum class AgentTerminalKind { COMPLETED, FAILED, CANCELLED, INTERRUPTED }

data class AgentTerminalEvent(
    val sessionId: String,
    val runId: String,
    val kind: AgentTerminalKind,
    val replyId: String? = null,
    val message: String? = null,
)

sealed interface AgentDisplayEvent {
    val sessionId: String

    data class Started(override val sessionId: String, val replyId: String?) : AgentDisplayEvent
    data class Ended(override val sessionId: String, val replyId: String?) : AgentDisplayEvent
    data class Failed(
        override val sessionId: String,
        val message: String,
        val runId: String? = null,
    ) : AgentDisplayEvent
    data class Parts(override val sessionId: String, val replyId: String?, val parts: List<ChatMessagePart>) : AgentDisplayEvent
    data class PartDeltas(
        override val sessionId: String,
        val replyId: String?,
        val deltas: List<com.mine.mio.core.model.PartDelta>,
    ) : AgentDisplayEvent
    data class Stats(
        override val sessionId: String, val replyId: String?, val usage: TokenUsage, val stats: GenerationStats,
    ) : AgentDisplayEvent
    // 钩子执行轨迹投影（P0-3：全端实时可见钩子耗时/终态/详情）。
    data class HookExecuted(
        override val sessionId: String,
        val hookId: String,
        val event: String,
        val outcome: String,
        val durationMs: Long,
        val detail: String? = null,
        val runId: String? = null,
    ) : AgentDisplayEvent
}

interface AgentPresentation {
    val events: Flow<AgentDisplayEvent>
    val terminalEvents: Flow<AgentTerminalEvent> get() = emptyFlow()
    val activeAutomationRuns: StateFlow<List<ActiveBackgroundRun>> get() = MutableStateFlow(emptyList())
    fun running(sessionId: String): Flow<Boolean>
    fun live(sessionId: String): Flow<AgentLiveView?>
    fun observeGoal(sessionId: String): StateFlow<Goal?>
}
