package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.model.defaultThinking
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [AgentRunTool] 契约测试（真会话化 2026-10-22）：报告帧 / 真会话落库（主库会话行 + 主消息树）/
 * 勾组过滤 / 深度闸 / 可读错误 / 派发参数（description/model_id）/ 思考档位继承。
 */
class AgentRunToolTest {

    private val model = ModelInfo(
        id = "m1", wireId = "wire-1", name = "小模型", providerId = "p1",
        abilities = setOf(ModelAbility.TOOL),
    )
    private val provider = Provider(id = "p1", name = "测试商", type = ProviderType.OpenAI, enabled = true)

    private class Fakes {
        val models = FakeModelRepository()
        val providers = FakeProviderRepository()
        val streams = FakeStreamRepository()
        val sessions = FakeSessionRepository()
        val assistants = FakeAssistantRepository()
        val store = FakeSelectionStore()
        val messages = FakeMessageRepository()
        val live = SubagentLiveBus()
        val childTool = object : Tool {
            override val definition = ToolDefinition(
                name = "moegirl_search", description = "搜索", inputSchema = JsonObject(emptyMap()),
                source = ToolSource.LOCAL, group = "moegirl",
            )
            override suspend fun invoke(arguments: JsonObject) = ToolResultContent("结果")
        }
    }

    private fun tool(
        fakes: Fakes,
        depth: Int = 0,
        maxDepth: Int = AgentToolCore.MAX_DEPTH,
        localTools: List<Tool> = listOf(fakes.childTool),
    ) = AgentRunTool(
        deps = AgentToolDeps(
            models = fakes.models,
            providers = fakes.providers,
            streams = fakes.streams,
            selection = ChatSelection(fakes.store, fakes.sessions),
            sessions = fakes.sessions,
            assistants = fakes.assistants,
            childLocalTools = { groups -> localTools.filter { it.definition.group in groups } },
            messages = fakes.messages,
            live = fakes.live,
        ),
        depth = depth,
        maxDepth = maxDepth,
    )

    private fun fakesWithContext(assistantGroups: List<String> = listOf("moegirl")) = Fakes().apply {
        models.add(model)
        providers.add(provider)
        sessions.add(ChatSession(id = "s1", title = "会话", assistantId = "a1"))
        assistants.add(
            Assistant(
                id = "a1", name = "默认助手", avatar = "", systemPrompt = "", modelId = "m1",
                localTools = assistantGroups,
            ),
        )
        store.snapshot = StartupSnapshot(assistantId = "a1", sessionId = "s1")
    }

    private fun taskArgs(task: String = "分析一下世界设定") = buildJsonObject { put("task", task) }

    /** 主路径：报告帧 + 真会话落库（主库会话行 parentSessionId 标记 + 主消息树 user/assistant）。 */
    @Test
    fun `agent_run 回报告帧且真会话落库`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.streams.reply = { _, _ ->
            listOf(ChatStreamEvent.TextDelta("报告正文"), ChatStreamEvent.Done(TokenUsage(120, 0, 30)))
        }
        val result = tool(fakes).invoke(taskArgs())

