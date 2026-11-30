package com.mine.mio.core.agent

import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.PostStepDecision
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 步后钩子（step.after）集成单测（P2-1A）：验证工具回填后可改写消息表并自动冻结后续前缀重拼。
class AgentLoopPostStepTest {

    private val info = AgentSessionInfo("s1", "a1", "gpt-4o")
    private val userInput = listOf(PromptMessage("user", listOf("你好")))

    private fun call(id: String) = ToolCall(id, "read_file", buildJsonObject { put("path", "a.md") })

    private fun step(text: String, calls: List<ToolCall> = emptyList()) =
        AgentStepResult(text, calls, TokenUsage(promptTokens = 1, completionTokens = 1))

    @Test
    fun `onPostStep改写消息表后生效于下一步并冻结前缀重拼`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("最终答")),
            onAssemble = { s -> listOf(PromptMessage("system", listOf("P$s"))) + userInput },
        )
        val postHook = object : AgentHook {
            override suspend fun onPostStep(step: Int, messages: List<PromptMessage>): PostStepDecision =
                PostStepDecision.Rewrite(
                    messages.map { m -> if (m.role == "tool") m.copy(texts = listOf("POST_COMPACTED")) else m },
                )
        }

        val result = AgentLoop(ports, info, RecordingRecorder(), hooks = AgentHookBus(listOf(postHook))).run(userInput)

        assertEquals(2, result.steps)
        assertEquals(listOf(0), ports.assembledSteps, "onPostStep 改写消息表后必须冻结后续重拼")
        val secondReq = ports.requestedMessages[1]
        assertEquals(listOf("P0"), secondReq[0].texts)
        assertEquals(listOf("POST_COMPACTED"), secondReq.last { it.role == "tool" }.texts)
    }
}
