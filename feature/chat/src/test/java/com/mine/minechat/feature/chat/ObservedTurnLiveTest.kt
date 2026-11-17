package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 外派轮观察面单测（2026-11-13 修「子代理页看不到派发轮实时流」的守卫）：
// 真内核 + 可闸执行体，验证开跑占位、流式合并、收口交接与会话隔离。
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
        assertNull(observed.replies.value.active, "未提交前无在飞气泡")

        val request = subagentTurn("sub-1")
        kernel.submit(request)
        runCurrent()

        val live = observed.replies.value.active
        assertNotNull(live, "TurnStarted 即立占位（首现 = 占位已在）")
        assertEquals(request.replyId, live?.replyId)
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
        assertTrue(textOf(observed.replies.value.active).isEmpty(), "合并窗内不逐 token 落屏")

        advanceTimeBy(STREAM_COALESCE_MS + 4)
        runCurrent()
        assertEquals("你好", textOf(observed.replies.value.active), "窗口到期补发最后一份（不丢字）")
    }

    @Test
    fun `外派轮收口后直到终版发布都保留同一条回复`() = runTest {
        val executor = ScriptedExecutor()
        val kernel = AgentKernel(backgroundScope).also { it.executor = executor }
        val request = subagentTurn("sub-1")
        val prompt = ChatMessage("prompt", ChatRole.User, listOf(ChatMessagePart.Text("任务")))
        val final = ChatMessage(request.replyId, ChatRole.Assistant, listOf(ChatMessagePart.Text("做完了，最终一段")))
        val base = MutableStateFlow(ChatUiState(sessionId = "sub-1", messages = listOf(prompt)))
        val diskRead = CompletableDeferred<Unit>()
        var reloads = 0
        val observed = ObservedTurnLive(kernel, "sub-1", backgroundScope) {
            if (++reloads == 2) {
                diskRead.await()
                base.value = base.value.copy(messages = listOf(prompt, final))
            }
        }
        val ui = uiStateProjection(backgroundScope, base, MutableStateFlow(emptyMap()), AgentKernel(backgroundScope), observed)
        val snapshots = mutableListOf<ChatUiState>()
        backgroundScope.launch { ui.collect { snapshots += it } }
        kernel.submit(request)
        runCurrent()
        executor.emitParts("sub-1", "做完了")
        advanceTimeBy(STREAM_COALESCE_MS + 4)
        runCurrent()
        assertEquals("做完了", textOf(observed.replies.value.active))
        assertEquals(request.replyId, ui.value.messages.last().id)
        snapshots.clear()

        executor.finish("sub-1")
        runCurrent()

        assertNull(observed.replies.value.active)
        assertEquals(request.replyId, observed.replies.value.finishing.single().replyId)
        assertTrue(!ui.value.generating && !ui.value.awaitingFirstToken)
        assertEquals(request.replyId, ui.value.messages.last().id)
        diskRead.complete(Unit)
        runCurrent()

        assertEquals(emptyList<LiveGeneration>(), observed.replies.value.finishing)
        assertEquals(listOf(prompt, final), ui.value.messages)
        assertTrue(snapshots.all { it.messages.map(ChatMessage::id) == listOf(prompt.id, final.id) })
        assertEquals(2, reloads, "开跑 + 收口各一次重读")
    }

    @Test
    fun `上一轮重读期间启动新轮保留两条独立身份`() = runTest {
        val executor = ScriptedExecutor()
        val kernel = AgentKernel(backgroundScope).also { it.executor = executor }
        val first = subagentTurn("sub-1")
        val second = subagentTurn("sub-1")
        val diskRead = CompletableDeferred<Unit>()
        var reads = 0
        val observed = ObservedTurnLive(kernel, "sub-1", backgroundScope) {
            if (++reads == 2) diskRead.await()
        }
        kernel.submit(first)
        runCurrent()
        executor.finish("sub-1")
        runCurrent()
        kernel.submit(second)
        runCurrent()

        assertEquals(first.replyId, observed.replies.value.finishing.single().replyId)
        assertEquals(second.replyId, observed.replies.value.active?.replyId)
        diskRead.complete(Unit)
        runCurrent()

        assertTrue(observed.replies.value.finishing.isEmpty())
        assertEquals(second.replyId, observed.replies.value.active?.replyId)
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

        assertTrue(textOf(observed.replies.value.active).isEmpty(), "别的子会话内容不得串到本页")
    }
}
