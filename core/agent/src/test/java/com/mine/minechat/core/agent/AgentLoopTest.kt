package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.session.SessionEventTypes
import com.mine.minechat.core.session.SessionRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 主循环 7 例：单步收口 / 工具回填 / steer / 显式收口 / 取消 / 失败 / 步数闸。 */
class AgentLoopTest {

    private val info = AgentSessionInfo("s1", "a1", "gpt-4o")
    private val userInput = listOf(PromptMessage("user", listOf("你好")))

    private fun call(id: String) = ToolCall(id, "read_file", buildJsonObject { put("path", "a.md") })

    @Test
    fun `无工具调用时一步收口并落完整事件序列`() = runTest {
        val ports = FakePorts(listOf(step("答")))
        val rec = RecordingRecorder()

        val result = AgentLoop(ports, info, rec).run(userInput)

        assertEquals(AgentStatus.COMPLETED, result.status)
        assertEquals(1, result.steps)
        assertEquals(
            listOf(
                SessionEventTypes.TURN_START,
                SessionEventTypes.STEP_START,
                SessionEventTypes.PROMPT_ASSEMBLED,
                SessionEventTypes.ASSISTANT_MESSAGE,
                SessionEventTypes.STEP_END,
                SessionEventTypes.TURN_END,
            ),
            rec.types,
        )
        assertEquals(1, ports.finished.size)
    }

    @Test
    fun `工具轮：回填 assistant 与 tool 消息后进入下一步`() = runTest {
        val ports = FakePorts(
            listOf(
                step("", listOf(call("c1"))),
                step("最终答"),
            ),
        )
        val rec = RecordingRecorder()

        val result = AgentLoop(ports, info, rec).run(userInput)

        assertEquals(2, result.steps)
        assertEquals(2, ports.requestedMessages.size)
        // 第二步的请求里必须有：首条 user + 回填的 assistant(tool_calls) + tool 结果
        val second = ports.requestedMessages[1]
        assertEquals(listOf("user", "assistant", "tool"), second.map { it.role })
        assertTrue(SessionEventTypes.TOOL_CALL in rec.types)
        assertTrue(SessionEventTypes.TOOL_RESULT in rec.types)
    }

