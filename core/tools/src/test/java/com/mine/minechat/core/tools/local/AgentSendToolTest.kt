package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentSession
import com.mine.minechat.core.model.SubagentStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [AgentSendTool] 契约测试（T4 续聊）：历史重建 + 新报告落库 / 运行中拒发 / 跨会话拒发 / 未知 id。
 * 假仓储见 [AgentToolTestSupport]。
 */
class AgentSendToolTest {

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
    }

    private fun setup(): Fakes = Fakes().apply {
        models.add(model)
        providers.add(provider)
        sessions.add(ChatSession(id = "s1", title = "会话", assistantId = "a1"))
        assistants.add(
            Assistant(
                id = "a1", name = "默认助手", avatar = "", systemPrompt = "", modelId = "m1",
                localTools = emptyList(),
            ),
        )
        store.snapshot = StartupSnapshot(assistantId = "a1", sessionId = "s1")
    }

    private fun deps(fakes: Fakes) = AgentToolDeps(
        models = fakes.models,
        providers = fakes.providers,
        streams = fakes.streams,
        selection = ChatSelection(fakes.store, fakes.sessions),
        sessions = fakes.sessions,
        assistants = fakes.assistants,
        childLocalTools = { emptyList() },
        subagents = fakes.subagents,
    )

    private fun seedSession(fakes: Fakes, id: String = "sub-1", status: SubagentStatus = SubagentStatus.FINISHED, parent: String = "s1") {
        fakes.subagents.sessions[id] = SubagentSession(
            id = id, parentSessionId = parent, depth = 0, task = "任务",
            status = status, modelId = "m1", providerId = "p1", createdAt = 1L,
        )
        fakes.subagents.messageLog[id] = mutableListOf(
            SubagentMessage(id = "m0", subagentId = id, seq = 0, role = "system", text = "系统"),
            SubagentMessage(id = "m1", subagentId = id, seq = 1, role = "user", text = "任务"),
            SubagentMessage(id = "m2", subagentId = id, seq = 2, role = "assistant", text = "旧报告"),
        )
    }

    private fun args(id: String, message: String = "继续") = buildJsonObject {
        put("subagent_id", id)
        put("message", message)
    }

    /** 续聊：用存库历史重建上下文（system/user/assistant + 新 user），新报告落库并更新会话行。 */
    @Test
    fun `续聊带历史并追加新报告`() = runBlocking {
        val fakes = setup()
        seedSession(fakes)
        fakes.streams.reply = { _, _ ->
            listOf(ChatStreamEvent.TextDelta("新报告"), ChatStreamEvent.Done())
        }

        val result = AgentSendTool(deps(fakes)).invoke(args("sub-1"))

        assertFalse(result.isError)
        assertTrue("新报告" in result.text)
        assertTrue("sub-1" in result.text)
        val request = fakes.streams.requests.single()
        assertEquals(listOf("system", "user", "assistant", "user"), request.messages.map { it.role })
        assertEquals(listOf("旧报告"), request.messages[2].texts) // 存库历史被重建
        assertEquals(listOf("继续"), request.messages[3].texts)
        // 会话行更新：终态 + 新报告；transcript 追加 user + 终稿（3 + 2）
        val row = fakes.subagents.sessions.getValue("sub-1")
        assertEquals(SubagentStatus.FINISHED, row.status)
        assertEquals("新报告", row.finalText)
        assertEquals(5, fakes.subagents.messageLog.getValue("sub-1").size)
    }

    /** 运行中拒发（同一时间一个子代理只跑一条）。 */
    @Test
    fun `运行中拒发`() = runBlocking {
        val fakes = setup()
        seedSession(fakes, status = SubagentStatus.RUNNING)
        val result = AgentSendTool(deps(fakes)).invoke(args("sub-1"))

        assertTrue(result.isError)
        assertTrue("正在运行" in result.text)
        assertTrue(fakes.streams.requests.isEmpty())
    }

    /** 跨会话拒发（只能续聊当前会话名下的子代理）。 */
    @Test
    fun `跨会话拒发`() = runBlocking {
        val fakes = setup()
        seedSession(fakes, parent = "s2")
        val result = AgentSendTool(deps(fakes)).invoke(args("sub-1"))

        assertTrue(result.isError)
        assertTrue("不属于当前会话" in result.text)
        assertTrue(fakes.streams.requests.isEmpty())
    }

    /** 未知 id：可读错误，不发请求。 */
    @Test
    fun `未知子代理报错`() = runBlocking {
        val fakes = setup()
        val result = AgentSendTool(deps(fakes)).invoke(args("sub-nope"))

        assertTrue(result.isError)
        assertTrue("未找到子代理会话" in result.text)
        assertTrue(fakes.streams.requests.isEmpty())
    }
}
