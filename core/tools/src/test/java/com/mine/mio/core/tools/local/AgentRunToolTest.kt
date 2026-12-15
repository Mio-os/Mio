package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.session.SubagentSettlement
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.SubagentLiveBus
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.StartupSnapshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// AgentRunTool 契约测试：invoke 即回 jobId + 真会话落库 + 生成委托 FakeTurnService +
// 快照继承扣 agent 组 / 归属锚 / 可读错误 / 每会话活跃上限。
class AgentRunToolTest {

    private val model = ModelInfo(
        id = "m1", wireId = "wire-1", name = "小模型", providerId = "p1",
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

    // 直调助手：显式会话身份（缺省 s1；空串 = 无会话直调哨兵），出生锚随 replyId
    private suspend fun AgentRunTool.invokeWith(
        arguments: JsonObject,
        sessionId: String = "s1",
        replyId: String? = null,
        acceptsRequiredReceipts: Boolean = false,
    ) = invoke(
        arguments,
        ToolCallContext(tool = this, name = definition.name, arguments = arguments, sessionId = sessionId,
            replyId = replyId, acceptsRequiredReceipts = acceptsRequiredReceipts),
    )

    private fun fakesWithContext(): Fakes = Fakes().apply {
        models.add(model)
        providers.add(provider)
        sessions.add(
            ChatSession(
                id = "s1", title = "会话", assistantId = "a1", modelId = "m1",
                config = SessionConfig(chatModelId = "m1", localTools = listOf("moegirl", "agent")),
            ),
        )
        assistants.add(Assistant(id = "a1", name = "默认助手", avatar = ""))
        store.snapshot = StartupSnapshot(assistantId = "a1", sessionId = "s1")
    }

    private fun taskArgs(task: String = "分析一下世界设定") = buildJsonObject { put("task", task) }

    private fun jobIdOf(result: com.mine.mio.core.model.ToolResultContent): String =
        Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
            .find(result.text)?.value ?: error("结果里没有 UUID jobId：${result.text}")

    // 主路径：invoke 立即回 jobId；后台建真会话 + 把任务交给统一生成服务。
    @Test
    fun `agent_run 立即回且真会话落库`() = runBlocking {
        val fakes = fakesWithContext()
        val result = tool(fakes).invokeWith(taskArgs())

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
        assertEquals(null, result.requiredReceiptId)
        assertEquals(null, request.requiredParentSessionId)
        assertEquals("分析一下世界设定", (request.input.single() as ChatMessagePart.Text).content)
        assertEquals("m1", request.modelId)
        // 子会话（depth=1 < MAX_DEPTH=3）完整继承父工具组（到达 MAX_DEPTH=3 时才会扣掉 agent 组）
        assertEquals(listOf("moegirl", "agent"), child.config?.localTools)
    }

    @Test
    fun `等齐派遣绑定已受理的这次子执行 即时完成也保留标识`() = runBlocking {
        val fakes = fakesWithContext()
        val args = buildJsonObject {
            put("task", "汇总依赖")
            put("require_result", true)
        }
        val result = tool(fakes).invokeWith(args, acceptsRequiredReceipts = true)

        val job = fakes.turns.requests.single()
        assertEquals(job.sessionId, jobIdOf(result))
        assertEquals("s1", job.requiredParentSessionId)
        assertEquals(SubagentSettlement.receiptId(job.sessionId, "test-run-1"), result.requiredReceiptId)
    }

    @Test
    fun `缺少轮内交付能力或等齐参数无效时不启动子会话`() = runBlocking {
        val fakes = fakesWithContext()
        val run = tool(fakes)
        val unsupported = run.invokeWith(buildJsonObject {
            put("task", "等齐")
            put("require_result", true)
        })
        val malformed = run.invokeWith(buildJsonObject {
            put("task", "等齐")
            put("require_result", "yes")
        }, acceptsRequiredReceipts = true)
        assertTrue(unsupported.isError)
        assertTrue(malformed.isError)
        assertTrue(fakes.turns.requests.isEmpty())
        assertEquals(setOf("s1"), fakes.sessions.byId.keys)
    }

    // 标题与模型覆盖落库（生成服务收到覆盖模型；会话行锁定）。
    @Test
    fun `标题与模型覆盖落库`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.models.add(ModelInfo(id = "m2", wireId = "wire-2", name = "另一模型", providerId = "p1"))

        val result = tool(fakes).invokeWith(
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

    // 会话快照继承：父会话覆盖的工具组原样下沉；到达 MAX_DEPTH（第 3 层）时扣除 agent 组。
    @Test
    fun `子会话继承父会话快照并在到顶层扣 agent 组`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.sessions.add(
            ChatSession(
                id = "s-d2",
                title = "二层子代理",
                assistantId = "a1",
                modelId = "m1",
                parentSessionId = "s1",
                sessionType = SessionType.SUBAGENT,
                depth = AgentToolCore.MAX_DEPTH - 1,
                config = SessionConfig(chatModelId = "m1", localTools = listOf("knowledge", "agent", "memory")),
            ),
        )
        val result = tool(fakes).invokeWith(taskArgs(), sessionId = "s-d2")
        assertFalse(result.isError)
        val child = fakes.sessions.byId.getValue(jobIdOf(result))
        assertEquals(AgentToolCore.MAX_DEPTH, child.depth)
        assertEquals(listOf("knowledge", "memory"), child.config?.localTools)
    }

    // 空任务 / 无会话 / 模型不可用：可读错误，不起后台。
    @Test
    fun `空任务与上下文缺失可读错误`() = runBlocking {
        val fakes = fakesWithContext()
        assertTrue(tool(fakes).invokeWith(buildJsonObject { }).isError)
        assertTrue(fakes.turns.requests.isEmpty())
        val noSession = fakesWithContext().apply { store.snapshot = StartupSnapshot(assistantId = "a1") }
        assertTrue(tool(noSession).invokeWith(taskArgs(), sessionId = "").isError)
        val badModel = fakesWithContext().apply { models.clear() }
        val r = tool(badModel).invokeWith(taskArgs())
        assertTrue(r.isError && "模型" in r.text)
        assertTrue(fakes.turns.requests.isEmpty() && badModel.turns.requests.isEmpty())
    }

    // 归属修正：派发上下文宣告的会话赢，全局选中让位；出生锚 = 派发消息 id。
    @Test
    fun `归属随派发上下文不随全局选中`() = runBlocking {
        val fakes = fakesWithContext().apply {
            sessions.add(ChatSession(id = "s2", title = "另一会话", assistantId = "a1", modelId = "m1"))
        }
        val result = tool(fakes).invokeWith(taskArgs(), sessionId = "s2", replyId = "reply-77")
        assertFalse(result.isError)
        val jobId = jobIdOf(result)
        val child = fakes.sessions.byId.getValue(jobId)
        assertEquals("s2", child.parentSessionId)
        assertEquals("reply-77", child.originMessageId)
        assertEquals(0, fakes.sessions.byId.values.count { it.parentSessionId == "s1" })
    }

    // 后台满额拒发（每会话活跃上限 12）：第 13 个可读错误，不排队。
    @Test
    fun `后台满额拒发`() = runBlocking {
        val fakes = fakesWithContext()
        // 永不收尾 = 持续占用活跃计数
        fakes.turns.resultFor = null
        val agentRun = tool(fakes)
        repeat(AgentBackgroundJobs.MAX_ACTIVE_PER_SESSION) { i ->
            val r = agentRun.invokeWith(taskArgs("任务$i"))
            assertFalse(r.isError, "第 ${i + 1} 个应启动：${r.text}")
        }
        val overflow = agentRun.invokeWith(taskArgs("任务-溢出"))
        assertTrue(overflow.isError)
        assertTrue("已达上限" in overflow.text)
    }

    // 生成服务缺失 = 可读「启动失败」，不是「已达上限」；子行撤回，不留孤儿。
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
        val result = tool.invokeWith(taskArgs())
        assertTrue(result.isError)
        assertTrue("启动失败" in result.text && "已达上限" !in result.text)
        assertEquals(0, fakes.sessions.byId.values.count { it.parentSessionId == "s1" })
    }

    // depth 到顶：到达 MAX_DEPTH（3 层）的子代理会话不能再派发下一层。
    @Test
    fun `子代理深度到顶拒派`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.sessions.add(
            ChatSession(
                id = "c3",
                title = "三层子代理",
                assistantId = "a1",
                parentSessionId = "s1",
                sessionType = SessionType.SUBAGENT,
                depth = AgentToolCore.MAX_DEPTH,
            ),
        )
        val result = tool(fakes).invokeWith(taskArgs(), sessionId = "c3")
        assertTrue(result.isError)
        assertTrue("深度已达上限" in result.text)
    }
}
