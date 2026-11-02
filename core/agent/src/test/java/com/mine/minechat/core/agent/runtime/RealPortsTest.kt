package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.agent.AgentLoop
import com.mine.minechat.core.agent.AgentSessionInfo
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.GenerationStatsCollector
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.session.SessionRecorder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * T1.1 验收：**真** `ChatAgentPorts` 在 `core:agent` 内跑通完整回合（假网络 / 假工具 / 无 compactor）。
 *
 * 关键点：本文件**不 import 任何 `com.mine.minechat.feature.*`**——内核不依赖 UI 由编译期反证。
 */
class RealPortsTest {

    private val assistant = Assistant(id = "a1", name = "测试", avatar = "", systemPrompt = "sys", modelId = "m1")
    private val model = ModelInfo(id = "m1", wireId = "gpt-test", name = "t", providerId = "p1")
    private val provider = Provider(id = "p1", name = "p", type = ProviderType.OpenAI)

    private fun text(s: String): ChatStreamEvent = ChatStreamEvent.TextDelta(s)
    private fun done(): ChatStreamEvent = ChatStreamEvent.Done(TokenUsage(promptTokens = 1, completionTokens = 1))
    private fun toolCall(id: String, name: String): ToolCall = ToolCall(id, name, buildJsonObject { put("x", 1) })

    /** 每次请求依次吐出下一段脚本；用尽则吐「空正文 + Done」。 */
    private class ScriptedRepo(private val scripts: List<List<ChatStreamEvent>>) : ChatStreamRepository {
        var calls = 0
        override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
            val script = scripts.getOrElse(calls) { listOf(ChatStreamEvent.Done(null)) }
            calls++
            script.forEach { emit(it) }
        }
    }

    private class FixedDispatcher(private val result: ToolResultContent) : ToolDispatcher {
        override suspend fun dispatch(name: String, arguments: kotlinx.serialization.json.JsonObject) = result
    }

    private fun ports(
        repo: ChatStreamRepository,
        dispatcher: ToolDispatcher,
        parts: MutableList<ChatMessagePart>,
        persisted: MutableList<List<ChatMessagePart>>,
        deltas: MutableList<String>,
    ) = ChatAgentPorts(
        scope = null,
        assistant = assistant,
        sessionConfig = null,
        resolveModel = { ChatAgentPorts.ResolvedModel(model, provider) },
        toolDefinitions = emptyList(),
        assembler = { input ->
            ChatAgentPorts.AssembledPrompt(
                sampling = null,
                messages = listOf(
                    PromptMessage("system", listOf("sys")),
                    PromptMessage("user", input.filterIsInstance<ChatMessagePart.Text>().map { it.content }),
                ),
            )
        },
        chatStreamRepo = repo,
        toolDispatcher = dispatcher,
        compactor = null,
        parts = parts,
        stats = GenerationStatsCollector(),
        onDelta = { deltas += it.filterIsInstance<ChatMessagePart.Text>().joinToString("") { p -> p.content } },
        onFirstToken = {},
        onRoundAwaiting = {},
        persist = { p, _, _, _, _, _, _ -> persisted += p },
        startedAt = 0,
    )

    @Test
    fun `单步回合：真端口产出正文并落库一次`() = runTest {
        val parts = mutableListOf<ChatMessagePart>()
        val persisted = mutableListOf<List<ChatMessagePart>>()
        val repo = ScriptedRepo(listOf(listOf(text("你好"), done())))
        val loop = AgentLoop(
            ports = ports(repo, FixedDispatcher(ToolResultContent("ok")), parts, persisted, mutableListOf()),
            info = AgentSessionInfo("s1", "a1", "gpt-test"),
            recorder = SessionRecorder.Noop,
        )

        val result = loop.run(listOf(ChatMessagePart.Text("hi")))

        assertEquals(1, result.steps)
        assertEquals(1, persisted.size, "收口落库一次")
        assertEquals("你好", parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content })
        assertTrue(repo.calls == 1)
    }

    @Test
    fun `工具轮：真端口跑两步并回填工具消息`() = runTest {
        val parts = mutableListOf<ChatMessagePart>()
        val persisted = mutableListOf<List<ChatMessagePart>>()
        val repo = ScriptedRepo(
            listOf(
                listOf(text("先查"), ChatStreamEvent.ToolCalls(listOf(toolCall("c1", "read_file"))), done()),
                listOf(text("最终答"), done()),
            ),
        )
        val loop = AgentLoop(
            ports = ports(repo, FixedDispatcher(ToolResultContent("file content")), parts, persisted, mutableListOf()),
            info = AgentSessionInfo("s1", "a1", "gpt-test"),
            recorder = SessionRecorder.Noop,
        )

        val result = loop.run(listOf(ChatMessagePart.Text("hi")))

        assertEquals(2, result.steps)
        assertEquals(2, repo.calls, "两轮请求")
        assertTrue(
            parts.filterIsInstance<ChatMessagePart.Tool>().any { it.toolCallId == "c1" },
            "工具结果应回填成 Tool part",
        )
        assertEquals(1, persisted.size)
    }

    @Test
    fun `请求失败：不落库，异常上抛`() = runTest {
        val persisted = mutableListOf<List<ChatMessagePart>>()
        val repo = ScriptedRepo(listOf(listOf(ChatStreamEvent.Failed("boom"))))
        val loop = AgentLoop(
            ports = ports(repo, FixedDispatcher(ToolResultContent("ok")), mutableListOf(), persisted, mutableListOf()),
            info = AgentSessionInfo("s1", "a1", "gpt-test"),
            recorder = SessionRecorder.Noop,
        )

        val thrown = runCatching { loop.run(listOf(ChatMessagePart.Text("hi"))) }.exceptionOrNull()

        assertTrue(thrown != null, "失败应上抛")
        assertTrue(persisted.isEmpty(), "失败不落空气泡")
    }
}