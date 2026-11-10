package com.mine.minechat.core.kernel

import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.PendingKind
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PromptMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 启动对账测试：未收尾 run → INTERRUPTED（不自动续跑），inbox 恢复。
class KernelRecoveryTest {

    private class FakeStore(var snapshot: KernelSnapshot) : KernelStore {
        val saved = mutableListOf<RunRecord>()
        override suspend fun load(): KernelSnapshot = snapshot
        override fun saveRun(record: RunRecord) {
            saved += record
        }

        override fun saveInbox(sessionId: String, items: List<PendingInput>) = Unit
    }

    // 挂起直到 release 的假执行体（不得被自动续跑调到）。
    private class GateExecutor : TurnExecutor {
        var requests = 0
        val gate = CompletableDeferred<Unit>()
        override suspend fun execute(request: TurnRequest, listener: AgentLoopListener) {
            requests++
            gate.await()
        }
    }

    private fun kernel(scope: CoroutineScope, store: KernelStore, gate: GateExecutor) =
        AgentKernel(scope, store).also { it.executor = gate }

    private fun run(id: String, sid: String, state: RunState) =
        RunRecord(RunId(id), sid, RunSource.USER, state, 1L, turn = 1, step = 1)

    private fun pending(id: String) = PendingInput(
        id = id,
        kind = PendingKind.TURN,
        preview = "排队-$id",
        message = PromptMessage("user", listOf("排队-$id")),
    )

    @Test
    fun `未收尾 run 标中断且不起执行`() = runTest {
        val store = FakeStore(
            KernelSnapshot(
                runs = listOf(run("r1", "s1", RunState.RUNNING), run("r2", "s1", RunState.QUEUED)),
                inboxes = mapOf("s1" to listOf(pending("t1"))),
            ),
        )
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, store, gate)

        kernel.recover()
        runCurrent()

        val states = kernel.runs().filter { it.sessionId == "s1" }.map { it.state }.toSet()
        assertEquals(setOf(RunState.INTERRUPTED), states, "RUNNING/QUEUED 都要标中断")
        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state)
        assertTrue(kernel.observe("s1").value.interrupted)
        assertEquals(0, gate.requests, "不得自动续跑")
        assertTrue(store.saved.any { it.state == RunState.INTERRUPTED }, "对账结果要回写")
    }

    @Test
    fun `inbox 恢复且只恢复一次`() = runTest {
        val store = FakeStore(KernelSnapshot(emptyList(), mapOf("s1" to listOf(pending("t1"), pending("t2")))))
        val kernel = kernel(backgroundScope, store, GateExecutor())

        kernel.recover()
        kernel.recover() // 幂等
        runCurrent()

        assertEquals(listOf("排队-t1", "排队-t2"), kernel.inboxFor("s1").turns.value.map { it.preview })
        assertEquals("t1", kernel.inboxFor("s1").takeNext()?.id)
        assertEquals(1, kernel.inboxFor("s1").turns.value.size)
    }

    @Test
    fun `新一轮 submit 清除中断标记`() = runTest {
        val store = FakeStore(KernelSnapshot(listOf(run("r1", "s1", RunState.RUNNING)), emptyMap()))
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, store, gate)

        kernel.recover()
        assertTrue(kernel.observe("s1").value.interrupted)

        kernel.submit(TurnRequest.Send("s1", listOf(ChatMessagePart.Text("hi"))))
        runCurrent()
        assertFalse(kernel.observe("s1").value.interrupted)
        assertEquals(SessionState.RUNNING, kernel.observe("s1").value.state)
    }
}
