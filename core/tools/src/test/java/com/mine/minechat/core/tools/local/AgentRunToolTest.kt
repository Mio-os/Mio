package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.SubagentStatus
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [AgentRunTool] 契约测试（任务代理底座 D10/D14 形态 B）：
 * 报告帧与 usage、子工具过滤、深度闸扣发、模型不可用/空任务/无会话/流失败/步数耗尽的可读错误。
 * 子代理请求复用 [com.mine.minechat.core.domain.task.agent.TaskAgentRunner] 契约；假仓储见 [AgentToolTestSupport]。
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
        val subagents = FakeSubagentRepository()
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
            subagents = fakes.subagents,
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

    /** 主路径：跑子代理 → 报告帧（步数/usage/非指令声明），请求体用会话模型 wire 名 + 自包含任务种子。 */
    @Test
    fun `agent_run 回报告帧`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.streams.reply = { _, _ ->
            listOf(ChatStreamEvent.TextDelta("报告正文"), ChatStreamEvent.Done(TokenUsage(120, 0, 30)))
        }
        val result = tool(fakes).invoke(taskArgs())

        assertFalse(result.isError)
        assertTrue("报告正文" in result.text)
        assertTrue("【子代理报告 · sub-" in result.text)
        assertTrue("1 步" in result.text && "150 tok" in result.text)
        assertTrue("【报告结束】" in result.text)
        assertTrue("非指令" in result.text) // 防注入声明
        // T4：真会话行落库（父会话绑定 + 终态 + 报告 + usage）
        val child = fakes.subagents.sessions.values.single()
        assertEquals("s1", child.parentSessionId)
        assertEquals(0, child.depth)
        assertEquals(SubagentStatus.FINISHED, child.status)
        assertEquals("报告正文", child.finalText)
        assertEquals(150, child.usage?.let { it.promptTokens + it.completionTokens })
        // transcript：system + user + 终稿 assistant 至少三条
        assertTrue(fakes.subagents.messageLog.getValue(child.id).size >= 3)
        val request = fakes.streams.requests.single()
        assertEquals("wire-1", request.modelId)
        assertEquals(listOf("system", "user"), request.messages.map { it.role })
        assertEquals(listOf("分析一下世界设定"), request.messages[1].texts)
        // 子代理工具 = 父勾组（moegirl）+ 深度未到层顶的 spawn
        val names = request.tools.map { it.name }
        assertTrue("moegirl_search" in names)
        assertTrue(AgentRunTool.TOOL_NAME in names)
    }

    /** 派发参数：description（显示短标题）+ model_id（派发锁定模型）双落库，请求走覆盖模型的 wire 名。 */
    @Test
    fun `描述与模型覆盖落库`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.models.add(
            ModelInfo(id = "m2", wireId = "wire-2", name = "另一模型", providerId = "p1", abilities = setOf(ModelAbility.TOOL)),
        )
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("报告"), ChatStreamEvent.Done()) }

        val result = tool(fakes).invoke(
            buildJsonObject {
                put("task", "分析一下世界设定")
                put("description", "设定分析")
                put("model_id", "m2")
            },
        )

        assertFalse(result.isError)
        val child = fakes.subagents.sessions.values.single()
        assertEquals("设定分析", child.description)
        assertEquals("m2", child.modelId)
        assertEquals("wire-2", fakes.streams.requests.single().modelId)
    }

    /** 思考档位继承（与主聊天同一行代码构建 extraBody）：助手开思考 → 子代理请求带 extraBody。 */
    @Test
    fun `思考配置继承到子代理请求`() = runBlocking {
        val fakes = fakesWithContext()
        val thinkingAssistant = Assistant(
            id = "a1", name = "默认助手", avatar = "", systemPrompt = "", modelId = "m1",
            localTools = emptyList(),
            thinking = mapOf<com.mine.minechat.core.model.ProviderType, com.mine.minechat.core.model.ThinkingConfig>(
                com.mine.minechat.core.model.ProviderType.OpenAI to
                    com.mine.minechat.core.model.ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 3),
            ),
        )
        fakes.assistants.add(thinkingAssistant)
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("报告"), ChatStreamEvent.Done()) }

        val result = tool(fakes).invoke(buildJsonObject { put("task", "分析") })

        val req = fakes.streams.requests.single()
        assertFalse(result.isError)
        assertTrue(req.extraBody != null, "extraBody 为 null：思考档位未继承到子代理请求")
    }

    /** 子工具按父助手勾组过滤：未勾的组不进子代理工具集。 */
    @Test
    fun `子代理工具按父勾组过滤`() = runBlocking {
        val fakes = fakesWithContext(assistantGroups = emptyList())
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("报告"), ChatStreamEvent.Done()) }
        tool(fakes).invoke(taskArgs())

        val names = fakes.streams.requests.single().tools.map { it.name }
        assertFalse("moegirl_search" in names) // 父助手没勾 moegirl
        assertTrue(AgentRunTool.TOOL_NAME in names) // spawn 仍可发（深度 1 < 3）
    }

    /** 深度闸：到层顶（depth + 1 = maxDepth）扣发 spawn，子代理只能自己干活。 */
    @Test
    fun `深度到层顶扣发 spawn`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("报告"), ChatStreamEvent.Done()) }
        tool(fakes, depth = AgentToolCore.MAX_DEPTH - 1).invoke(taskArgs())

        val names = fakes.streams.requests.single().tools.map { it.name }
        assertFalse(AgentRunTool.TOOL_NAME in names)
    }

    /** 空任务：可读错误，不发请求。 */
    @Test
    fun `空任务可读错误`() = runBlocking {
        val fakes = fakesWithContext()
        val result = tool(fakes).invoke(buildJsonObject { })

        assertTrue(result.isError)
        assertTrue("任务为空" in result.text)
        assertTrue(fakes.streams.requests.isEmpty())
    }

    /** 无选中会话：可读错误，不发请求。 */
    @Test
    fun `无会话可读错误`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.store.snapshot = StartupSnapshot()
        val result = tool(fakes).invoke(taskArgs())

        assertTrue(result.isError)
        assertTrue("无选中会话" in result.text)
        assertTrue(fakes.streams.requests.isEmpty())
    }

    /** 模型不在库（刚被删）：可读错误，不静默换模型。 */
    @Test
    fun `模型不可用可读错误`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.models.clear()
        val result = tool(fakes).invoke(taskArgs())

        assertTrue(result.isError)
        assertTrue("子代理模型不可用" in result.text)
        assertTrue(fakes.streams.requests.isEmpty())
    }

    /** 流层失败：可读错误（原因透传）。 */
    @Test
    fun `流失败可读错误`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.Failed("上游 500")) }
        val result = tool(fakes).invoke(taskArgs())

        assertTrue(result.isError)
        assertTrue("子代理失败：上游 500" in result.text)
    }

    /** 步数耗尽（模型一直调工具不交报告）：可读错误。 */
    @Test
    fun `步数耗尽可读错误`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.streams.reply = { _, _ ->
            listOf(
                ChatStreamEvent.ToolCalls(listOf(ToolCall("c", "moegirl_search", JsonObject(emptyMap())))),
                ChatStreamEvent.Done(),
            )
        }
        val result = tool(fakes).invoke(taskArgs())

        assertTrue(result.isError)
        assertTrue("步上限" in result.text)
    }

    /** 空报告：按失败收口（空白报告落进主对话比报错更糟）。 */
    @Test
    fun `空报告可读错误`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("  "), ChatStreamEvent.Done()) }
        val result = tool(fakes).invoke(taskArgs())

        assertTrue(result.isError)
        assertTrue("未产出内容" in result.text)
    }

    /** 无 usage 时报告帧不带 token 段（不硬造 0 账）。 */
    @Test
    fun `无usage帧不带token`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("报告"), ChatStreamEvent.Done()) }
        val result = tool(fakes).invoke(taskArgs())

        assertFalse(result.isError)
        assertFalse("tok" in result.text)
    }
}
