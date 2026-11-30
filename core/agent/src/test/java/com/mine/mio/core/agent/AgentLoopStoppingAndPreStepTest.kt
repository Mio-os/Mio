package com.mine.mio.core.agent

import com.mine.mio.core.agent.runtime.runToolRound
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.PreStepDecision
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.tool.TurnStoppingContext
import com.mine.mio.core.domain.tool.TurnStoppingDecision
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentLoopStoppingAndPreStepTest {

    private class RecordingPorts(private val replies: List<String>) : AgentPorts<String> {
        val seenMessages = mutableListOf<List<PromptMessage>>()
        var finishedSteps = 0

        override suspend fun assemble(step: Int, input: String): List<PromptMessage> =
            listOf(PromptMessage("user", listOf(input)))

        override suspend fun request(step: Int, messages: List<PromptMessage>, keepTailMessages: Int): AgentStepResult {
            seenMessages += messages
            val text = replies.getOrElse(step - 1) { "step-$step" }
            return AgentStepResult(text)
        }

        override suspend fun executeTools(step: Int, calls: List<ToolCall>) = AgentToolsResult(emptyList(), 0)

        override suspend fun finish(result: AgentRunResult) {
            finishedSteps = result.steps
        }
    }

    @Test
    fun `pre-step Continue 可在进入模型前追加消息`() = runBlocking {
        val ports = RecordingPorts(listOf("ok"))
        val hook = object : AgentHook {
            override suspend fun onPreStep(step: Int, messages: List<PromptMessage>): PreStepDecision =
                PreStepDecision.Continue(appendedMessages = listOf(PromptMessage("user", listOf("[pre-step reminder]"))))
        }
        AgentLoop(ports, AgentSessionInfo("s1", "a1", "m"), hooks = AgentHookBus(listOf(hook))).run("hello")
        assertEquals(1, ports.seenMessages.size)
        assertTrue(ports.seenMessages[0].any { it.texts.contains("[pre-step reminder]") })
    }

    @Test
    fun `onTurnStopping 可强制同轮续跑并严格遵守 maxStopContinuations 硬上限`() = runBlocking {
        val ports = RecordingPorts(listOf("draft", "revised-1", "revised-2", "revised-3"))
        val stopHook = object : AgentHook {
            override suspend fun onTurnStopping(context: TurnStoppingContext): TurnStoppingDecision =
                TurnStoppingDecision.Continue(
                    injectedMessage = PromptMessage("user", listOf("请继续完善 #${context.continuationCount + 1}")),
                    reason = "need-review",
                )
        }
        val result = AgentLoop(
            ports = ports,
            info = AgentSessionInfo("s1", "a1", "m"),
            hooks = AgentHookBus(listOf(stopHook)),
            maxStopContinuations = 2,
        ).run("写一段文案")

        // 首步 + 最多 2 次续跑 = 共 3 步后强制收口，绝不死循环
        assertEquals(3, result.steps)
        assertEquals(3, ports.seenMessages.size)
        assertEquals(3, ports.finishedSteps)
        assertTrue(ports.seenMessages[1].any { it.texts.contains("请继续完善 #1") })
        assertTrue(ports.seenMessages[2].any { it.texts.contains("请继续完善 #2") })
    }

    @Test
    fun `runToolRound 将工具钩子 additionalContexts 放到工具批次末尾且不污染工具原文与 UI 卡片`() = runBlocking {
        val dispatcher = object : ToolDispatcher {
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) =
                ToolResultContent(
                    text = "raw-output-$name",
                    additionalContexts = listOf("hint-for-$name"),
                )
        }
        val parts = mutableListOf<ChatMessagePart>()
        val output = runToolRound(
            toolDispatcher = dispatcher,
            toolCalls = listOf(
                ToolCall("c1", "alpha", JsonObject(emptyMap())),
                ToolCall("c2", "beta", JsonObject(emptyMap())),
            ),
            identity = TurnIdentity("s1"),
            parts = parts,
            stats = GenerationStatsCollector(),
            round = 1,
            onDelta = {},
        )
        // 工具消息必须在前面连续排完，提醒 user 消息排在最后
        assertEquals(3, output.messages.size)
        assertEquals("tool", output.messages[0].role)
        assertEquals("raw-output-alpha", output.messages[0].texts.single())
        assertEquals("tool", output.messages[1].role)
        assertEquals("raw-output-beta", output.messages[1].texts.single())
        assertEquals("user", output.messages[2].role)
        assertTrue(output.messages[2].texts.single().contains("[alpha] hint-for-alpha"))
        assertTrue(output.messages[2].texts.single().contains("[beta] hint-for-beta"))
        // UI 工具卡不包含钩子提醒文案
        val toolParts = parts.filterIsInstance<ChatMessagePart.Tool>()
        assertEquals(2, toolParts.size)
        assertFalse(toolParts[0].content.contains("hint-for-alpha"))
    }

    @Test
    fun `preStep、turnStopping 与 beforeCompact 透传完整 sessionId-assistantId-runId 作用域`() = runBlocking {
        val seenScopes = mutableListOf<Triple<String?, String?, String?>>()
        val bus = AgentHookBus.scopedDynamicFull { sid, aid, rid ->
            seenScopes += Triple(sid, aid, rid)
            listOf(
                object : AgentHook {
                    override suspend fun onPreStep(step: Int, messages: List<PromptMessage>) =
                        PreStepDecision.Continue()
                    override suspend fun onTurnStopping(context: TurnStoppingContext): TurnStoppingDecision {
                        assertEquals("a1", context.assistantId)
                        assertEquals("r1", context.runId)
                        return TurnStoppingDecision.AllowStop
                    }
                },
            )
        }
        val ports = RecordingPorts(listOf("done"))
        AgentLoop(ports, AgentSessionInfo("s1", "a1", "m", runId = "r1"), hooks = bus).run("hi")
        bus.beforeCompact(step = 1, messageCount = 4, sessionId = "s1", assistantId = "a1", runId = "r1")

        // preStep + turnStopping + beforeCompact 均应拿到完整三元组
        assertTrue(seenScopes.size >= 3)
        assertTrue(seenScopes.all { it == Triple("s1", "a1", "r1") }, "实际作用域: $seenScopes")
    }
}
