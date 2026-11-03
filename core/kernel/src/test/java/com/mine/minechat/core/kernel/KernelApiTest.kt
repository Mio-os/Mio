package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 内核调度 10 例（P7 收官版）：runId / 同会话排队 / 自动续跑 / 取消 / 未知 id / 跨会话并行 / turn+step 可见 / 来源透传 / 未装配可读失败。 */
class KernelApiTest {

    /** 可闸住的假执行体：execute 挂起直到 gate 完成，用于观察"正在跑"；上报 turn/step 驱动 SessionView。 */
    private class GateExecutor : TurnExecutor {
        val gate = CompletableDeferred<Unit>()
        var requests = 0
        val sources = mutableListOf<RunSource>()
        lateinit var listener: AgentLoopListener
        override suspend fun execute(request: TurnRequest, listener: AgentLoopListener) {
            requests++
            sources += request.source
            this.listener = listener
            listener.onTurnStart(1)
            listener.onStepStart(1, 1)
            gate.await()
            listener.onStepEnd(1, 1)
        }
    }

    private fun kernel(scope: CoroutineScope, gate: GateExecutor) =
        AgentKernel(scope).also { it.executor = gate }

    private fun send(sid: String, source: RunSource = RunSource.USER) =
        TurnRequest.Send(sid, listOf(ChatMessagePart.Text("hi")), source)

    @Test
    fun `submit 返回 runId 且会话进入 RUNNING`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        val id = kernel.submit(send("s1"))
        runCurrent()

        assertTrue(id.value.isNotBlank())
        assertEquals(SessionState.RUNNING, kernel.observe("s1").value.state)
        assertEquals(id, kernel.observe("s1").value.activeRunId)
        assertEquals(1, gate.requests)
    }

    @Test
    fun `同会话第二次提交排队而不并发`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        kernel.submit(send("s1"))
        runCurrent()
        val second = kernel.submit(send("s1"))
        runCurrent()

        assertEquals(1, gate.requests, "第二个不应并发执行")
        // 语义：有在飞 = RUNNING；queued 只是"后面还排着几条"，不改变会话状态
        assertEquals(SessionState.RUNNING, kernel.observe("s1").value.state)
        assertEquals(1, kernel.observe("s1").value.queued)
        assertEquals(RunState.QUEUED, kernel.runs().first { it.runId == second }.state)
    }

    @Test
    fun `前一轮结束后排队项自动开跑`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        kernel.submit(send("s1"))
        runCurrent()
        kernel.submit(send("s1"))
        runCurrent()

        gate.gate.complete(Unit)
        runCurrent()
        // 第二个也会挂在同一个 gate 上（已 complete），故两个都跑完
        assertEquals(2, gate.requests)
        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state)
    }

    @Test
    fun `取消在飞的 run：状态回 IDLE 且标记 CANCELLED`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        val id = kernel.submit(send("s1"))
        runCurrent()

        assertTrue(kernel.cancel(id))
        runCurrent()

        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state)
        assertEquals(RunState.CANCELLED, kernel.runs().first { it.runId == id }.state)
    }

    @Test
    fun `取消排队中的 run：从队列摘除`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        kernel.submit(send("s1"))
        runCurrent()
        val queued = kernel.submit(send("s1"))
        runCurrent()

        assertTrue(kernel.cancel(queued))
        runCurrent()
        assertEquals(0, kernel.observe("s1").value.queued)
        assertEquals(RunState.CANCELLED, kernel.runs().first { it.runId == queued }.state)
    }

    @Test
    fun `取消未知 runId 返回 false`() = runTest {
        val kernel = kernel(backgroundScope, GateExecutor())
        assertTrue(!kernel.cancel(RunId("nope")))
        assertNull(kernel.cancelSession("no-such-session"))
    }

    @Test
    fun `observe 反映在飞 run 的 turn 与 step`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        val id = kernel.submit(send("s1"))
        runCurrent()

        // T1.5：内核在 step 边界就拿到事实（不是等 run 结束）——executor 经 listener 上报
        assertEquals(1, kernel.observe("s1").value.activeTurn)
        assertEquals(1, kernel.observe("s1").value.activeStep)
        assertEquals(RunSource.USER, kernel.observe("s1").value.activeSource)

        gate.gate.complete(Unit)
        runCurrent()

        assertEquals(0, kernel.observe("s1").value.activeTurn, "空闲后不残留 turn")
        assertEquals(1, kernel.runs().first { it.runId == id }.step, "RunRecord 保留终局步号（P2 落盘用）")
    }

    @Test
    fun `RunSource 透传到 SessionView 与 RunRecord 与执行体`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        val id = kernel.submit(send("s1", RunSource.SCHEDULE))
        runCurrent()

        assertEquals(RunSource.SCHEDULE, kernel.observe("s1").value.activeSource)
        assertEquals(RunSource.SCHEDULE, kernel.runs().first { it.runId == id }.source)
        assertEquals(RunSource.SCHEDULE, gate.sources.single(), "请求原样交到执行体")
    }

    @Test
    fun `跨会话并行：两个会话同时 RUNNING`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        val a = kernel.submit(send("s1"))
        val b = kernel.submit(send("s2"))
        runCurrent()

        assertNotEquals(a, b)
        assertEquals(SessionState.RUNNING, kernel.observe("s1").value.state)
        assertEquals(SessionState.RUNNING, kernel.observe("s2").value.state)
        assertEquals(2, gate.requests, "不同会话应并行")
    }

    @Test
    fun `未装配 executor 时 submit 可读失败`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        val e = runCatching { kernel.submit(send("s1")) }.exceptionOrNull()
        assertTrue(e is IllegalStateException && e.message!!.contains("TurnExecutor not configured"))
    }

    /** P6：在飞轮相位真相——建（等首字）→ 首字熄 → 工具轮回填亮轮间 → 首字再熄 → run 终局清。 */
    @Test
    fun `liveFor 轮相位随事实翻转且随 run 终局清空`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        kernel.submit(send("s1"))
        runCurrent()

        val live = kernel.liveFor("s1")
        assertEquals(true, live.value?.awaitingFirstToken, "开跑即等首字")
        assertEquals(null, live.value?.replyId, "Send 不带 replyId = null")

        gate.listener.onFirstToken()
        assertEquals(false, live.value?.awaitingFirstToken, "首字到达熄灭")

        gate.listener.onRoundAwaiting()
        assertEquals(true, live.value?.awaitingRound, "工具批回填亮轮间")

        gate.listener.onFirstToken()
        assertEquals(false, live.value?.awaitingRound, "下一轮首字熄灭轮间")

        gate.listener.onNodeStarted("抽取要点")
        assertEquals("抽取要点", live.value?.flowNode, "节点进度是内核事实")

        gate.gate.complete(Unit)
        runCurrent()
        assertEquals(null, live.value, "run 终局在飞态清空")
    }

    /** P6：请求带的 replyId（UI 气泡锚）落进在飞态；终局清。 */
    @Test
    fun `liveFor 携带请求的 replyId 气泡锚`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        kernel.submit(TurnRequest.Send("s1", listOf(ChatMessagePart.Text("hi")), replyId = "r-123"))
        runCurrent()
        assertEquals("r-123", kernel.liveFor("s1").value?.replyId)

        gate.gate.complete(Unit)
        runCurrent()
        assertEquals(null, kernel.liveFor("s1").value)
    }
}
