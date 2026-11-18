package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.session.AgentLiveView.Phase
import com.mine.minechat.core.domain.session.AgentPresentation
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
    val running = session.flatMapLatest { sid -> sid?.let(presentation::running) ?: flowOf(false) }
    val runningTurn = session.flatMapLatest { sid -> sid?.let(presentation::live) ?: flowOf(null) }
    return combine(base, live, running, runningTurn) { state, replies, generating, turn ->
        val reply = turn?.replyId?.let(replies::get) ?: replies.liveFor(state.sessionId)
        state.copy(
            messages = if (state.newerCount == 0) state.messages.withLive(reply) else state.messages,
            liveReplyId = reply?.replyId.takeIf { state.newerCount == 0 },
            generating = generating,
            awaitingFirstToken = reply != null &&
                (turn?.phase == null || turn.phase == Phase.ASSEMBLING || turn.phase == Phase.AWAITING_FIRST),
            awaitingRound = reply != null && turn?.phase == Phase.AWAITING_ROUND,
            flowNode = turn?.flowNode,
            retrying = turn?.retry,
        )
    }.stateIn(scope, SharingStarted.Eagerly, base.value)
}
