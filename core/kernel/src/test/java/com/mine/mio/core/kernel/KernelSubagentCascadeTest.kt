package com.mine.mio.core.kernel

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KernelSubagentCascadeTest {

    @Test
    fun `父会话 stopSession 级联取消默认子代理但保留 detach 子代理`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val kernel = AgentKernel(scope)
            val parentStarted = CompletableDeferred<Unit>()
            val childCascadeStarted = CompletableDeferred<Unit>()
            val childDetachedStarted = CompletableDeferred<Unit>()
            val releaseDetached = CompletableDeferred<Unit>()
            val cascadeCancelled = AtomicBoolean(false)
            val detachedCancelled = AtomicBoolean(false)

            kernel.executor = TurnExecutor { request, listener ->
                when (request.sessionId) {
                    "parent" -> {
                        parentStarted.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            listener.onTurnAborted()
                        }
                    }
                    "child-cascade" -> {
                        childCascadeStarted.complete(Unit)
                        try {
                            awaitCancellation()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            cascadeCancelled.set(true)
                            listener.onTurnAborted()
                            throw e
                        }
                    }
                    "child-detached" -> {
                        childDetachedStarted.complete(Unit)
                        try {
                            releaseDetached.await()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            detachedCancelled.set(true)
                            throw e
                        }
                    }
                }
            }

            val parentRun = kernel.submit(
                TurnRequest.Send("parent", listOf(ChatMessagePart.Text("hi")), RunSource.USER, context = RunContext.user("parent")),
            )
            val cascadeRun = kernel.submit(
                TurnRequest.Subagent(
                    sessionId = "child-cascade",
                    spec = SessionTurnRequest(
                        sessionId = "child-cascade",
                        input = listOf(ChatMessagePart.Text("task1")),
                        parentSessionId = "parent",
                        cascadeStopWithParent = true,
                    ),
                ),
            )
            val detachedRun = kernel.submit(
                TurnRequest.Subagent(
                    sessionId = "child-detached",
                    spec = SessionTurnRequest(
                        sessionId = "child-detached",
                        input = listOf(ChatMessagePart.Text("task2")),
                        parentSessionId = "parent",
                        cascadeStopWithParent = false,
                    ),
                ),
            )

            withTimeout(5_000) {
                parentStarted.await()
                childCascadeStarted.await()
                childDetachedStarted.await()
            }

            kernel.stopSession("parent")

            withTimeout(5_000) {
                kernel.await(parentRun)
                kernel.await(cascadeRun)
            }

            assertTrue(cascadeCancelled.get())
            assertEquals(RunState.CANCELLED, kernel.getRun(cascadeRun)?.state)
            assertFalse(detachedCancelled.get())
            assertEquals(RunState.RUNNING, kernel.getRun(detachedRun)?.state)

            releaseDetached.complete(Unit)
            withTimeout(5_000) { kernel.await(detachedRun) }
            assertEquals(RunState.COMPLETED, kernel.getRun(detachedRun)?.state)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `停止后用户续发标记 resumed 供首步触发 RESUME 钩子`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val kernel = AgentKernel(scope)
            val started = CompletableDeferred<Unit>()
            val sawResumed = CompletableDeferred<Boolean>()
            var first = true
            kernel.executor = TurnExecutor { request, listener ->
                val send = request as TurnRequest.Send
                if (first) {
                    first = false
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        listener.onTurnAborted()
                    }
                } else {
                    sawResumed.complete(send.resumed)
                }
            }
            val r1 = kernel.submit(
                TurnRequest.Send("s1", listOf(ChatMessagePart.Text("1")), RunSource.USER, context = RunContext.user("s1")),
            )
            withTimeout(5_000) { started.await() }
            kernel.stopSession("s1")
            withTimeout(5_000) { kernel.await(r1) }

            val r2Result = kernel.runInteractive("s1", "reply-2") {
                TurnRequest.Send(
                    sessionId = "s1",
                    input = listOf(ChatMessagePart.Text("2")),
                    source = RunSource.USER,
                    replyId = "reply-2",
                    context = RunContext.user("s1"),
                )
            }
            val r2 = (r2Result as InteractiveResult.Started).runId
            withTimeout(5_000) { kernel.await(r2) }
            assertTrue(withTimeout(5_000) { sawResumed.await() })
        } finally {
            scope.cancel()
        }
    }
}
