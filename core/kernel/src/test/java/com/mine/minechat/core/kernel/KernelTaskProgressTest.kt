package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.session.AgentOutputKind
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KernelTaskProgressTest {
    @Test
    fun `output follows the active run and resets before the next request`() = runTest {
        val listeners = mutableListOf<AgentLoopListener>()
        val finishes = mutableListOf<CompletableDeferred<Unit>>()
        val kernel = AgentKernel(backgroundScope).apply {
            executor = object : TurnExecutor {
                override suspend fun execute(request: TurnRequest, listener: AgentLoopListener) {
                    listeners += listener
                    listener.onTurnStart(1)
                    listener.onStepStart(1, 1)
                    val ending = CompletableDeferred<Unit>().also(finishes::add)
                    ending.await()
                }
            }
        }
        val request = TurnRequest.Send("session", listOf(ChatMessagePart.Text("问题")), RunSource.USER)
        val first = kernel.submit(request)
        runCurrent()
        val live = kernel.liveFor("session")
        val listener = listeners.single()
        assertEquals(first, live.value?.runId)
        assertNull(live.value?.output)

        listener.onFirstToken()
        listener.onThinkingDelta("思考块")
        assertEquals(AgentOutputKind.THINKING, live.value?.output)
        listener.onToolCallStart("search", "{}")
        assertEquals(AgentOutputKind.TOOL, live.value?.output)
        listener.onTools(1, 1, 1)
        listener.onRoundAwaiting()
        listener.onStepStart(1, 2)
        assertEquals(TurnPhase.AWAITING_FIRST, live.value?.phase)
        assertNull(live.value?.output)
        listener.onFirstToken()
        listener.onTextDelta("正文")
        assertEquals(AgentOutputKind.REPLY, live.value?.output)

        finishes.single().complete(Unit)
        runCurrent()
        assertNull(live.value)
        val second = kernel.submit(request)
        runCurrent()
        listener.onThinkingDelta("上一次的迟到输出")
        assertEquals(second, live.value?.runId)
        assertNull(live.value?.output)
        finishes.last().complete(Unit)
        runCurrent()
    }
}
