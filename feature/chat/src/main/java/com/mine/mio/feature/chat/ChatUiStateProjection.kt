package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentLiveView.Phase
import com.mine.mio.core.domain.session.AgentPresentation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
internal fun uiStateProjection(
    scope: CoroutineScope,
    base: MutableStateFlow<ChatUiState>,
    live: MutableStateFlow<Map<String, LiveGeneration>>,
    presentation: AgentPresentation,
): StateFlow<ChatUiState> {
    val session = base.map { it.sessionId }.distinctUntilChanged()
    val runningSession = session.flatMapLatest { sid ->
        if (sid == null) flowOf(null) else presentation.running(sid).map { running -> sid.takeIf { running } }
    }
    val runningTurn = session.flatMapLatest { sid ->
        if (sid == null) flowOf(null) else presentation.live(sid).map { turn -> turn?.let { sid to it } }
    }
    var sourceMessages = base.value.messages
    var displayedReply: LiveGeneration? = null
    var displayedRunId: String? = null
    var messages = sourceMessages
    return combine(base, live, runningSession, runningTurn) { state, replies, busySession, observedTurn ->
        // 切壳先于新会话订阅送达时，只叠加同一会话已经到达的数据。
        val turn = observedTurn?.takeIf { it.first == state.sessionId }?.second
        val reply = turn?.replyId?.let(replies::get) ?: replies.liveFor(state.sessionId)
        val visibleReply = reply.takeIf { state.newerCount == 0 }
        val activeRunId = turn?.runId
        if (sourceMessages !== state.messages || displayedReply !== visibleReply || displayedRunId != activeRunId) {
            sourceMessages = state.messages
            displayedReply = visibleReply
            displayedRunId = activeRunId
            messages = sourceMessages.withLive(visibleReply, activeRunId)
        }
        state.copy(
            messages = messages,
            liveReplyId = visibleReply?.replyId,
            activeRunId = turn?.runId,
            generating = busySession != null && busySession == state.sessionId,
            awaitingFirstToken = reply != null &&
                (turn?.phase == null || turn.phase == Phase.ASSEMBLING || turn.phase == Phase.AWAITING_FIRST),
            awaitingRound = reply != null && turn?.phase == Phase.AWAITING_ROUND,
            flowNode = turn?.flowNode,
            retrying = turn?.retry,
        )
    }.stateIn(scope, SharingStarted.Eagerly, base.value)
}