    @Test
    fun `steer：步边界追加的输入在下一步请求里生效`() = runTest {
        lateinit var loop: AgentLoop<List<PromptMessage>>
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("收")),
            onRequest = { step ->
                if (step == 1) loop.offer(PromptMessage("user", listOf("补充一句")))
            },
        )
        loop = AgentLoop(ports, info, RecordingRecorder())

        loop.run(userInput)

        val second = ports.requestedMessages[1]
        assertTrue(second.any { it.texts.contains("补充一句") }, "steer 应进入第二步请求")
    }

    @Test
    fun `显式收口：concludesTurn 不再等模型自然停`() = runTest {
        val ports = FakePorts(listOf(step("到此为止", listOf(call("c1")), conclude = true)))

        val result = AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        assertEquals(1, result.steps)
        assertEquals(0, ports.toolsExecuted)
    }

    @Test
    fun `取消：发 ABORTED 终局并原样抛出`() = runTest {
        val rec = RecordingRecorder()
        val ports = FakePorts(listOf(step("x")), onRequest = { throw CancellationException("stop") })

        val thrown = runCatching { AgentLoop(ports, info, rec).run(userInput) }.exceptionOrNull()
        assertTrue(thrown is CancellationException, "应原样抛出取消")
        assertEquals(SessionEventTypes.TURN_END, rec.types.last())
        assertEquals("aborted", rec.turnEndReason)
    }

    @Test
    fun `失败：发 FAILED 终局并原样抛出`() = runTest {
        val rec = RecordingRecorder()
        val ports = FakePorts(listOf(step("x")), onRequest = { error("断网") })

        val thrown = runCatching { AgentLoop(ports, info, rec).run(userInput) }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException, "应原样抛出失败")
        assertEquals("failed", rec.turnEndReason)
    }

    @Test
    fun `步数闸：超过上限按失败收尾`() = runTest {
        val rec = RecordingRecorder()
        val many = List(5) { step("", listOf(call("c$it"))) }
        val ports = FakePorts(many)

        val thrown = runCatching { AgentLoop(ports, info, rec, maxSteps = 3).run(userInput) }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException, "超步应失败")
        assertEquals("failed", rec.turnEndReason)
        assertEquals(3, ports.requestedMessages.size)
    }

    @Test
    fun `beforeNextStep：整体改写（压缩）在下一步请求前生效`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("收")),
            onBeforeNext = { _, msgs -> msgs.take(2) }, // 模拟清旧/压缩后的表
        )

        AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        assertEquals(2, ports.requestedMessages[1].size)
    }

    @Test
    fun `rewritten：端口改写后的消息表接管后续步骤`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("收")),
            rewriteAt = 1,
        )

        AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        // 第 1 步被改写为「只剩 user」；第 2 步请求应看到该表 + assistant + tool
        val second = ports.requestedMessages[1]
        assertEquals("user", second.first().role)
        assertEquals(3, second.size)
    }

    @Test
    fun `assistant：端口提供的原样消息优先于循环合成`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("收")),
            assistantOverride = PromptMessage("assistant", listOf("原文带签名"), toolCalls = listOf(call("c1"))),
        )

        AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        val second = ports.requestedMessages[1]
        assertTrue(second.any { it.texts.contains("原文带签名") }, "应原样回传端口给的 assistant 消息")
    }

    // ---- 夹具 ----

    private fun step(
        text: String,
        calls: List<ToolCall> = emptyList(),
        conclude: Boolean = false,
    ) = AgentStepResult(text, calls, TokenUsage(promptTokens = 1, completionTokens = 1), conclude)

    private class FakePorts(
        private val script: List<AgentStepResult>,
        private val onRequest: ((Int) -> Unit)? = null,
        private val onBeforeNext: ((Int, List<PromptMessage>) -> List<PromptMessage>)? = null,
        private val rewriteAt: Int? = null,
        private val assistantOverride: PromptMessage? = null,
    ) : AgentPorts<List<PromptMessage>> {

        val requestedMessages = mutableListOf<List<PromptMessage>>()
        val finished = mutableListOf<AgentRunResult>()
        var toolsExecuted = 0

        override suspend fun assemble(step: Int, input: List<PromptMessage>): List<PromptMessage> = input

        override suspend fun request(step: Int, messages: List<PromptMessage>): AgentStepResult {
            requestedMessages += messages
            onRequest?.invoke(step)
            val base = script.getOrElse(step - 1) { script.last() }
            if (step != rewriteAt) return base.copy(assistant = assistantOverride)
            // 模拟溢出恢复：本步改用裁短后的消息表，并把新表交回循环
            val shrunk = messages.filter { it.role == "user" }
            requestedMessages[requestedMessages.lastIndex] = shrunk
            return base.copy(assistant = assistantOverride, rewritten = shrunk)
        }

        override suspend fun executeTools(step: Int, calls: List<ToolCall>): AgentToolsResult {
            toolsExecuted++
            return AgentToolsResult(
                messages = calls.map { PromptMessage("tool", listOf("ok"), toolCallId = it.id, toolName = it.name) },
                resultChars = calls.size * 2,
                outcomes = calls.map { AgentToolOutcome(it.id, false, "ok") },
            )
        }

        override suspend fun beforeNextStep(step: Int, messages: List<PromptMessage>): List<PromptMessage> =
            onBeforeNext?.invoke(step, messages) ?: messages

        override suspend fun finish(result: AgentRunResult) {
            finished += result
        }
    }

    private class RecordingRecorder : SessionRecorder {
        val types = mutableListOf<String>()
        var turnEndReason: String? = null

        override fun turnStart(sessionId: String, assistantId: String, modelWireId: String) {
            types += SessionEventTypes.TURN_START
        }

        override fun stepStart(sessionId: String, step: Int) {
            types += SessionEventTypes.STEP_START
        }

        override fun promptAssembled(
            sessionId: String,
            step: Int,
            modelWireId: String,
            messages: List<PromptMessage>,
        ) {
            types += SessionEventTypes.PROMPT_ASSEMBLED
        }

        override fun assistantMessage(sessionId: String, step: Int, text: String, toolCallIds: List<String>) {
            types += SessionEventTypes.ASSISTANT_MESSAGE
        }

        override fun toolCall(sessionId: String, step: Int, callId: String, name: String, arguments: String) {
            types += SessionEventTypes.TOOL_CALL
        }

        override fun toolResult(sessionId: String, step: Int, callId: String, isError: Boolean, text: String) {
            types += SessionEventTypes.TOOL_RESULT
        }

        override fun stepEnd(sessionId: String, step: Int, usage: TokenUsage?) {
            types += SessionEventTypes.STEP_END
        }

        override fun turnEnd(sessionId: String, reason: String, messageId: String?) {
            types += SessionEventTypes.TURN_END
            turnEndReason = reason
        }
    }
}