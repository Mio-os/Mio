package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.session.AgentDisplayEvent
import com.mine.minechat.core.domain.session.AgentLiveView
import com.mine.minechat.core.domain.session.AgentPresentation
import com.mine.minechat.core.domain.session.AgentRetry
import com.mine.minechat.core.model.Goal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatUiStateProjectionTest {
    private val oldTurn = AgentLiveView("a1", AgentLiveView.Phase.AWAITING_ROUND, "node-A", AgentRetry(1, 2, "busy", 100))

    private class Presentation(
        val turn: AgentLiveView,
        val readyB: CompletableDeferred<Unit> = CompletableDeferred(),
    ) : AgentPresentation {
        override val events = emptyFlow<AgentDisplayEvent>()
        override fun running(sessionId: String) = MutableStateFlow(sessionId == "A")
            .onStart { if (sessionId == "B") readyB.await() }
        override fun live(sessionId: String) = MutableStateFlow(turn.takeIf { sessionId == "A" })
            .onStart { if (sessionId == "B") readyB.await() }
        override fun observeGoal(sessionId: String) = MutableStateFlow<Goal?>(null)
    }

    @Test
    fun switchingSessionsNeverMixesOldReplyOrControlsIntoNewState() = runTest {
        for (slow in listOf(false, true)) {
            val presentation = Presentation(oldTurn)
            if (!slow) presentation.readyB.complete(Unit)
            val base = MutableStateFlow(ChatUiState(sessionId = "A"))
            val registry = MutableStateFlow(mapOf("a1" to LiveGeneration("a1", "A")))
            val projection = uiStateProjection(backgroundScope, base, registry, presentation)
            val seen = mutableListOf<ChatUiState>()
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { projection.collect(seen::add) }
            testScheduler.runCurrent()
            assertTrue(projection.value.awaitingRound)
            assertEquals("a1", projection.value.messages.single().id)

            base.value = ChatUiState(sessionId = "B")
            testScheduler.runCurrent()
            assertEquals("B", projection.value.sessionId)
            presentation.readyB.complete(Unit)
            testScheduler.runCurrent()
            val newStates = seen.filter { it.sessionId == "B" }
            assertTrue(newStates.isNotEmpty())
            for (state in newStates) {
                assertTrue(state.messages.isEmpty(), "B received ${state.messages.map { it.id }} (slow=$slow)")
                assertNull(state.liveReplyId)
                assertFalse(state.generating || state.awaitingFirstToken || state.awaitingRound)
                assertNull(state.flowNode)
                assertNull(state.retrying)
            }
            job.cancel()
        }
    }

    @Test
    fun unsavedSlotAndAttachedSessionKeepTheirOwnRegisteredReply() = runTest {
        val presentation = Presentation(oldTurn)
        val base = MutableStateFlow(ChatUiState(sessionId = "A"))
        val registry = MutableStateFlow(mapOf("a1" to LiveGeneration("a1", "A"), "b1" to LiveGeneration("b1")))
        val projection = uiStateProjection(backgroundScope, base, registry, presentation)
        testScheduler.runCurrent()
        base.value = ChatUiState()
        testScheduler.runCurrent()
        assertEquals("b1", projection.value.messages.single().id)
        assertTrue(projection.value.awaitingFirstToken)

        base.value = ChatUiState(sessionId = "B")
        registry.value = registry.value + ("b1" to LiveGeneration("b1", "B"))
        testScheduler.runCurrent()
        assertEquals("b1", projection.value.liveReplyId)
        val displayed = projection.value.messages
        base.value = base.value.copy(draft = "new draft")
        testScheduler.runCurrent()
        assertSame(displayed, projection.value.messages)
        presentation.readyB.complete(Unit)
        base.value = base.value.copy(newerCount = 2)
        testScheduler.runCurrent()
        assertNull(projection.value.liveReplyId)
        assertTrue(projection.value.messages.isEmpty())
    }
}
