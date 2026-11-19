package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.agent.pendingInputMessage
import com.mine.minechat.core.agent.pendingInputPreview
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 驱动器续跑（DSH kick 语义）测试：busy Send → inbox 单队列；收口同锁续跑按 FIFO；
// 内核队列只在 inbox 空后轮到；停止语义保留；await 对路由排队号兑现。
// 触发背景 = 2026-11-13 真机案：插话在收口后被并发提交的子代理回报抢号、答案挂错平行支。
class KernelDriverTest {

    // 逐轮闸门的假执行体：每轮各自挂 gate，记录收到的请求文本（驱动续跑顺序的判据）。
    private class GatedExecutor : TurnExecutor {
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val texts = mutableListOf<String>()
        val sources = mutableListOf<RunSource>()
        override suspend fun execute(request: TurnRequest, listener: AgentLoopListener) {
            val gate = CompletableDeferred<Unit>()
            synchronized(gates) { gates += gate }
            (request as? TurnRequest.Send)?.let {
                texts += it.input.filterIsInstance<ChatMessagePart.Text>().joinToString("") { t -> t.content }
                sources += it.source
            }
            listener.onTurnStart(1)
            gate.await()
        }
    }

    private fun kernel(scope: CoroutineScope, exec: GatedExecutor) =
        AgentKernel(scope).also { it.executor = exec }

    private fun send(sid: String, text: String, source: RunSource = RunSource.USER) =
        TurnRequest.Send(sid, listOf(ChatMessagePart.Text(text)), source)

    private fun finishRound(exec: GatedExecutor) {
        val gate = synchronized(exec.gates) { exec.gates.last() }
        gate.complete(Unit)
    }

