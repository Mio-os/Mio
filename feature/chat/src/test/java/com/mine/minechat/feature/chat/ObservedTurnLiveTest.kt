package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 外派轮观察面单测（2026-11-13 修「子代理页看不到派发轮实时流」的守卫）：
// 真内核 + 可闸执行体，验证四件事——开跑立占位/逐字快照落屏（过合并窗）/收口摘气泡并重读时间线/只投影本会话。
@OptIn(ExperimentalCoroutinesApi::class) // runCurrent / advanceTimeBy：虚拟时钟驱动合并窗
class ObservedTurnLiveTest {

    // 可闸假执行体：按会话挂起，测试显式收口（模拟父代理派发的无头轮）。
    private class ScriptedExecutor : TurnExecutor {
        val listeners = mutableMapOf<String, AgentLoopListener>()
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()

        override suspend fun execute(request: TurnRequest, listener: AgentLoopListener) {
            listeners[request.sessionId] = listener
            val gate = CompletableDeferred<Unit>()
            gates[request.sessionId] = gate
            listener.onTurnStart(1)
            gate.await()
        }

        fun emitParts(sid: String, vararg text: String) =
            listeners.getValue(sid).onPartsSnapshot(text.map { ChatMessagePart.Text(it) })

        fun finish(sid: String) = gates.getValue(sid).complete(Unit)
    }

    private fun subagentTurn(sid: String) =
        TurnRequest.Subagent(sid, SessionTurnRequest(sessionId = sid, input = listOf(ChatMessagePart.Text("任务"))))

    private fun textOf(live: LiveGeneration?): String =
        live?.parts.orEmpty().filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }

    @Test
    fun `开跑立空占位并重读时间线 - 首现即气泡已在`() = runTest {
        val executor = ScriptedExecutor()
        val kernel = AgentKernel(backgroundScope).also { it.executor = executor }
        var reloads = 0
        val observed = ObservedTurnLive(kernel, "sub-1", backgroundScope) { reloads++ }
        runCurrent()
        assertNull(observed.live.value, "未提交前无在飞气泡")

        kernel.submit(subagentTurn("sub-1"))
        runCurrent()

        val live = observed.live.value
        assertNotNull(live, "TurnStarted 即立占位（首现 = 占位已在）")
        assertTrue(live!!.parts.isEmpty(), "占位首帧不带内容")
        assertEquals(1, reloads, "开跑（user 行已落库）须重读一次时间线")
    }

    @Test
    fun `逐字快照过合并窗后落屏 - 窗口内只留最后一份`() = runTest {
        val executor = ScriptedExecutor()
        val kernel = AgentKernel(backgroundScope).also { it.executor = executor }
        val observed = ObservedTurnLive(kernel, "sub-1", backgroundScope) {}
        kernel.submit(subagentTurn("sub-1"))
        runCurrent()

        executor.emitParts("sub-1", "你")
        executor.emitParts("sub-1", "你好")
        runCurrent()
        assertTrue(textOf(observed.live.value).isEmpty(), "合并窗内不逐 token 落屏")

        advanceTimeBy(STREAM_COALESCE_MS + 4)
        runCurrent()
        assertEquals("你好", textOf(observed.live.value), "窗口到期补发最后一份（不丢字）")
    }

    @Test
    fun `收口摘气泡并重读时间线 - 终局行已落库`() = runTest {
        val executor = ScriptedExecutor()
        val kernel = AgentKernel(backgroundScope).also { it.executor = executor }
        var reloads = 0
        val observed = ObservedTurnLive(kernel, "sub-1", backgroundScope) { reloads++ }
        kernel.submit(subagentTurn("sub-1"))
        runCurrent()
        executor.emitParts("sub-1", "做完了")
        advanceTimeBy(STREAM_COALESCE_MS + 4)
        runCurrent()
        assertEquals("做完了", textOf(observed.live.value))

        executor.finish("sub-1")
        runCurrent()

        assertNull(observed.live.value, "收口即摘气泡（随后由 DB reload 换成真行，不留重复气泡）")
        assertEquals(2, reloads, "开跑 + 收口各一次重读")
    }

    @Test
    fun `只投影本会话事件 - 别个会话的流不进本页`() = runTest {
        val executor = ScriptedExecutor()
        val kernel = AgentKernel(backgroundScope).also { it.executor = executor }
        val observed = ObservedTurnLive(kernel, "sub-1", backgroundScope) {}
        kernel.submit(subagentTurn("sub-1"))
        kernel.submit(subagentTurn("sub-2"))
        runCurrent()

        executor.emitParts("sub-2", "别家的内容")
        advanceTimeBy(STREAM_COALESCE_MS + 4)
        runCurrent()

        assertTrue(textOf(observed.live.value).isEmpty(), "别的子会话内容不得串到本页")
    }
}