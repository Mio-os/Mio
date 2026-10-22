package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [AgentSendTool] 契约测试（真会话化 2026-10-22）：历史从主消息树重建（Text/Tool parts → PromptMessages）+
 * 追加 user + 新报告落库 / 运行中拒发 / 跨会话拒发 / 非子会话与未知 id 可读错误。
 */
class AgentSendToolTest {

    private val model = ModelInfo(
        id = "m1", wireId = "wire-1", name = "小模型", providerId = "p1",
        abilities = setOf(ModelAbility.TOOL),
    )
    private val provider = Provider(id = "p1", name = "测试商", type = ProviderType.OpenAI, enabled = true)

    private inner class Ctx {
        val models = FakeModelRepository()
        val providers = FakeProviderRepository()
        val streams = FakeStreamRepository()
        val sessions = FakeSessionRepository()
        val assistants = FakeAssistantRepository()
        val store = FakeSelectionStore()
        val messages = FakeMessageRepository()
        val live = SubagentLiveBus()

        init {
            models.add(model)
            providers.add(provider)
            sessions.add(ChatSession(id = "s1", title = "父会话", assistantId = "a1"))
            assistants.add(
                Assistant(id = "a1", name = "默认助手", avatar = "", systemPrompt = "", modelId = "m1", localTools = emptyList()),
            )
            store.snapshot = StartupSnapshot(assistantId = "a1", sessionId = "s1")
        }

        fun seedChild(id: String = "sub-1", parent: String = "s1", withHistory: Boolean = true) {
            sessions.add(ChatSession(id = id, title = "任务", assistantId = "a1", modelId = "m1", parentSessionId = parent))
            if (withHistory) {
                messages.bySession.getOrPut(id) { mutableListOf() }.apply {
                    add(com.mine.minechat.core.model.ChatMessage(id = "u1", role = ChatRole.User, parts = listOf(ChatMessagePart.Text("任务"))))
                    add(
                        com.mine.minechat.core.model.ChatMessage(
                            id = "a1r", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text("旧报告")),
                        ),
                    )
                }
            }
        }

        suspend fun send(id: String, message: String = "继续") = AgentSendTool(
            AgentToolDeps(
                models = models,
                providers = providers,
                streams = streams,
                selection = ChatSelection(store, sessions),
                sessions = sessions,
                assistants = assistants,
                childLocalTools = { emptyList() },
                messages = messages,
                live = live,
            ),
        ).invoke(buildJsonObject { put("subagent_id", id); put("message", message) })
    }

    /** 续聊：主消息树历史重建（user + assistant 文本）+ 新 user 追加 + 新报告落库。 */
    @Test
    fun `续聊带历史并追加新报告`() = runBlocking {
        val ctx = Ctx()
        ctx.seedChild()
        ctx.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("新报告"), ChatStreamEvent.Done()) }

        val result = ctx.send("sub-1")

        assertTrue(!result.isError, "应成功：${result.text}")
        assertTrue("新报告" in result.text)
        assertTrue("sub-1" in result.text)
        // 请求历史 = 树重建（任务 user + 旧 assistant）+ 新 user
        val request = ctx.streams.requests.single()
        assertEquals(listOf("user", "assistant", "user"), request.messages.map { it.role })
        assertEquals(listOf("旧报告"), request.messages[1].texts)
        assertEquals(listOf("继续"), request.messages[2].texts)
        // 落库：新 user（继续）+ 新 assistant（新报告）
        assertTrue(ctx.messages.appendedUsers.any { (it.parts.single() as ChatMessagePart.Text).content == "继续" })
        assertTrue(ctx.messages.appendedAssistants.any { it.parts.any { p -> p is ChatMessagePart.Text && p.content == "新报告" } })
    }

    /** 运行中拒发（LiveBus.runningIds 判据）。 */
    @Test
    fun `运行中拒发`() = runBlocking {
        val ctx = Ctx()
        ctx.seedChild()
        ctx.live.markRunning("sub-1")
        val result = ctx.send("sub-1")
        assertTrue(result.isError)
        assertTrue("正在运行" in result.text)
        assertTrue(ctx.streams.requests.isEmpty())
    }

    /** 跨会话拒发 + 非子会话拒发 + 未知 id 可读错误。 */
    @Test
    fun `归属校验可读错误`() = runBlocking {
        val ctx = Ctx()
        ctx.seedChild(id = "sub-x", parent = "s2")
        assertTrue(ctx.send("sub-x").let { it.isError && "不属于当前会话" in it.text })
        val normal = Ctx()
        normal.sessions.add(ChatSession(id = "plain", title = "普通会话", assistantId = "a1"))
        assertTrue(normal.send("plain").let { it.isError && "不是子代理会话" in it.text })
        assertTrue(ctx.send("sub-nope").isError)
        assertTrue(ctx.streams.requests.isEmpty())
    }
}