    @Test
    fun `busy Send 入 inbox，收口后驱动续跑按 FIFO——不被并发提交插队`() = runTest {
        val exec = GatedExecutor()
        val kernel = kernel(backgroundScope, exec)

        kernel.submit(send("s1", "第一轮")) // 开跑（占号）
        runCurrent()
        val steer = kernel.submit(send("s1", "插话")) // busy → inbox（时间在前）
        val report = kernel.submit(send("s1", "子代理回报", RunSource.SUBAGENT)) // busy → inbox（时间在后）
        runCurrent()

        assertEquals(listOf("第一轮"), exec.texts, "busy 的两条不得并发")
        assertTrue(kernel.inboxFor("s1").hasPending())

        finishRound(exec) // 第一轮收口 → 驱动器同锁取 inbox 队首
        runCurrent()
        assertEquals(listOf("第一轮", "插话"), exec.texts, "插话先于回报（FIFO = 入队序，不是提交竞态）")

        finishRound(exec)
        runCurrent()
        assertEquals(listOf("第一轮", "插话", "子代理回报"), exec.texts)
        assertEquals(RunSource.SUBAGENT, exec.sources.last(), "来源随路由项透传")
        assertFalse(kernel.inboxFor("s1").hasPending(), "inbox 排空")

        finishRound(exec) // 最后一轮收口
        runCurrent()
        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state, "排空后回 IDLE")
        assertEquals(RunState.COMPLETED, kernel.runs().first { it.runId == steer }.state)
        assertEquals(RunState.COMPLETED, kernel.runs().first { it.runId == report }.state)
    }

    @Test
    fun `inbox 空才轮到内核队列（Regenerate 不进 inbox）`() = runTest {
        val exec = GatedExecutor()
        val kernel = kernel(backgroundScope, exec)

        kernel.submit(send("s1", "第一轮"))
        runCurrent()
        val queued = kernel.submit(TurnRequest.Regenerate(sessionId = "s1", targetMessageId = "m1", replyId = "r9", assistantId = "a1"))
        val inboxItem = kernel.submit(send("s1", "插话"))
        runCurrent()
        assertEquals(1, kernel.observe("s1").value.queued, "Regenerate 走内核队列")

        finishRound(exec) // 收口：inbox 有货 → 插话先跑
        runCurrent()
        assertEquals(listOf("第一轮", "插话"), exec.texts, "待发输入永远先于内核队列")

        finishRound(exec) // 插话收口：inbox 空 → Regenerate 轮到
        runCurrent()
        finishRound(exec) // Regenerate 收口
        runCurrent()
        assertEquals(RunState.COMPLETED, kernel.runs().first { it.runId == queued }.state)
        assertEquals(RunState.COMPLETED, kernel.runs().first { it.runId == inboxItem }.state)
        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state)
    }

    @Test
    fun `已有发送预约时 新输入和重生成均等首条发送启动`() = runTest {
        val exec = GatedExecutor()
        val kernel = kernel(backgroundScope, exec)
        val first = send("s1", "第一条").copy(replyId = "sending")
        assertTrue(kernel.reserveUserSend("s1", "sending"))
        val regenerate = kernel.submit(TurnRequest.Regenerate("s1", "old-reply"))
        assertTrue(kernel.enqueueUserInput("s1", send("s1", "第二条").input))
        kernel.submit(first)
        runCurrent()
        assertEquals(listOf("第一条"), exec.texts)

        finishRound(exec)
        runCurrent()
        assertEquals(listOf("第一条", "第二条"), exec.texts)
        finishRound(exec)
        runCurrent()
        assertEquals(RunState.RUNNING, kernel.getRun(regenerate)?.state)
        finishRound(exec)
        runCurrent()
        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state)
    }

    @Test
    fun `驱动续跑取件：立即档优先于排队档`() = runTest {
        val exec = GatedExecutor()
        val kernel = kernel(backgroundScope, exec)

        kernel.submit(send("s1", "第一轮"))
        runCurrent()
        // 直接投队列：排队档一条 + 立即档一条（立即档后入队，但档位优先）
        val inbox = kernel.inboxFor("s1")
        val turnParts = listOf(ChatMessagePart.Text("排队的"))
        inbox.offerTurn(pendingInputMessage(turnParts), pendingInputPreview(turnParts), turnParts)
        val steerParts = listOf(ChatMessagePart.Text("立即的"))
        inbox.offerSteer(pendingInputMessage(steerParts), pendingInputPreview(steerParts), steerParts)

        finishRound(exec)
        runCurrent()
        assertEquals(listOf("第一轮", "立即的"), exec.texts, "立即档先于排队档")

        finishRound(exec)
        runCurrent()
        assertEquals(listOf("第一轮", "立即的", "排队的"), exec.texts)
    }

    @Test
    fun `停止当前轮后驱动续跑照常消费队列（停止语义保留）`() = runTest {
        val exec = GatedExecutor()
        val kernel = kernel(backgroundScope, exec)

        val first = kernel.submit(send("s1", "第一轮"))
        runCurrent()
        kernel.submit(send("s1", "排队的插话"))
        runCurrent()

        kernel.cancel(first) // 停止 = 打断当前轮；队列保留、照送（与旧行为一致）
        runCurrent()
        assertEquals(listOf("第一轮", "排队的插话"), exec.texts, "取消收口后续跑消费队列")
        finishRound(exec)
        runCurrent()
        assertEquals(RunState.CANCELLED, kernel.runs().first { it.runId == first }.state)
        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state)
    }

    @Test
    fun `await 对 busy 路由的排队号在续跑完成后兑现`() = runTest {
        val exec = GatedExecutor()
        val kernel = kernel(backgroundScope, exec)

        kernel.submit(send("s1", "第一轮"))
        runCurrent()
        val queued = kernel.submit(send("s1", "插话"))
        runCurrent()

        val awaited = async { kernel.await(queued) }
        finishRound(exec) // 第一轮收口 → 插话续跑开跑
        runCurrent()
        assertTrue(!awaited.isCompleted, "续跑未收口前 await 不兑现")
        finishRound(exec)
        runCurrent()
        assertTrue(awaited.isCompleted, "续跑收口后排队号兑现")
    }

    // ---- C1：用户停止挂起队列（ZCode held 语义——排队项保留在档等显式继续） ----

    @Test
    fun `用户停止挂起待发队列：收口不自动续跑，排队项保留`() = runTest {
        val exec = GatedExecutor()
        val kernel = kernel(backgroundScope, exec)

        val first = kernel.submit(send("s1", "第一轮"))
        runCurrent()
        kernel.submit(send("s1", "排队的插话")) // busy → inbox
        runCurrent()

        kernel.cancelSessionAndHold("s1") // 用户停止：挂起位
        runCurrent()
        assertEquals(listOf("第一轮"), exec.texts, "挂起后取消收口不得自动续跑下一条")
        assertTrue(kernel.inboxFor("s1").hasPending(), "排队项保留在档（held）")
        assertEquals(RunState.CANCELLED, kernel.runs().first { it.runId == first }.state)
    }

    @Test
    fun `挂起后 submit 即显式继续：队列恢复自动续跑`() = runTest {
        val exec = GatedExecutor()
        val kernel = kernel(backgroundScope, exec)

        kernel.submit(send("s1", "第一轮"))
        runCurrent()
        kernel.submit(send("s1", "排队的插话")) // busy → inbox
        runCurrent()
        kernel.cancelSessionAndHold("s1")
        runCurrent()

        // 用户显式动作（submit 新消息）= 解除挂起
        val token = "resume"
        assertTrue(kernel.reserveUserSend("s1", token))
        kernel.submitReservedSend(send("s1", "用户再发送").copy(replyId = token,
            context = com.mine.minechat.core.model.RunContext.user("s1")), token)
        runCurrent()
        // 无在飞 ⇒ 新提交直接开跑（inbox 项仍排队等收口续跑）
        assertEquals(listOf("第一轮", "用户再发送"), exec.texts, "显式继续后新提交直接开跑")

        finishRound(exec)
        runCurrent()
        assertEquals(listOf("第一轮", "用户再发送", "排队的插话"), exec.texts, "解除挂起后收口恢复队列消费")
        finishRound(exec)
        runCurrent()
        assertEquals(SessionState.IDLE, kernel.observe("s1").value.state)
    }

    @Test
    fun `程序化取消不挂起队列（agent_interrupt 与删除前取消走旧语义）`() = runTest {
        val exec = GatedExecutor()
        val kernel = kernel(backgroundScope, exec)

        val first = kernel.submit(send("s1", "第一轮"))
        runCurrent()
        kernel.submit(send("s1", "排队的插话"))
        runCurrent()

        kernel.cancelSession("s1") // 程序化取消（非挂起版）
        runCurrent()
        assertEquals(listOf("第一轮", "排队的插话"), exec.texts, "普通取消收口后照常续跑（旧语义保留）")
        finishRound(exec)
        runCurrent()
    }
}
