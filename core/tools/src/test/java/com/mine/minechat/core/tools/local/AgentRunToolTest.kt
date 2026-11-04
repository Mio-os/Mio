package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [AgentRunTool] 契约测试：
 * invoke 即回 jobId + 真会话落库 + 生成委托 [FakeTurnService]（不再自己跑回环）+
 * 会话快照继承父会话、扣 agent 组 / 归属锚 / 可读错误 / 每会话活跃上限。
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
        val live = SubagentLiveBus()
        val turns = FakeTurnService()
    }

    private fun tool(fakes: Fakes) = AgentRunTool(
        AgentToolDeps(
            models = fakes.models,
            providers = fakes.providers,
            streams = fakes.streams,
            selection = ChatSelection(fakes.store, fakes.sessions),
            sessions = fakes.sessions,
            assistants = fakes.assistants,
            
            live = fakes.live,
            turns = fakes.turns,
        ),
    )

    private fun fakesWithContext(): Fakes = Fakes().apply {
        models.add(model)
        providers.add(provider)
        sessions.add(ChatSession(id = "s1", title = "会话", assistantId = "a1"))
        assistants.add(
            Assistant(
                id = "a1", name = "默认助手", avatar = "", systemPrompt = "", modelId = "m1",
                localTools = listOf("moegirl", "agent"),
            ),
        )
        store.snapshot = StartupSnapshot(assistantId = "a1", sessionId = "s1")
    }

    private fun taskArgs(task: String = "分析一下世界设定") = buildJsonObject { put("task", task) }

    private fun jobIdOf(result: com.mine.minechat.core.model.ToolResultContent): String =
        Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
            .find(result.text)?.value ?: error("结果里没有 UUID jobId：${result.text}")

    /** 主路径：invoke 立即回 jobId；后台建真会话 + 把任务交给统一生成服务（不再自拼 prompt）。 */
    @Test
    fun `agent_run 立即回且真会话落库`() = runBlocking {
        val fakes = fakesWithContext()
        val result = tool(fakes).invoke(taskArgs())

        assertFalse(result.isError)
        val jobId = jobIdOf(result)
        assertTrue("已后台启动子代理 $jobId" in result.text)
        val child = fakes.sessions.byId.getValue(jobId)
        assertEquals("s1", child.parentSessionId)
        assertEquals(SessionType.SUBAGENT, child.sessionType)
        assertEquals(1, child.depth)
        assertEquals("a1", child.assistantId)
        assertEquals(null, child.originMessageId)
        // 生成 = 统一服务：会话 id / 任务文本 / 模型 / 召回
        val request = fakes.turns.requests.single()
        assertEquals(jobId, request.sessionId)
        assertEquals("分析一下世界设定", (request.input.single() as ChatMessagePart.Text).content)
        assertEquals("m1", request.modelId)
        // #67：建行处不再改写工具勾选（「深度顶摘 agent_run」改由生成侧 scope.excludedTools 表达）——
        // 快照 = 父会话解析基座原样照抄，localTools 死列保留 agent 组不再摘
        assertEquals(listOf("moegirl", "agent"), child.config?.localTools)
    }

    /** 标题与模型覆盖落库（生成服务收到覆盖模型；会话行锁定）。 */
    @Test
    fun `标题与模型覆盖落库`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.models.add(ModelInfo(id = "m2", wireId = "wire-2", name = "另一模型", providerId = "p1", abilities = setOf(ModelAbility.TOOL)))

        val result = tool(fakes).invoke(
            buildJsonObject {
                put("task", "分析一下世界设定")
                put("title", "设定分析")
                put("model_id", "m2")
            },
        )

        assertFalse(result.isError)
        val jobId = jobIdOf(result)
        val child = fakes.sessions.byId.getValue(jobId)
        assertEquals("设定分析", child.title)
        assertEquals("m2", child.modelId)
        assertEquals("m2", fakes.turns.requests.single().modelId)
    }

    /** 会话快照继承（#67）：父会话快照原样照抄，不再摘 agent 组（排除移生成侧 scope.excludedTools）。 */
    @Test
    fun `子会话照抄父会话快照不再改写工具勾选`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.sessions.byId["s1"] = fakes.sessions.byId.getValue("s1").copy(
            config = SessionConfig.of(fakes.assistants.assistantsSnapshot().single())
                .copy(localTools = listOf("knowledge", "agent", "memory")),
        )
        val result = tool(fakes).invoke(taskArgs())
        assertFalse(result.isError)
        val child = fakes.sessions.byId.getValue(jobIdOf(result))
        assertEquals(listOf("knowledge", "agent", "memory"), child.config?.localTools, "死列照抄（agent 组的摘除归生成侧）")
    }

    /** 空任务 / 无会话 / 模型不可用：可读错误，不起后台。 */
    @Test
    fun `空任务与上下文缺失可读错误`() = runBlocking {
        val fakes = fakesWithContext()
        assertTrue(tool(fakes).invoke(buildJsonObject { }).isError)
        assertTrue(fakes.turns.requests.isEmpty())
        val noSession = fakesWithContext().apply { store.snapshot = StartupSnapshot(assistantId = "a1") }
        assertTrue(tool(noSession).invoke(taskArgs()).isError)
        val badModel = fakesWithContext().apply { models.clear() }
        val r = tool(badModel).invoke(taskArgs())
        assertTrue(r.isError && "模型" in r.text)
        assertTrue(fakes.turns.requests.isEmpty() && badModel.turns.requests.isEmpty())
    }

    /** 归属修正：派发上下文宣告的会话赢，全局选中让位；出生锚 = 派发消息 id。 */
    @Test
    fun `归属随派发上下文不随全局选中`() = runBlocking {
        val fakes = fakesWithContext().apply {
            sessions.add(ChatSession(id = "s2", title = "另一会话", assistantId = "a1"))
        }
        val result = withContext(AgentSessionContext("s2", "reply-77")) {
            tool(fakes).invoke(taskArgs())
        }
        assertFalse(result.isError)
        val jobId = jobIdOf(result)
        val child = fakes.sessions.byId.getValue(jobId)
        assertEquals("s2", child.parentSessionId)
        assertEquals("reply-77", child.originMessageId)
        assertEquals(0, fakes.sessions.byId.values.count { it.parentSessionId == "s1" })
    }

    /** 后台满额拒发（每会话活跃上限 5）：第 6 个可读错误，不排队。 */
    @Test
    fun `后台满额拒发`() = runBlocking {
        val fakes = fakesWithContext()
        // 永不收尾 = 持续占用活跃计数
        fakes.turns.resultFor = null
        val agentRun = tool(fakes)
        repeat(5) { i ->
            val r = agentRun.invoke(taskArgs("任务$i"))
            assertFalse(r.isError, "第 ${i + 1} 个应启动：${r.text}")
        }
        val sixth = agentRun.invoke(taskArgs("任务5-溢出"))
        assertTrue(sixth.isError)
        assertTrue("已达上限" in sixth.text)
    }

    /** 生成服务缺失 = 可读「启动失败」，不是「已达上限」；子行撤回，不留孤儿。 */
    @Test
    fun `生成服务缺失报启动失败并撤回子行`() = runBlocking {
        val fakes = fakesWithContext()
        val tool = AgentRunTool(
            AgentToolDeps(
                models = fakes.models,
                providers = fakes.providers,
                streams = fakes.streams,
                selection = ChatSelection(fakes.store, fakes.sessions),
                sessions = fakes.sessions,
                assistants = fakes.assistants,
                live = fakes.live,
                turns = null,
            ),
        )
        val result = tool.invoke(taskArgs())
        assertTrue(result.isError)
        assertTrue("启动失败" in result.text && "已达上限" !in result.text)
        assertEquals(0, fakes.sessions.byId.values.count { it.parentSessionId == "s1" })
    }

    /** depth 到顶：子代理会话（depth=1）不能再派孙代。 */
    @Test
    fun `子代理深度到顶拒派`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.sessions.add(
            ChatSession(
                id = "c1",
                title = "子代理",
                assistantId = "a1",
                parentSessionId = "s1",
                sessionType = SessionType.SUBAGENT,
                depth = 1,
            ),
        )
        val result = withContext(AgentSessionContext("c1", "a-child")) {
            tool(fakes).invoke(taskArgs())
        }
        assertTrue(result.isError)
        assertTrue("深度已达上限" in result.text)
    }
}