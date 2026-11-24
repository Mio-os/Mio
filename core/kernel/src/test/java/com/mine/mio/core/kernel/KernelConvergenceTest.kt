package com.mine.mio.core.kernel

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KernelConvergenceTest {

    @Test
    fun `withSessionSuspended restores IDLE vs STOPPED, drops stale workspace events, and keeps user turns`() = runTest {
        val executed = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val kernel = AgentKernel(backgroundScope).apply {
            executor = TurnExecutor { req, _ ->
                val text = (req as TurnRequest.Send).input.filterIsInstance<ChatMessagePart.Text>().joinToString { it.content }
                executed += text
                if (text == "running") gate.await()
            }
        }
        // 会话 s1：运行中排队了用户消息 + 旧工作区后台回投
        kernel.submit(send("s1", "running"))
        runCurrent()
        assertTrue(kernel.enqueueUserInput("s1", listOf(ChatMessagePart.Text("user-queued"))))
        assertTrue(kernel.submitWorkspaceEvent(send("s1", "stale-job", RunSource.JOB).copy(workspaceBindingId = "old")))
        // 会话 s2：原本已被用户停止
        kernel.stopSession("s2")
        assertEquals(SessionMode.STOPPED, kernel.observe("s2").value.mode)

        // 切工作区：丢弃旧绑定回投，保留用户排队；退出后 s1 恢复 IDLE 自动跑 user-queued，s2 保持 STOPPED
        kernel.withSessionSuspended(setOf("s1", "s2"), staleBindingFilter = { "new" }) {}
        runCurrent()

        assertEquals(listOf("running", "user-queued"), executed)
        assertEquals(SessionMode.IDLE, kernel.observe("s1").value.mode)
        assertFalse(kernel.isSendHeld("s1"))
        assertEquals(SessionMode.STOPPED, kernel.observe("s2").value.mode)
        assertTrue(kernel.isSendHeld("s2"))
        // 新绑定回投在 s1 恢复后立刻可执行
        assertTrue(kernel.submitWorkspaceEvent(send("s1", "fresh-job", RunSource.JOB).copy(workspaceBindingId = "new")))
        runCurrent()
        assertEquals(listOf("running", "user-queued", "fresh-job"), executed)
    }

    @Test
    fun `workspace job event on stopped session enters unified mailbox without locking isBusy`() = runTest {
        val executed = mutableListOf<String>()
        val kernel = AgentKernel(backgroundScope).apply {
            executor = TurnExecutor { req, _ ->
                executed += (req as TurnRequest.Send).input.filterIsInstance<ChatMessagePart.Text>().joinToString { it.content }
            }
        }
        kernel.stopSession("s1")
        assertTrue(kernel.submitWorkspaceEvent(send("s1", "job-done", RunSource.JOB).copy(workspaceBindingId = "b1")))
        runCurrent()

        val view = kernel.observe("s1").value
        assertEquals(SessionMode.STOPPED, view.mode)
        assertFalse(view.isBusy)
        assertEquals(1, view.pendingCount)
        assertTrue(executed.isEmpty())

        kernel.resumeSession("s1")
        runCurrent()
        assertEquals(listOf("job-done"), executed)
        assertEquals(SessionMode.IDLE, kernel.observe("s1").value.mode)
    }

    @Test
    fun `runInteractive aborted by concurrent stopSession does not launch`() = runTest {
        var calls = 0
        val kernel = AgentKernel(backgroundScope).apply { executor = TurnExecutor { _, _ -> calls++ } }
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val task = async(start = CoroutineStart.UNDISPATCHED) {
            kernel.runInteractive("s1", "tok1") {
                entered.complete(Unit)
                proceed.await()
                send("s1", "hi").copy(replyId = "tok1", context = RunContext.user("s1"))
            }
        }
        entered.await()
        assertEquals(SessionMode.PREPARING, kernel.observe("s1").value.mode)
        kernel.stopSession("s1")
        proceed.complete(Unit)

        assertEquals(InteractiveResult.Rejected(RejectReason.CANCELLED_BY_STOP), task.await())
        assertEquals(SessionMode.STOPPED, kernel.observe("s1").value.mode)
        assertEquals(0, calls)
    }

    @Test
    fun `forget and destroySessions on active run cleanly purge without crashing finish`() = runTest {
        val kernel = AgentKernel(backgroundScope).apply {
            executor = TurnExecutor { _, _ -> awaitCancellation() }
        }
        val run1 = kernel.submit(send("s1", "live1"))
        val run2 = kernel.submit(send("s2", "live2"))
        runCurrent()

        // 同步 cancel + forget（原 NoSuchElementException 路径）
        kernel.cancelSession("s1")
        kernel.forget("s1")
        runCurrent()
        assertNull(kernel.getRun(run1))
        assertEquals(SessionMode.IDLE, kernel.observe("s1").value.mode)

        // 原子 destroySessions
        var afterCalled = false
        kernel.destroySessions(setOf("s2")) { afterCalled = true }
        runCurrent()
        assertTrue(afterCalled)
        assertNull(kernel.getRun(run2))
        assertEquals(SessionMode.IDLE, kernel.observe("s2").value.mode)
    }

    @Test
    fun `stale queued GOAL turn is skipped and cancelled when goal completes earlier`() = runTest {
        val executed = mutableListOf<String>()
        val gates = ArrayDeque<CompletableDeferred<Unit>>()
        val kernel = AgentKernel(backgroundScope).apply {
            executor = TurnExecutor { req, _ ->
                val text = (req as TurnRequest.Send).input.filterIsInstance<ChatMessagePart.Text>().joinToString { it.content }
                executed += text
                CompletableDeferred<Unit>().also(gates::addLast).await()
            }
        }
        kernel.goalFor("s1").set("s1", Goal("finish task", Goal.Status.ACTIVE), RunContext.user("s1"))
        kernel.submit(send("s1", "turn1"))
        runCurrent()
        val userQueued = kernel.submit(send("s1", "user-turn2"))
        val goalQueued = kernel.submit(send("s1", "[目标继续 1/5]", RunSource.GOAL))
        runCurrent()

        // turn1 结束 → 跑 user-turn2
        gates.removeFirst().complete(Unit)
        runCurrent()
        assertEquals(listOf("turn1", "user-turn2"), executed)

        // user-turn2 期间目标已完成
        kernel.goalFor("s1").set("s1", Goal("finish task", Goal.Status.COMPLETED))
        gates.removeFirst().complete(Unit)
        runCurrent()

        assertEquals(listOf("turn1", "user-turn2"), executed)
        assertEquals(RunState.COMPLETED, kernel.getRun(userQueued)?.state)
        assertEquals(RunState.CANCELLED, kernel.getRun(goalQueued)?.state)
        assertEquals(SessionMode.IDLE, kernel.observe("s1").value.mode)
    }

    private fun send(sid: String, text: String, source: RunSource = RunSource.USER) =
        TurnRequest.Send(sid, listOf(ChatMessagePart.Text(text)), source)
}
