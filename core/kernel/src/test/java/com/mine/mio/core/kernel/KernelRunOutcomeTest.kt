package com.mine.mio.core.kernel

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class KernelRunOutcomeTest {
    @Test
    fun `a stuck cancellation times out and keeps the configuration mutation from running`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        kernel.executor = TurnExecutor { _, _ ->
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { delay(6_000) }
            }
        }
        val id = kernel.submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("request"))))
        runCurrent()
        var updated = false
        val failure = runCatching { kernel.withSessionSuspended(setOf("s")) { updated = true } }.exceptionOrNull()
        assertEquals("等待会话停止超时", failure?.message)
        assertEquals(false, updated)
        assertEquals(RunState.CANCELLED, kernel.awaitRun(id)?.state)
        kernel.withSessionSuspended(setOf("s")) { updated = true }
        assertEquals(true, updated)
    }

    @Test
    fun `reported failure and skipped work are distinct from a committed reply`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        val ended = mutableListOf<KernelEvent.TurnEnded>()
        val failures = mutableListOf<KernelEvent.TurnFailed>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            kernel.events.collect { event ->
                if (event is KernelEvent.TurnEnded) ended += event
                if (event is KernelEvent.TurnFailed) failures += event
            }
        }
        kernel.executor = TurnExecutor { request, listener ->
            when (request.sessionId) {
                "failed" -> listener.onTurnFailed("model unavailable")
                "skipped" -> listener.onRunSkipped("WORKSPACE_CHANGED", "binding changed")
                else -> listener.onResult("reply")
            }
        }

        suspend fun run(sessionId: String) = kernel.awaitRun(
            kernel.submit(TurnRequest.Send(sessionId, listOf(ChatMessagePart.Text("request")))),
        )!!

        val failed = run("failed")
        assertEquals(RunState.FAILED, failed.state)
        assertEquals(failed.runId, failures.single().runId)
        val skipped = run("skipped")
        assertEquals(RunState.SKIPPED, skipped.state)
        assertEquals("WORKSPACE_CHANGED", skipped.failureCode)
        assertEquals(skipped.runId, failures.last().runId)
        val completed = run("completed")
        assertEquals(RunState.COMPLETED, completed.state)
        assertEquals("reply", completed.resultMessageId)
        assertEquals(listOf("failed", "skipped", "completed"), ended.map { it.reason })
        assertEquals("reply", ended.last().messageId)
    }
}
