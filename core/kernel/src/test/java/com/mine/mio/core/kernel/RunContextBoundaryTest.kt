package com.mine.mio.core.kernel

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class RunContextBoundaryTest {
    @TempDir
    lateinit var dir: java.io.File

    @Test
    fun `inbox recovery retains data but strips in-memory grants and user action markers`() = runTest {
        val store = FileKernelStore(dir, backgroundScope, kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        val parts = listOf(ChatMessagePart.Text("retained"))
        store.saveInbox("s", listOf(com.mine.mio.core.agent.PendingInput("receipt", com.mine.mio.core.agent.PendingKind.RECEIPT,
            "retained", com.mine.mio.core.agent.pendingInputMessage(parts), parts, RunSource.SUBAGENT,
            context = RunContext.user("s").copy(authority = RunAuthority("s", "chain", RunAuthority.Role.DELEGATED, "fake-grant")))))
        runCurrent()
        val restored = store.load().inboxes.getValue("s").single()
        assertEquals(parts, restored.parts)
        assertNull(restored.context.authority)
        assertFalse(restored.context.userInitiated)
        assertFalse(dir.walkTopDown().filter { it.isFile }.any { "fake-grant" in it.readText() })
    }

    @Test
    fun `mixed receipt authorities drain compatible prefixes without union or reordering`() = runTest {
        val started = mutableListOf<TurnRequest.Send>()
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val kernel = AgentKernel(backgroundScope).apply {
            executor = TurnExecutor { request, listener ->
                started += request as TurnRequest.Send
                listener.onReceiptsPersisted()
                CompletableDeferred<Unit>().also { gates += it }.await()
            }
        }
        val interactive = RunContext.user("s").continuation()
        kernel.submit(send("parent", interactive))
        runCurrent()
        for ((n, ctx) in listOf(1 to interactive, 2 to interactive, 3 to RunContext(), 4 to interactive)) {
            kernel.postSubagentReceipt(AgentEvent("child$n", "s", AgentEvent.Kind.FINISHED, "result$n",
                AgentEvent.Source.SUBAGENT, context = ctx), "execution$n")
        }
        gates.last().complete(Unit); runCurrent()
        assertEquals(listOf("result1", "result2"), started.last().receipts.map { it.preview })
        assertEquals(interactive, started.last().context)
        gates.last().complete(Unit); runCurrent()
        assertEquals(listOf("result3"), started.last().receipts.map { it.preview })
        assertNull(started.last().context.authority)
        gates.last().complete(Unit); runCurrent()
        assertEquals(listOf("result4"), started.last().receipts.map { it.preview })
        assertEquals(interactive, started.last().context)
    }

    @Test
    fun `source USER and interactive receipts cannot release Stop without a reserved user send`() = runTest {
        var calls = 0
        val kernel = AgentKernel(backgroundScope).apply {
            executor = TurnExecutor { _, listener -> calls++; listener.onReceiptsPersisted() }
        }
        kernel.stopSession("s")
        kernel.submit(send("forged", RunContext()))
        kernel.postSubagentReceipt(AgentEvent("child", "s", AgentEvent.Kind.FINISHED, "result",
            AgentEvent.Source.SUBAGENT, context = RunContext.user("s").continuation()), "execution")
        runCurrent()
        assertTrue(kernel.isSendHeld("s"))
        assertEquals(0, calls)
        assertTrue(kernel.reserveUserSend("s", "resume"))
        kernel.submitReservedSend(send("resume", RunContext.user("s")).copy(replyId = "resume"), "resume")
        runCurrent()
        assertFalse(kernel.isSendHeld("s"))
        assertEquals(2, calls)
    }

    @Test
    fun `recovered goal has no authority until a real user resumes`() = runTest {
        val kernel = AgentKernel(backgroundScope).apply { executor = TurnExecutor { _, _ -> } }
        val access = kernel.goalFor("s")
        access.set("s", Goal("old goal"))
        var resumed = 0
        val host = object : com.mine.mio.core.domain.harness.GoalContinuationHost {
            override fun isSendHeld(sessionId: String) = kernel.isSendHeld(sessionId)
            override fun goalFor(sessionId: String) = kernel.goalFor(sessionId)
            override fun submitGoalTurn(sessionId: String, parts: List<ChatMessagePart>, context: RunContext): Boolean {
                resumed++
                return true
            }
        }
        com.mine.mio.core.domain.harness.GoalRoundDriverPlugin.checkAndAdvance(host, "s")
        assertEquals(0, resumed)
        kernel.submit(send("new user", RunContext.user("s")))
        runCurrent()
        com.mine.mio.core.domain.harness.GoalRoundDriverPlugin.checkAndAdvance(host, "s")
        assertEquals(1, resumed)
        assertNotNull(access.context("s"))
    }

    @Test
    fun `wire data never transports interactive authority or the user resume marker`() {
        val request = send("input", RunContext.user("s"))
        val json = checkNotNull(com.mine.mio.core.kernel.wire.KernelWire.encodeRequest(request))
        val decoded = checkNotNull(com.mine.mio.core.kernel.wire.KernelWire.decodeRequest(json))
        assertNull(decoded.context.authority)
        assertFalse(decoded.context.userInitiated)
    }

    @Test
    fun `unreserved submitIfIdle rejects held session without queuing and reserved regenerate releases Stop`() = runTest {
        var calls = 0
        val kernel = AgentKernel(backgroundScope).apply {
            executor = TurnExecutor { _, _ -> calls++ }
        }
        kernel.stopSession("s")
        val regen = TurnRequest.Regenerate("s", "u1", replyId = "r1", assistantId = "a", context = RunContext.user("s"))
        assertNull(kernel.tryStartIfIdle(regen))
        assertEquals(SessionState.IDLE, kernel.observe("s").value.state)
        assertTrue(kernel.isSendHeld("s"))
        assertEquals(0, calls)

        assertTrue(kernel.reserveUserSend("s", "r2"))
        val run = checkNotNull(kernel.submitReservedSend(regen.copy(replyId = "r2"), "r2"))
        runCurrent()
        assertFalse(kernel.isSendHeld("s"))
        assertEquals(RunState.COMPLETED, kernel.getRun(run)?.state)
        assertEquals(SessionState.IDLE, kernel.observe("s").value.state)
        assertEquals(1, calls)
    }

    private fun send(text: String, context: RunContext) = TurnRequest.Send("s", listOf(ChatMessagePart.Text(text)), context = context)
}
