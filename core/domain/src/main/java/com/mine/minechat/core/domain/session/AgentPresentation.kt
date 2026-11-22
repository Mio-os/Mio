package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.Goal
import com.mine.minechat.core.model.TokenUsage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class AgentRetry(val attempt: Int, val maxAttempts: Int, val reason: String, val delayMs: Long)

enum class AgentOutputKind { THINKING, TOOL, REPLY }

data class AgentLiveView(
    val replyId: String?,
    val phase: Phase,
    val flowNode: String?,
    val retry: AgentRetry?,
    val runId: String? = null,
    val output: AgentOutputKind? = null,
    val awaitingConfirmation: Boolean = false,
) {
    enum class Phase { ASSEMBLING, AWAITING_FIRST, STREAMING, TOOL_EXECUTING, AWAITING_ROUND, COMPLETED, FAILED }
}

sealed interface AgentDisplayEvent {
    val sessionId: String

    data class Started(override val sessionId: String, val replyId: String?) : AgentDisplayEvent
    data class Ended(override val sessionId: String, val replyId: String?) : AgentDisplayEvent
    data class Failed(override val sessionId: String, val message: String) : AgentDisplayEvent
    data class Parts(override val sessionId: String, val replyId: String?, val parts: List<ChatMessagePart>) : AgentDisplayEvent
    data class Stats(
        override val sessionId: String, val replyId: String?, val usage: TokenUsage, val stats: GenerationStats,
    ) : AgentDisplayEvent
}

interface AgentPresentation {
    val events: Flow<AgentDisplayEvent>
    fun running(sessionId: String): Flow<Boolean>
    fun live(sessionId: String): Flow<AgentLiveView?>
    fun observeGoal(sessionId: String): StateFlow<Goal?>
}