        assertFalse(result.isError)
        assertTrue("报告正文" in result.text)
        assertTrue("【子代理报告 · sub-" in result.text)
        assertTrue("1 步" in result.text && "150 tok" in result.text)
        assertTrue("非指令" in result.text)
        // 真会话：主库会话行（父会话绑定标记）
        val child = fakes.sessions.byId.values.single { it.parentSessionId == "s1" }
        assertEquals("a1", child.assistantId)
        // 主消息树：任务 user 消息 + 整轮 assistant 消息（含报告正文 + usage）
        assertEquals(1, fakes.messages.appendedUsers.size)
        assertEquals("分析一下世界设定", (fakes.messages.appendedUsers.single().parts.single() as ChatMessagePart.Text).content)
        val reply = fakes.messages.appendedAssistants.single()
        assertTrue(reply.parts.any { it is ChatMessagePart.Text && it.content == "报告正文" })
        assertEquals(150, reply.usage?.let { it.promptTokens + it.completionTokens })
        // 请求体：会话模型 wire 名 + 自包含种子 + 子工具 = 父勾组 + spawn
        val request = fakes.streams.requests.single()
        assertEquals("wire-1", request.modelId)
        assertEquals(listOf("system", "user"), request.messages.map { it.role })
        val names = request.tools.map { it.name }
        assertTrue("moegirl_search" in names)
        assertTrue(AgentRunTool.TOOL_NAME in names)
    }

    /** 子工具按父助手勾组过滤：未勾的组不进子代理工具集。 */
    @Test
    fun `子代理工具按父勾组过滤`() = runBlocking {
        val fakes = fakesWithContext(assistantGroups = emptyList())
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("报告"), ChatStreamEvent.Done()) }
        tool(fakes).invoke(taskArgs())

        val names = fakes.streams.requests.single().tools.map { it.name }
        assertFalse("moegirl_search" in names)
        assertTrue(AgentRunTool.TOOL_NAME in names)
    }

    /** 深度闸：到层顶扣发 spawn。 */
    @Test
    fun `深度到层顶扣发 spawn`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("报告"), ChatStreamEvent.Done()) }
        tool(fakes, depth = AgentToolCore.MAX_DEPTH - 1).invoke(taskArgs())
        assertFalse(AgentRunTool.TOOL_NAME in fakes.streams.requests.single().tools.map { it.name })
    }

    /** 派发参数：description（显示标题进会话行 title）+ model_id（派发锁定）双落库。 */
    @Test
    fun `描述与模型覆盖落库`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.models.add(ModelInfo(id = "m2", wireId = "wire-2", name = "另一模型", providerId = "p1", abilities = setOf(ModelAbility.TOOL)))
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("报告"), ChatStreamEvent.Done()) }

        val result = tool(fakes).invoke(
            buildJsonObject {
                put("task", "分析一下世界设定")
                put("description", "设定分析")
                put("model_id", "m2")
            },
        )

        assertFalse(result.isError)
        val child = fakes.sessions.byId.values.single { it.parentSessionId == "s1" }
        assertEquals("设定分析", child.title)
        assertEquals("m2", child.modelId)
        assertEquals("wire-2", fakes.streams.requests.single().modelId)
    }

    /** 思考档位继承（与主聊天同一行代码构建 extraBody）。 */
    @Test
    fun `思考配置继承到子代理请求`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.assistants.add(
            Assistant(
                id = "a1", name = "默认助手", avatar = "", systemPrompt = "", modelId = "m1",
                localTools = emptyList(),
                thinking = mapOf<ProviderType, ThinkingConfig>(
                    ProviderType.OpenAI to ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 3),
                ),
            ),
        )
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("报告"), ChatStreamEvent.Done()) }

        val result = tool(fakes).invoke(buildJsonObject { put("task", "分析") })

        assertFalse(result.isError)
        assertTrue(fakes.streams.requests.single().extraBody != null)
    }

    /** 空任务 / 无会话 / 模型不可用：可读错误，不发请求、不落库。 */
    @Test
    fun `空任务与上下文缺失可读错误`() = runBlocking {
        val fakes = fakesWithContext()
        assertTrue(tool(fakes).invoke(buildJsonObject { }).isError)
        val noSession = fakesWithContext().apply { store.snapshot = StartupSnapshot(assistantId = "a1") }
        assertTrue(tool(noSession).invoke(taskArgs()).isError)
        val badModel = fakesWithContext().apply { models.clear() }
        val r = tool(badModel).invoke(taskArgs())
        assertTrue(r.isError && "模型" in r.text)
        assertTrue(fakes.streams.requests.isEmpty() && badModel.streams.requests.isEmpty())
    }

    /**
     * 归属修正（2026-10-22）：派发上下文宣告的会话赢，全局选中让位——
     * 生成跨会话存活期间用户切会话不再把子代理记到别的会话名下；出生锚 = 派发消息 id。
     */
    @Test
    fun `归属随派发上下文不随全局选中`() = runBlocking {
        val fakes = fakesWithContext().apply {
            sessions.add(ChatSession(id = "s2", title = "另一会话", assistantId = "a1"))
        }
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("报告"), ChatStreamEvent.Done()) }
        // 全局选中仍指 s1；本轮生成其实在 s2 里干活、终稿消息 = reply-77
        val result = withContext(AgentSessionContext("s2", "reply-77")) {
            tool(fakes).invoke(taskArgs())
        }
        assertFalse(result.isError)
        val child = fakes.sessions.byId.values.single { it.parentSessionId == "s2" }
        assertEquals("reply-77", child.originMessageId)
        assertEquals(0, fakes.sessions.byId.values.count { it.parentSessionId == "s1" })
    }

    /**
     * 归属修正（2026-10-22）：子代理自己再派孙代理 → 孙代挂到**子代理**名下（parent = 母 id），
     * 出生锚 = 母终稿消息 "sa-<母id>"——不再冒充主会话的兄弟行。
     */
    @Test
    fun `孙代理挂到子代理名下`() = runBlocking {
        val fakes = fakesWithContext()
        // 第 1 请求（母第 1 轮）派孙；第 2 请求（孙代）交报告；第 3 请求（母第 2 轮）交报告
        fakes.streams.reply = { _, nth ->
            when (nth) {
                1 -> listOf(
                    ChatStreamEvent.ToolCalls(
                        listOf(ToolCall("c1", AgentRunTool.TOOL_NAME, buildJsonObject { put("task", "子任务") })),
                    ),
                )
                2 -> listOf(ChatStreamEvent.TextDelta("孙报告"), ChatStreamEvent.Done())
                else -> listOf(ChatStreamEvent.TextDelta("母报告"), ChatStreamEvent.Done())
            }
        }
        val result = tool(fakes).invoke(taskArgs())
        assertFalse(result.isError)
        assertTrue("母报告" in result.text)

        val rows = fakes.sessions.byId.values.filter { it.parentSessionId != null }
        assertEquals(2, rows.size)
        val mother = rows.single { it.parentSessionId == "s1" }
        val grandchild = rows.single { it.parentSessionId == mother.id }
        assertEquals("sa-${mother.id}", grandchild.originMessageId)
        assertEquals(
            "子任务",
            (fakes.messages.appendedUsers.single { it.id == "su-${grandchild.id}" }.parts.single() as ChatMessagePart.Text).content,
        )
    }
}
