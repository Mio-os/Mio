package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SubagentSettlement
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.RunContext
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RequiredChildSettlementTest {
    private val parent = RunContext.user("parent")
    private val results = mutableListOf<SessionTurnResult>()
    private val child = TurnRequest.Subagent("s1", SessionTurnRequest(
        "s1", listOf(ChatMessagePart.Text("查证")), parentContinuation = parent.continuation(),
        requiredParentSessionId = "parent", onFinished = { results.add(it) },
    ))

    private fun TurnStack.start(): RunId {
        kernel.cancelSessionAndHold("parent")
        return checkNotNull(kernel.submitIfIdle(child))
    }

    private fun TurnStack.checkDelivery(id: RunId, state: RunState, status: SessionTurnResult.Status, text: String) {
        assertEquals(state, kernel.getRun(id)?.state)
        assertEquals(status, results.single().status)
        val item = kernel.inboxFor("parent").pending.value.single()
        assertEquals(SubagentSettlement.receiptId("s1", id.value), item.id)
        assertEquals(parent.continuation(), item.context)
        assertTrue(text in item.message.texts.single(), item.message.texts.toString())
    }

    @Test fun completedChildDeliversItsActualResultOnce() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(listOf(ChatStreamEvent.TextDelta("核实结果"), ChatStreamEvent.Done())))
        val id = stack.start()
        runCurrent()
        stack.checkDelivery(id, RunState.COMPLETED, SessionTurnResult.Status.COMPLETED, "核实结果")
    }

    @Test fun cancellationBeforeFirstDispatchStillSettlesAndReleasesTheChild() = runTest {
        val stack = buildTurnStack(backgroundScope, emptyList())
        val id = stack.start()
        assertTrue(stack.kernel.cancel(id))
        runCurrent()
        assertTrue(stack.messages.rows.isEmpty())
        stack.checkDelivery(id, RunState.CANCELLED, SessionTurnResult.Status.ABORTED, "已停止")
    }

    @Test fun preparationFailureReachesTheParentWithItsCause() = runTest {
        val stack = buildTurnStack(backgroundScope, emptyList())
        stack.messages.failUserAppendAtSize = 0
        val id = stack.start()
        runCurrent()
        stack.checkDelivery(id, RunState.FAILED, SessionTurnResult.Status.FAILED, "injected append failure")
    }

    @Test fun deletedChildStillReportsToTheParentThatRequestedItsResult() = runTest {
        val stack = buildTurnStack(backgroundScope, emptyList())
        val id = stack.start()
        stack.sessions.delete("s1")
        runCurrent()
        stack.checkDelivery(id, RunState.FAILED, SessionTurnResult.Status.FAILED, "子代理会话已不存在")
    }

    @Test fun reservedChildCannotAcceptADependencyAndLeaveItQueued() = runTest {
        val stack = buildTurnStack(backgroundScope, emptyList())
        assertTrue(stack.kernel.reserveUserSend("s1", "other"))
        assertNull(stack.kernel.submitIfIdle(child))
        assertTrue(stack.kernel.runs().isEmpty())
    }
}
