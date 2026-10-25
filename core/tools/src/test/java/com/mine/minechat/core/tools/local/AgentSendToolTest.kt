package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [AgentSendTool] 契约测试（方案 A 2026-10-25）：
 * 投递即回确认 + 生成委托统一服务（不在工具侧重建历史/预写 user 行）+
 * 运行中拒发 / 跨会话拒发 / 非子会话与未知 id 可读错误 / 满额不产生孤儿任务行。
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
        val turns = FakeTurnService()

        init {
            models.add(model)
            providers.add(provider)
            sessions.add(ChatSession(id = "s1", title = "父会话", assistantId = "a1"))
            assistants.add(
                Assistant(id = "a1", name = "默认助手", avatar = "", systemPrompt = "", modelId = "m1", localTools = emptyList()),
            )
            store.snapshot = StartupSnapshot(assistantId = "a1", sessionId = "s1")
        }

        /** deps 唯一实例 = backgroundJobs 活跃计数唯一（run/send 混合场景必须共享）。 */
        fun deps() = AgentToolDeps(
            models = models,
            providers = providers,
            streams = streams,
            selection = ChatSelection(store, sessions),
            sessions = sessions,
            assistants = assistants,
            messages = messages,
            live = live,
            turns = turns,
        )

        fun seedChild(id: String = "sub-1", parent: String = "s1", withHistory: Boolean = true) {
            sessions.add(ChatSession(id = id, title = "任务", assistantId = "a1", modelId = "m1", parentSessionId = parent))
            if (withHistory) {
                messages.bySession.getOrPut(id) { mutableListOf() }.apply {
                    add(ChatMessage(id = "u1", role = ChatRole.User, parts = listOf(ChatMessagePart.Text("任务"))))
                    add(
                        ChatMessage(id = "a1r", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text("旧报告"))),
                    )
                }
            }
        }

        suspend fun send(id: String, message: String = "继续") = AgentSendTool(deps())
            .invoke(buildJsonObject { put("subagent_id", id); put("message", message) })
    }

    /** 续聊投递：只把新消息交给统一生成服务（历史/落库由服务负责），立即回确认。 */
    @Test
    fun `续聊投递委托统一生成服务`() = runBlocking {
        val ctx = Ctx()
        ctx.seedChild()

        val result = ctx.send("sub-1")

        assertTrue(!result.isError, "应成功：${result.text}")
        assertTrue("已投递给子代理 sub-1" in result.text)
        // 工具侧不再预写 user 行；服务收到的是原样消息
        assertTrue(ctx.messages.appendedUsers.isEmpty(), "工具侧不应先写 user 行")
        val request = ctx.turns.requests.single()
        assertEquals("sub-1", request.sessionId)
        assertEquals("继续", (request.input.single() as ChatMessagePart.Text).content)
        // 假服务立即收尾 → 运行态应已清
        assertTrue(ctx.live.runningIds.value.isEmpty(), "收尾应清运行态")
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
        assertTrue(ctx.turns.requests.isEmpty())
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
        assertTrue(ctx.turns.requests.isEmpty())
    }

    /** 满额投递：可读错误 + 不产生孤儿任务行（user 行由服务在准入后写，工具侧没有可撤回的行）。 */
    @Test
    fun `满额投递不留孤儿任务行`() = runBlocking {
        val ctx = Ctx()
        ctx.seedChild()
        ctx.turns.resultFor = null // 永不收尾 = 持续占活跃
        val deps = ctx.deps()
        val run = AgentRunTool(deps)
        repeat(5) { i ->
            val r = run.invoke(buildJsonObject { put("task", "占位$i") })
            assertFalse(r.isError, "第 ${i + 1} 个应启动：${r.text}")
        }
        val send = AgentSendTool(deps)
        val result = send.invoke(buildJsonObject { put("subagent_id", "sub-1"); put("message", "继续") })
        assertTrue(result.isError && "已达上限" in result.text)
        assertTrue(ctx.messages.deleted.isEmpty(), "不应有可撤回的 user 行")
        assertTrue(
            ctx.messages.messagesOf("sub-1").none { m -> m.parts.any { p -> p is ChatMessagePart.Text && p.content == "继续" } },
            "子会话树里不应出现被拒的 user 消息",
        )
    }
}