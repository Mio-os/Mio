package com.mine.mio.core.kernel

import com.mine.mio.core.model.RunSource
import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 内核调度测试：runId / 排队 / 续跑 / 取消 / 跨会话并行 / turn+step 可见 / 来源透传 / 未装配可读失败。
class KernelApiTest {
    // 可闸住的假执行体：挂起直到 gate 完成，用于观察"正在跑"。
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

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `workspace reconfiguration waits for both runs and rejects old wakeups`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)
        kernel.submit(send("parent"))
        kernel.submit(send("child"))
        runCurrent()
        val ready = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val change = launch {
            kernel.withSessionSuspended(setOf("parent", "child")) {
                assertNull(kernel.observe("parent").value.activeRunId)
                assertNull(kernel.observe("child").value.activeRunId)
                ready.complete(Unit)
                done.await()
            }
        }
        ready.await()
        assertEquals(false, kernel.submitWorkspaceEvent(send("parent", RunSource.JOB).copy(workspaceBindingId = "")))
        done.complete(Unit)
        change.join()
        assertTrue(kernel.submitWorkspaceEvent(send("parent", RunSource.JOB).copy(workspaceBindingId = "new")))
    }

    @Test
    fun `submit 返回 runId 且会话进入 RUNNING`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        val id = kernel.submit(send("s1"))
        runCurrent()

        assertTrue(id.value.isNotBlank())
        assertEquals(SessionMode.RUNNING, kernel.observe("s1").value.mode)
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
        // 有在飞 = RUNNING；busy 的 Send 不进内核队列、改入会话 inbox（2026-11-13 单队列路由）
        assertEquals(SessionMode.RUNNING, kernel.observe("s1").value.mode)
        assertEquals(1, kernel.observe("s1").value.pendingCount, "统一待送达计数包含邮箱中的 busy Send")
        assertTrue(kernel.inboxFor("s1").hasPending(), "busy Send 应入会话 inbox")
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
        assertEquals(SessionMode.IDLE, kernel.observe("s1").value.mode)
    }

    @Test
    fun `取消在飞的 run：状态回 IDLE 且标记 CANCELLED`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        val id = kernel.submit(send("s1"))
        runCurrent()

        assertTrue(kernel.cancel(id))
        runCurrent()

        assertFalse(kernel.observe("s1").value.isBusy)
        assertEquals(RunState.CANCELLED, kernel.runs().first { it.runId == id }.state)
    }

    @Test
    fun `取消排队中的 run：从队列摘除`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        kernel.submit(send("s1"))
        runCurrent()
        val queued = kernel.submit(send("s1")) // busy → 会话 inbox（带排队号）
        runCurrent()

        assertTrue(kernel.cancel(queued))
        runCurrent()
        assertTrue(!kernel.inboxFor("s1").hasPending(), "取消应把 inbox 里的路由项一并摘除")
        assertEquals(0, kernel.observe("s1").value.pendingCount)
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

        // 内核在 step 边界就拿到事实（executor 经 listener 上报）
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
        assertEquals(SessionMode.RUNNING, kernel.observe("s1").value.mode)
        assertEquals(SessionMode.RUNNING, kernel.observe("s2").value.mode)
        assertEquals(2, gate.requests, "不同会话应并行")
    }

    @Test
    fun `未装配 executor 时 submit 可读失败`() = runTest {
        val kernel = AgentKernel(backgroundScope)
        val e = runCatching { kernel.submit(send("s1")) }.exceptionOrNull()
        assertTrue(e is IllegalStateException && e.message!!.contains("TurnExecutor not configured"))
    }

    // 在飞回合相位真相：随事实转移、随 run 终局清。
    @Test
    fun `liveFor 回合相位随事实转移且随 run 终局清空`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        kernel.submit(send("s1"))
        runCurrent()

        val live = kernel.liveFor("s1")
        // GateExecutor 已报 onTurnStart + onStepStart ⇒ 相位 = 请求在途
        assertEquals(TurnPhase.AWAITING_FIRST, live.value?.phase, "步请求在途")
        assertEquals(null, live.value?.replyId, "Send 不带 replyId = null")

        gate.listener.onFirstToken()
        assertEquals(TurnPhase.STREAMING, live.value?.phase, "首字到达进流中")

        gate.listener.onTools(1, 1, 1)
        assertEquals(TurnPhase.TOOL_EXECUTING, live.value?.phase, "工具批开跑")

        gate.listener.onRoundAwaiting()
        assertEquals(TurnPhase.AWAITING_ROUND, live.value?.phase, "工具回填完亮轮间")

        gate.listener.onStepStart(1, 2)
        assertEquals(TurnPhase.AWAITING_FIRST, live.value?.phase, "下一轮请求在途")

        gate.listener.onFirstToken()
        assertEquals(TurnPhase.STREAMING, live.value?.phase, "下一轮首字熄轮间")

        gate.listener.onNodeStarted("抽取要点")
        assertEquals("抽取要点", live.value?.flowNode, "节点进度是内核事实")

        gate.gate.complete(Unit)
        runCurrent()
        assertEquals(null, live.value, "run 终局在飞态清空")
    }

    // 瞬态重试事实 → 在飞态（UI 转圈旁的「重试 n/m · 原因」）；离开等首字相位即熄。
    @Test
    fun `liveFor 重试态随事实亮灭`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)

        kernel.submit(send("s1"))
        runCurrent()

        val live = kernel.liveFor("s1")
        gate.listener.onRetry(1, 3, "429 请求过频", 2_000)
        assertEquals(KernelRetry(1, 3, "429 请求过频", 2_000), live.value?.retry)
        assertEquals(TurnPhase.AWAITING_FIRST, live.value?.phase, "重试不改相位（仍是等首字）")

        gate.listener.onFirstToken()
        assertNull(live.value?.retry, "首字到达即熄重试态")
    }

    // 步边界换模事实 → 内核事件流（T8.2 审计面）。
    @Test
    fun `步边界换模上报进内核事件流`() = runTest {
        val gate = GateExecutor()
        val kernel = kernel(backgroundScope, gate)
        val received = mutableListOf<KernelEvent>()
        backgroundScope.launch { kernel.events.collect { received += it } }

        kernel.submit(send("s1"))
        runCurrent()
        gate.listener.onModelChanged("m-a", "m-b")
        runCurrent()

        val changed = received.filterIsInstance<KernelEvent.ModelChanged>().single()
        assertEquals("m-a", changed.fromModelId)
        assertEquals("m-b", changed.toModelId)
        assertEquals("s1", changed.sessionId)
    }

    // 请求带的 replyId（UI 气泡锚）落进在飞态；终局清。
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
