package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoop
import com.mine.minechat.core.agent.AgentPorts
import com.mine.minechat.core.agent.AgentRunResult
import com.mine.minechat.core.agent.AgentSessionInfo
import com.mine.minechat.core.agent.AgentStepResult
import com.mine.minechat.core.agent.AgentToolsResult
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 内核调度 9 例：runId / 同会话排队 / 自动续跑 / 取消（在飞+排队）/ 未知 id / 跨会话并行 / turn+step 可见 / 来源透传。 */
class KernelApiTest {

    /** 可闸住的假端口：request 挂起直到 [release]，用于观察"正在跑"。 */
    private class GatePorts : AgentPorts<String> {
        val gate = CompletableDeferred<Unit>()
        var requests = 0
        override suspend fun assemble(step: Int, input: String): List<PromptMessage> =
            listOf(PromptMessage("user", listOf(input)))
        override suspend fun request(step: Int, messages: List<PromptMessage>): AgentStepResult {
            requests++
            gate.await()
            return AgentStepResult("done")
        }
        override suspend fun executeTools(step: Int, calls: List<ToolCall>) = AgentToolsResult(emptyList(), 0)
        override suspend fun finish(result: AgentRunResult) = Unit
    }

    private fun factory(ports: GatePorts) = LoopFactory<String> { request, listener ->
        AgentLoop(ports, AgentSessionInfo(request.sessionId, "a1", "m"), listener = listener)
    }

    @Test
    fun `submit 返回 runId 且会话进入 RUNNING`() = runTest {
        val ports = GatePorts()
        val kernel = AgentKernel(backgroundScope, factory(ports))

        val id = kernel.submit(RunRequest("s1", "hi"))
        runCurrent()

        assertTrue(id.value.isNotBlank())
        assertEquals(SessionState.RUNNING, kernel.observe("s1").value.state)
        assertEquals(id, kernel.observe("s1").value.activeRunId)
        assertEquals(1, ports.requests)
    }

    @Test
    fun `同会话第二次提交排队而不并发`() = runTest {
        val ports = GatePorts()
        val kernel = AgentKernel(backgroundScope, factory(ports))

        kernel.submit(RunRequest("s1", "first"))
        runCurrent()
        val second = kernel.submit(RunRequest("s1", "second"))
        runCurrent()

        assertEquals(1, ports.requests, "第二个不应并发执行")
        // 语义：有在飞 = RUNNING；queued 只是"后面还排着几条"，不改变会话状态
        assertEquals(SessionState.RUNNING, kernel.observe("s1").value.state)
        assertEquals(1, kernel.observe("s1").value.queued)
        assertEquals(RunState.QUEUED, kernel.runs().first { it.runId == second }.state)
    }

    @Test
    fun `前一轮结束后排队项自动开跑`() = runTest {
        val ports = GatePorts()
        val kernel = AgentKernel(backgroundScope, factory(ports))

        kernel.submit(RunRequest("s1", "first"))
        runCurrent()
        kernel.submit(RunRequest("s1", "second"))
        runCurrent()

        ports.gate.complete(Unit)
        runCurrent()
        // 第二个也会挂在同一个 gate 上（已 complete），故两个都跑完
        assertEquals(2, ports.requests)
        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state)
    }

    @Test
    fun `取消在飞的 run：状态回 IDLE 且标记 CANCELLED`() = runTest {
        val ports = GatePorts()
        val kernel = AgentKernel(backgroundScope, factory(ports))

        val id = kernel.submit(RunRequest("s1", "hi"))
        runCurrent()

        assertTrue(kernel.cancel(id))
        runCurrent()

        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state)
        assertEquals(RunState.CANCELLED, kernel.runs().first { it.runId == id }.state)
    }

    @Test
    fun `取消排队中的 run：从队列摘除`() = runTest {
        val ports = GatePorts()
        val kernel = AgentKernel(backgroundScope, factory(ports))

        kernel.submit(RunRequest("s1", "first"))
        runCurrent()
        val queued = kernel.submit(RunRequest("s1", "second"))
        runCurrent()

        assertTrue(kernel.cancel(queued))
        runCurrent()
        assertEquals(0, kernel.observe("s1").value.queued)
        assertEquals(RunState.CANCELLED, kernel.runs().first { it.runId == queued }.state)
    }

    @Test
    fun `取消未知 runId 返回 false`() = runTest {
        val kernel = AgentKernel(backgroundScope, factory(GatePorts()))
        assertTrue(!kernel.cancel(RunId("nope")))
        assertNull(kernel.cancelSession("no-such-session"))
    }

    @Test
    fun `observe 反映在飞 run 的 turn 与 step`() = runTest {
        val ports = GatePorts()
        val kernel = AgentKernel(backgroundScope, factory(ports))

        val id = kernel.submit(RunRequest("s1", "hi"))
        runCurrent()

        // T1.5：内核在 step 边界就拿到事实（不是等 run 结束）
        assertEquals(1, kernel.observe("s1").value.activeTurn)
        assertEquals(1, kernel.observe("s1").value.activeStep)
        assertEquals(RunSource.USER, kernel.observe("s1").value.activeSource)

        ports.gate.complete(Unit)
        runCurrent()

        assertEquals(0, kernel.observe("s1").value.activeTurn, "空闲后不残留 turn")
        assertEquals(1, kernel.runs().first { it.runId == id }.step, "RunRecord 保留终局步号（P2 落盘用）")
    }

    @Test
    fun `RunSource 透传到 SessionView 与 RunRecord`() = runTest {
        val ports = GatePorts()
        val kernel = AgentKernel(backgroundScope, factory(ports))

        val id = kernel.submit(RunRequest("s1", "hi", RunSource.SCHEDULE))
        runCurrent()

        assertEquals(RunSource.SCHEDULE, kernel.observe("s1").value.activeSource)
        assertEquals(RunSource.SCHEDULE, kernel.runs().first { it.runId == id }.source)
    }

    @Test
    fun `跨会话并行：两个会话同时 RUNNING`() = runTest {
        val ports = GatePorts()
        val kernel = AgentKernel(backgroundScope, factory(ports))

        val a = kernel.submit(RunRequest("s1", "a"))
        val b = kernel.submit(RunRequest("s2", "b"))
        runCurrent()

        assertNotEquals(a, b)
        assertEquals(SessionState.RUNNING, kernel.observe("s1").value.state)
        assertEquals(SessionState.RUNNING, kernel.observe("s2").value.state)
        assertEquals(2, ports.requests, "不同会话应并行")
    }
}
