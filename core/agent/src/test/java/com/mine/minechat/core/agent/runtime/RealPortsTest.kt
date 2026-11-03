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
        streamListener: com.mine.minechat.core.agent.AgentLoopListener = com.mine.minechat.core.agent.AgentLoopListener.None,
    ) = ChatAgentPorts(
        scope = null,
        assistant = assistant,
        resolveTurn = { ChatAgentPorts.ResolvedTurn(model, provider, null, emptyList()) },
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
        streamListener = streamListener,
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

    /**
     * 真机回归（2026-11-03）：投影化后工具段快照缺口——思考块只在流内 delta 发快照、
     * ToolCallStart 与工具执行期不发 ⇒ UI 停在「未闭合思考」帧持续计时、工具行不实时更新，
     * 直到下一轮首 delta 才整帧补上（用户观测：2×20s 超时工具跑完才一次性刷新）。
     * 修后契约：思考闭合帧、running 占位帧、逐工具回填帧都必须实时进快照流。
     */
    @Test
    fun `工具轮快照覆盖：思考闭合与工具回填实时进投影`() = runTest {
        val parts = mutableListOf<ChatMessagePart>()
        val persisted = mutableListOf<List<ChatMessagePart>>()
        val repo = ScriptedRepo(
            listOf(
                listOf(
                    ChatStreamEvent.ThinkingDelta("分析中"),
                    ChatStreamEvent.ToolCallStart("read_file"),
                    ChatStreamEvent.ToolCalls(listOf(toolCall("c1", "read_file"))),
                    done(),
                ),
                listOf(text("最终答"), done()),
            ),
        )
        val snapshots = mutableListOf<List<ChatMessagePart>>()
        val listener = object : com.mine.minechat.core.agent.AgentLoopListener {
            override fun onPartsSnapshot(parts: List<ChatMessagePart>) { snapshots += parts }
        }
        val loop = AgentLoop(
            ports = ports(repo, FixedDispatcher(ToolResultContent("file content")), parts, persisted, mutableListOf(), streamListener = listener),
            info = AgentSessionInfo("s1", "a1", "gpt-test"),
            recorder = SessionRecorder.Noop,
            listener = object : com.mine.minechat.core.agent.AgentLoopListener {
                override fun onPartsSnapshot(parts: List<ChatMessagePart>) { snapshots += parts }
            },
        )

        loop.run(listOf(ChatMessagePart.Text("hi")))

        // ① 流内首帧：思考未闭合（计时中）
        assertTrue(
            snapshots.first().filterIsInstance<ChatMessagePart.Thinking>().single().finishedAt == null,
            "首帧思考应未闭合",
        )
        // ② 工具占位帧（回归点①：ToolCallStart 此前不发快照）：思考已闭合 + running 占位
        val startFrame = snapshots.first { fs -> fs.any { it is ChatMessagePart.Tool && it.running } }
        assertTrue(
            startFrame.filterIsInstance<ChatMessagePart.Thinking>().single().finishedAt != null,
            "工具开跑帧的思考必须已闭合——UI 计时才停在真实值",
        )
        // ③ 工具回填帧（回归点②：执行期此前零快照）：running=false + 结果文本实时到达
        val doneFrame = snapshots.first { fs ->
            fs.any { it is ChatMessagePart.Tool && !it.running && it.toolCallId == "c1" }
        }
        assertTrue(
            doneFrame.filterIsInstance<ChatMessagePart.Tool>().single().content.contains("file content"),
            "工具结果应实时回填进快照流",
        )
        // ④ 回填帧先于下一轮正文帧到达（时序：不是等下一轮才补）
        val finalAnswerIdx = snapshots.indexOfFirst { fs -> fs.any { it is ChatMessagePart.Text } }
        assertTrue(
            snapshots.indexOf(doneFrame) < finalAnswerIdx,
            "工具回填帧必须先于下一轮正文帧（否则 UI 冻结到下一轮）",
        )
    }

    /**
     * 整块到达网关（无 ToolCallStart 占位流）的占位覆盖：工具轮一开就补 running 占位——
     * 此前整块网关在首个结果回来前 UI 完全看不到「哪些工具在执行」。
     */
    @Test
    fun `整块工具调用：轮首补 running 占位且随结果翻 done`() = runTest {
        val parts = mutableListOf<ChatMessagePart>()
        val persisted = mutableListOf<List<ChatMessagePart>>()
        val repo = ScriptedRepo(
            listOf(
                listOf(
                    ChatStreamEvent.ThinkingDelta("想想"),
                    ChatStreamEvent.ToolCalls(listOf(toolCall("c1", "read_file"), toolCall("c2", "web_search"))),
                    done(),
                ),
                listOf(text("答"), done()),
            ),
        )
        val snapshots = mutableListOf<List<ChatMessagePart>>()
        val listener = object : com.mine.minechat.core.agent.AgentLoopListener {
            override fun onPartsSnapshot(parts: List<ChatMessagePart>) { snapshots += parts }
        }
        val loop = AgentLoop(
            ports = ports(repo, FixedDispatcher(ToolResultContent("ok")), parts, persisted, mutableListOf(), streamListener = listener),
            info = AgentSessionInfo("s1", "a1", "gpt-test"),
            recorder = SessionRecorder.Noop,
        )

        loop.run(listOf(ChatMessagePart.Text("hi")))

        // 轮首帧：两个 running 占位（且思考已闭合）
        val placeholderFrame = snapshots.first { fs -> fs.count { it is ChatMessagePart.Tool && it.running } == 2 }
        assertTrue(placeholderFrame.filterIsInstance<ChatMessagePart.Thinking>().single().finishedAt != null, "占位帧思考应已闭合")
        // 结果帧：占位被原位翻成 done（不留 running 孤儿）
        val doneFrame = snapshots.first { fs -> fs.count { it is ChatMessagePart.Tool && !it.running } == 2 }
        assertTrue(doneFrame.none { it is ChatMessagePart.Tool && it.running }, "回填后不得残留执行中占位")
    }
}