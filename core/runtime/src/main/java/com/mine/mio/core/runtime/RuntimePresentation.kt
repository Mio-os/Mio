package com.mine.mio.core.runtime

import com.mine.mio.core.domain.session.ActiveBackgroundRun
import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.kernel.SessionMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull

class RuntimePresentation(
    runtime: AgentRuntime,
    private val awaitingConfirmation: (String) -> Flow<Boolean> = { flowOf(false) },
    override val activeAutomationRuns: StateFlow<List<ActiveBackgroundRun>> = MutableStateFlow(emptyList()),
) : AgentPresentation {
    private val kernel = runtime.kernel

    override val events = kernel.events.mapNotNull { event ->
        val session = event.sessionId
        when (event) {
            is KernelEvent.TurnStarted -> AgentDisplayEvent.Started(session, event.replyId)
            is KernelEvent.TurnEnded -> AgentDisplayEvent.Ended(session, event.replyId ?: event.messageId)
            is KernelEvent.TurnFailed -> AgentDisplayEvent.Failed(session, event.message)
            is KernelEvent.PartsSnapshot -> AgentDisplayEvent.Parts(session, event.replyId, event.parts)
            is KernelEvent.LiveStats -> AgentDisplayEvent.Stats(session, event.replyId, event.usage, event.stats)
            else -> null
        }
    }

    override fun running(sessionId: String) =
        kernel.observe(sessionId).map { it.mode == SessionMode.RUNNING || it.mode == SessionMode.STOPPING }.distinctUntilChanged()

    override fun live(sessionId: String) = combine(kernel.liveFor(sessionId), awaitingConfirmation(sessionId)) { value, waiting ->
        value?.let {
            AgentLiveView(
                replyId = it.replyId,
                phase = AgentLiveView.Phase.valueOf(it.phase.name),
                flowNode = it.flowNode,
                retry = it.retry?.let { retry -> AgentRetry(retry.attempt, retry.maxAttempts, retry.reason, retry.delayMs) },
                runId = it.runId.value,
                output = it.output,
                awaitingConfirmation = waiting,
            )
        }
    }

    override fun observeGoal(sessionId: String) = kernel.observeGoal(sessionId)
}
