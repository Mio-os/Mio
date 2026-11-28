package com.mine.mio.core.agent

import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.PreStepDecision
import com.mine.mio.core.domain.tool.RequestDecision
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolCall
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

// 循环侧两道闸（pre-step / request）与默认放行单测。
class AgentLoopHookTest {

    private class Ports : AgentPorts<String> {
        var requests = 0
        override suspend fun assemble(step: Int, input: String): List<PromptMessage> =
            listOf(PromptMessage("user", listOf(input)))

        override suspend fun request(step: Int, messages: List<PromptMessage>, keepTailMessages: Int): AgentStepResult {
            requests++
            return AgentStepResult("done")
        }

        override suspend fun executeTools(step: Int, calls: List<ToolCall>) = AgentToolsResult(emptyList(), 0)
        override suspend fun finish(result: AgentRunResult) = Unit
    }

    private fun loop(ports: Ports, hooks: AgentHookBus, listener: AgentLoopListener = AgentLoopListener.None) = AgentLoop(
        ports = ports,
        info = AgentSessionInfo("s1", "a1", "m"),
        listener = listener,
        hooks = hooks,
    )

    private class RejectStep : AgentHook {
        override suspend fun onPreStep(step: Int, messages: List<PromptMessage>) =
            PreStepDecision.Reject("测试拦截")
    }

    private class BlockRequest : AgentHook {
        override suspend fun onRequest(step: Int, model: String?) = RequestDecision.Block("测试阻断")
    }

    @Test
    fun `空总线默认放行`() = runBlocking {
        val ports = Ports()
        loop(ports, AgentHookBus.EMPTY).run("hi")
        assertEquals(1, ports.requests)
    }

    @Test
    fun `pre-step 拒绝时不起请求`() = runBlocking {
        val ports = Ports()
        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking { loop(ports, AgentHookBus(listOf(RejectStep()))).run("hi") }
        }
        assertEquals(0, ports.requests)
        assertEquals(true, error.message?.contains("pre-step"))
    }

    @Test
    fun `request 阻断时不起请求`() = runBlocking {
        val ports = Ports()
        var stepStarts = 0
        val listener = object : AgentLoopListener {
            override fun onStepStart(turn: Int, step: Int) { stepStarts++ }
        }
        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking { loop(ports, AgentHookBus(listOf(BlockRequest())), listener).run("hi") }
        }
        assertEquals(0, ports.requests)
        assertEquals(0, stepStarts)
        assertEquals(true, error.message?.contains("request"))
    }
}
