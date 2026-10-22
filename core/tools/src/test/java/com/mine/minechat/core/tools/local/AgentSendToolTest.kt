package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [AgentSendTool] 契约测试（**纯后台化 2026-10-22**）：投递即回确认 + 后台续跑出新报告 /
 * 运行中拒发 / 跨会话拒发 / 非子会话与未知 id 可读错误 / 满额撤回已追加的 user 行。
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

        /** deps 唯一实例 = backgroundJobs 活跃计数唯一（run/send 混合场景必须共享）。 */
        fun deps() = AgentToolDeps(
            models = models,
            providers = providers,
            streams = streams,
            selection = ChatSelection(store, sessions),
            sessions = sessions,
            assistants = assistants,
            childLocalTools = { emptyList() },
            messages = messages,
            live = live,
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

    /** 续聊投递（纯后台化）：历史重建 + 新 user 同步落库 + 立即回确认；新报告后台产出、运行态收口。 */
    @Test
    fun `续聊投递带历史并后台产出新报告`() = runBlocking {
        val ctx = Ctx()
        ctx.seedChild()
        ctx.streams.reply = { _, _ -> listOf(ChatStreamEvent.TextDelta("新报告"), ChatStreamEvent.Done()) }

        val result = ctx.send("sub-1")

        assertTrue(!result.isError, "应成功：${result.text}")
        assertTrue("已投递给子代理 sub-1" in result.text)
        assertTrue("通知" in result.text)
        // 新 user 同步落库（投递确认之前就进树）
        assertTrue(ctx.messages.appendedUsers.any { (it.parts.single() as ChatMessagePart.Text).content == "继续" })
        // 请求历史 = 树重建（任务 user + 旧 assistant）+ 新 user
        assertTrue(awaitUntil { ctx.streams.requests.isNotEmpty() }, "后台续跑应发请求")
        val request = ctx.streams.requests.single()
        assertEquals(listOf("user", "assistant", "user"), request.messages.map { it.role })
        assertEquals(listOf("旧报告"), request.messages[1].texts)
        assertEquals(listOf("继续"), request.messages[2].texts)
        // 新报告后台落库 + 挂链尾（旧尾 = a1r）
        assertTrue(
            awaitUntil { ctx.messages.appendedAssistants.any { it.parts.any { p -> p is ChatMessagePart.Text && p.content == "新报告" } } },
            "新报告应落库",
        )
        val reply = ctx.messages.appendedAssistants.single { it.parts.any { p -> p is ChatMessagePart.Text && p.content == "新报告" } }
        assertEquals("a1r", reply.parentId)
        // 运行态收口（markEnded 统一落地——旧版三分支不落地的暗伤已修）
        assertTrue(awaitUntil { ctx.live.runningIds.value.isEmpty() }, "续跑收尾应清运行态")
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

    /** 满额投递：可读错误 + 撤回刚追加的 user 行（不留一条永远没人接的任务行）。 */
    @Test
    fun `满额投递撤回 user 行`() = runBlocking {
        val ctx = Ctx()
        ctx.seedChild()
        ctx.streams.reply = { _, _ ->
            delay(2_000)
            listOf(ChatStreamEvent.TextDelta("慢报告"), ChatStreamEvent.Done())
        }
        // 同一 deps 占满活跃帽（run 与 send 共享 backgroundJobs 计数）
        val deps = ctx.deps()
        val run = AgentRunTool(deps)
        repeat(5) { i ->
            val r = run.invoke(buildJsonObject { put("task", "占位$i") })
            assertFalse(r.isError, "第 ${i + 1} 个应启动：${r.text}")
        }
        val send = AgentSendTool(deps)
        val result = send.invoke(buildJsonObject { put("subagent_id", "sub-1"); put("message", "继续") })
        assertTrue(result.isError && "已达上限" in result.text)
        // 撤回：deleted 恰一条且是刚追加的 user 行（su-sub-1- 前缀），树里不剩孤儿任务行
        assertEquals(1, ctx.messages.deleted.size)
        assertTrue(ctx.messages.deleted.single().startsWith("su-sub-1-"))
        assertTrue(
            ctx.messages.messagesOf("sub-1").none { m -> m.parts.any { p -> p is ChatMessagePart.Text && p.content == "继续" } },
            "撤回后子会话树里不应再有这条 user 消息",
        )
    }
}
