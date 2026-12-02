package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.Goal
import com.mine.mio.feature.chat.composer.PendingTaskSection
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
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatUiStateProjectionTest {
    private val oldTurn = AgentLiveView(
        "a1", AgentLiveView.Phase.AWAITING_FIRST, "node-A", AgentRetry(1, 2, "busy", 100), runId = "run-A",
    )

    private class Presentation(
        turn: AgentLiveView,
        val readyB: CompletableDeferred<Unit> = CompletableDeferred(),
    ) : AgentPresentation {
        val currentTurn = MutableStateFlow<AgentLiveView?>(turn)
        override val events = emptyFlow<AgentDisplayEvent>()
        override fun running(sessionId: String) = MutableStateFlow(sessionId == "A")
            .onStart { if (sessionId == "B") readyB.await() }
        override fun live(sessionId: String) = (if (sessionId == "A") currentTurn else MutableStateFlow(null))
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
            assertTrue(projection.value.awaitingFirstToken)
            assertEquals("run-A", projection.value.activeRunId)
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
                assertNull(state.activeRunId)
                assertFalse(state.generating || state.awaitingFirstToken)
                assertNull(state.flowNode)
                assertNull(state.retrying)
            }
            job.cancel()
        }
    }

    @Test
    fun openUserQueueRemainsBoundToItsRunAcrossReplySegmentsAndExpiresOnHandoff() = runTest {
        val presentation = Presentation(oldTurn)
        val projection = uiStateProjection(
            backgroundScope, MutableStateFlow(ChatUiState(sessionId = "A")), MutableStateFlow(emptyMap()), presentation,
        )
        testScheduler.runCurrent()
        val queue = PendingTaskSection.User
        val openedPanel = queue.panelKey(projection.value.activeRunId)

        presentation.currentTurn.value = oldTurn.copy(replyId = "a2")
        testScheduler.runCurrent()
        assertEquals(openedPanel, queue.panelKey(projection.value.activeRunId))

        for (terminal in listOf(AgentLiveView.Phase.COMPLETED, AgentLiveView.Phase.FAILED)) {
            presentation.currentTurn.value = oldTurn.copy(phase = terminal)
            testScheduler.runCurrent()
            assertEquals(openedPanel, queue.panelKey(projection.value.activeRunId))
            presentation.currentTurn.value = oldTurn.copy(phase = AgentLiveView.Phase.ASSEMBLING, flowNode = "node-B")
            testScheduler.runCurrent()
            assertEquals(openedPanel, queue.panelKey(projection.value.activeRunId))
        }

        presentation.currentTurn.value = null
        testScheduler.runCurrent()
        assertNull(projection.value.activeRunId)
        assertNotEquals(openedPanel, queue.panelKey(projection.value.activeRunId))

        presentation.currentTurn.value = oldTurn.copy(runId = "run-C", replyId = "c1")
        testScheduler.runCurrent()
        assertEquals("run-C", projection.value.activeRunId)
        assertNotEquals(openedPanel, queue.panelKey(projection.value.activeRunId))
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
        assertFalse(projection.value.awaitingFirstToken)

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

    @Test
    fun awaitingFirstTokenTracksOnlyModelRequestPhaseEvenWithoutLiveReply() = runTest {
        val presentation = Presentation(oldTurn.copy(phase = AgentLiveView.Phase.ASSEMBLING))
        val projection = uiStateProjection(
            backgroundScope,
            MutableStateFlow(ChatUiState(sessionId = "A")),
            MutableStateFlow(emptyMap()),
            presentation,
        )
        testScheduler.runCurrent()
        assertFalse(projection.value.awaitingFirstToken)

        presentation.currentTurn.value = oldTurn.copy(replyId = "next-reply", phase = AgentLiveView.Phase.AWAITING_FIRST)
        testScheduler.runCurrent()
        assertTrue(projection.value.awaitingFirstToken)

        for (phase in listOf(
            AgentLiveView.Phase.STREAMING,
            AgentLiveView.Phase.TOOL_EXECUTING,
            AgentLiveView.Phase.AWAITING_ROUND,
            AgentLiveView.Phase.COMPLETED,
            AgentLiveView.Phase.FAILED,
        )) {
            presentation.currentTurn.value = oldTurn.copy(phase = phase)
            testScheduler.runCurrent()
            assertFalse(projection.value.awaitingFirstToken, "Unexpected awaiting for $phase")
        }

        presentation.currentTurn.value = null
        testScheduler.runCurrent()
        assertFalse(projection.value.awaitingFirstToken)
    }

    @Test
    fun activityLabelProjectsWithoutConflatingFlowNodeAndClearsOnSwitch() = runTest {
        val presentation = Presentation(
            AgentLiveView(
                replyId = "a1",
                phase = AgentLiveView.Phase.ASSEMBLING,
                flowNode = null,
                retry = null,
                runId = "run-A",
                activity = com.mine.mio.core.domain.session.AgentActivity(
                    hookId = "plugin.research",
                    stage = "BEFORE_TURN",
                    label = "前置检索",
                ),
            ),
        )
        val base = MutableStateFlow(ChatUiState(sessionId = "A"))
        val projection = uiStateProjection(backgroundScope, base, MutableStateFlow(emptyMap()), presentation)
        testScheduler.runCurrent()
        assertEquals("前置检索", projection.value.activityLabel)
        assertNull(projection.value.flowNode)
        assertFalse(projection.value.awaitingFirstToken)

        presentation.currentTurn.value = presentation.currentTurn.value?.copy(activity = null)
        testScheduler.runCurrent()
        assertNull(projection.value.activityLabel)

        presentation.currentTurn.value = presentation.currentTurn.value?.copy(
            activity = com.mine.mio.core.domain.session.AgentActivity("plugin.research", "AFTER_TURN", "后置处理"),
        )
        testScheduler.runCurrent()
        assertEquals("后置处理", projection.value.activityLabel)

        presentation.readyB.complete(Unit)
        base.value = ChatUiState(sessionId = "B")
        testScheduler.runCurrent()
        assertNull(projection.value.activityLabel)
    }
}
