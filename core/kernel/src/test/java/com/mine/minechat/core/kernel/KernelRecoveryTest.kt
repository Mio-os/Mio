package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoop
import com.mine.minechat.core.agent.AgentPorts
import com.mine.minechat.core.agent.AgentRunResult
import com.mine.minechat.core.agent.AgentSessionInfo
import com.mine.minechat.core.agent.AgentStepResult
import com.mine.minechat.core.agent.AgentToolsResult
import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.PendingKind
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** P2·T2.2：启动对账——未收尾 run → INTERRUPTED（不自动续跑），inbox 恢复。 */
class KernelRecoveryTest {

    private class FakeStore(var snapshot: KernelSnapshot) : KernelStore {
        val saved = mutableListOf<RunRecord>()
        override suspend fun load(): KernelSnapshot = snapshot
        override fun saveRun(record: RunRecord) {
            saved += record
        }

        override fun saveInbox(sessionId: String, items: List<PendingInput>) = Unit
    }

    private class GatePorts : AgentPorts<String> {
        val gate = CompletableDeferred<Unit>()
        var requests = 0
        override suspend fun assemble(step: Int, input: String): List<PromptMessage> =
            listOf(PromptMessage("user", listOf(input)))

        override suspend fun request(step: Int, messages: List<PromptMessage>): AgentStepResult {
            requests++
            gate.await()
            return AgentStepResult("ok")
        }

        override suspend fun executeTools(step: Int, calls: List<ToolCall>) = AgentToolsResult(emptyList(), 0)
        override suspend fun finish(result: AgentRunResult) = Unit
    }

    private fun kernel(scope: CoroutineScope, store: KernelStore, ports: GatePorts) = AgentKernel(
        scope = scope,
        loops = { request, listener ->
            AgentLoop(ports, AgentSessionInfo(request.sessionId, "a1", "m"), listener = listener)
        },
        store = store,
    )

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
        val ports = GatePorts()
        val kernel = kernel(backgroundScope, store, ports)

        kernel.recover()
        runCurrent()

        val states = kernel.runs().filter { it.sessionId == "s1" }.map { it.state }.toSet()
        assertEquals(setOf(RunState.INTERRUPTED), states, "RUNNING/QUEUED 都要标中断")
        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state)
        assertTrue(kernel.observe("s1").value.interrupted)
        assertEquals(0, ports.requests, "不得自动续跑")
        assertTrue(store.saved.any { it.state == RunState.INTERRUPTED }, "对账结果要回写")
    }

    @Test
    fun `inbox 恢复且只恢复一次`() = runTest {
        val store = FakeStore(KernelSnapshot(emptyList(), mapOf("s1" to listOf(pending("t1"), pending("t2")))))
        val kernel = kernel(backgroundScope, store, GatePorts())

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
        val ports = GatePorts()
        val kernel = kernel(backgroundScope, store, ports)

        kernel.recover()
        assertTrue(kernel.observe("s1").value.interrupted)

        kernel.submit(RunRequest("s1", "hi"))
        runCurrent()
        assertFalse(kernel.observe("s1").value.interrupted)
        assertEquals(SessionState.RUNNING, kernel.observe("s1").value.state)
    }
}
