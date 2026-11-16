package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionTimeline
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.TokenUsage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 子代理控制面契约单测（#72 M2）：列（空/运行态）/ 续话（落到子会话/拒运行中/拒他属/拒不存在）/
// 停止（真停/幂等/拒他属）+ fork 背景渲染（角色/截尾/跳非文本段）+ agent_run fork 接线（背景进任务、标题不污染）。
class AgentControlToolsTest {

    private val model = ModelInfo(id = "m1", wireId = "wire-1", name = "小模型", providerId = "p1")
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
        val messages = FakeMessageRepository()
        val forks = FakeSessionForkRepository()

        fun deps() = AgentToolDeps(
            models = models,
            providers = providers,
            streams = streams,
            selection = ChatSelection(store, sessions),
            sessions = sessions,
            assistants = assistants,
            live = live,
            turns = turns,
            messageRepo = messages,
            forks = forks,
        )
    }

    private fun fakesWithContext(): Fakes = Fakes().apply {
        models.add(model)
        providers.add(provider)
        sessions.add(ChatSession(id = "s1", title = "会话", assistantId = "a1"))
        assistants.add(Assistant(id = "a1", name = "默认助手", avatar = "", modelId = "m1"))
        store.snapshot = StartupSnapshot(assistantId = "a1", sessionId = "s1")
    }

    private fun ctx(tool: Tool, sessionId: String = "s1") = ToolCallContext(
        tool = tool,
        name = tool.definition.name,
        arguments = JsonObject(emptyMap()),
        sessionId = sessionId,
    )

    private fun child(id: String, parent: String = "s1", title: String = "子任务") = ChatSession(
        id = id,
        title = title,
        assistantId = "a1",
        parentSessionId = parent,
        sessionType = SessionType.SUBAGENT,
        depth = 1,
    )

    // —— agent_list ——

    @Test
    fun `list 空提示与运行态标注`() = runBlocking {
        val fakes = fakesWithContext()
        val list = AgentListTool(fakes.deps())
        assertTrue("还没有子代理" in list.invoke(JsonObject(emptyMap()), ctx(list)).text)

        fakes.sessions.add(child("c1", title = "调研"))
        fakes.sessions.add(child("c2", title = "写稿"))
        fakes.live.markRunning("c1")
        val out = list.invoke(JsonObject(emptyMap()), ctx(list))
        assertTrue("c1" in out.text && "运行中" in out.text, "在飞的标运行中")
        assertTrue("c2" in out.text && "空闲" in out.text, "收口的标空闲")
    }

    // —— agent_send ——

    @Test
    fun `send 续话落到子会话`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.sessions.add(child("c1"))
        val send = AgentSendTool(fakes.deps())
        val args = buildJsonObject { put("agent_id", "c1"); put("message", "把第 3 部分展开") }
        val out = send.invoke(args, ctx(send))
        assertFalse(out.isError, out.text)
        val req = fakes.turns.requests.single()
        assertEquals("c1", req.sessionId, "续话落到子会话")
        assertEquals("把第 3 部分展开", req.input.filterIsInstance<ChatMessagePart.Text>().single().content)
    }

    @Test
    fun `send 拒运行中与拒他属与拒不存在`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.sessions.add(child("c1"))
        fakes.sessions.add(child("c9", parent = "s2"))
        fakes.live.markRunning("c1")
        val send = AgentSendTool(fakes.deps())
        fun args(id: String) = buildJsonObject { put("agent_id", id); put("message", "继续") }
        assertTrue(send.invoke(args("c1"), ctx(send)).isError, "运行中拒收")
        assertTrue("运行中" in send.invoke(args("c1"), ctx(send)).text)
        assertTrue(send.invoke(args("c9"), ctx(send)).isError, "他属拒收")
        assertTrue(send.invoke(args("ghost"), ctx(send)).isError, "不存在拒收")
        assertTrue(fakes.turns.requests.isEmpty(), "全部拒在派发前")
    }

    // —— agent_interrupt ——

    @Test
    fun `interrupt 真停与空闲幂等`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.sessions.add(child("c1"))
        val interrupt = AgentInterruptTool(fakes.deps())
        fun args(id: String) = buildJsonObject { put("agent_id", id) }

        val idle = interrupt.invoke(args("c1"), ctx(interrupt))
        assertFalse(idle.isError)
        assertTrue("无需停止" in idle.text, "空闲幂等不误报")
        assertTrue(fakes.turns.cancelled.isEmpty())

        fakes.live.markRunning("c1")
        val stopped = interrupt.invoke(args("c1"), ctx(interrupt))
        assertFalse(stopped.isError)
        assertEquals(listOf("c1"), fakes.turns.cancelled, "在飞真取消")
    }

    @Test
    fun `interrupt 拒他属与拒不存在`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.sessions.add(child("c9", parent = "s2"))
        val interrupt = AgentInterruptTool(fakes.deps())
        assertTrue(interrupt.invoke(buildJsonObject { put("agent_id", "c9") }, ctx(interrupt)).isError, "他属拒")
        assertTrue(interrupt.invoke(buildJsonObject { put("agent_id", "ghost") }, ctx(interrupt)).isError, "不存在拒")
    }

    // —— fork 窗口选取（真 fork：按消息树拷贝，窗口 = 预算内最近轮） ——

    @Test
    fun `窗口按预算保尾且切口对齐轮边界`() {
        val messages = (1..50).map { i ->
            ChatMessage("m$i", ChatRole.User, listOf(ChatMessagePart.Text("行$i-".repeat(10))))
        }
        val ids = forkWindowIds(messages, maxChars = 200)
        assertTrue(ids.isNotEmpty(), "至少保最末一条")
        assertTrue("m50" in ids, "保最近内容")
        // 两位数序号每条 40 字符，预算 200 = 尾部 5 条（m46..m50 恰 200），再往前一条即超预算截断
        assertEquals((46..50).map { "m$it" }, ids)
        // 预算比单条还小：至少保最末一条
        assertEquals(listOf("m50"), forkWindowIds(messages, maxChars = 1))
    }

    @Test
    fun `窗口首条对齐用户消息且非文本段计零`() {
        val messages = listOf(
            ChatMessage("m1", ChatRole.User, listOf(ChatMessagePart.Text("你好"))),
            ChatMessage("m2", ChatRole.Assistant, listOf(ChatMessagePart.Thinking("思考"), ChatMessagePart.Text("在的"))),
            ChatMessage("m3", ChatRole.User, listOf(ChatMessagePart.Image("file:///x.png"))),
        )
        assertEquals(listOf("m1", "m2", "m3"), forkWindowIds(messages, maxChars = 1000), "预算内全拷")
        // 预算只够尾部：切口若落在助手行上，前移到窗口内第一条用户消息
        val tail = forkWindowIds(messages, maxChars = 2)
        assertEquals(listOf("m3"), tail, "纯图消息计 0 也随窗拷贝，切口对齐用户轮")
    }

    // —— agent_run 真 fork 接线 ——

    @Test
    fun `fork 窗口拷进子会话且任务原文直传`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.messages.timeline = SessionTimeline(
            messages = listOf(
                ChatMessage("m1", ChatRole.User, listOf(ChatMessagePart.Text("我们刚聊了迁移方案"))),
                ChatMessage("m2", ChatRole.Assistant, listOf(ChatMessagePart.Text("方案 A 已确认"))),
            ),
            versions = emptyMap(),
        )
        val run = AgentRunTool(fakes.deps())
        val args = buildJsonObject {
            put("task", "基于刚才的方案写实施清单")
            put("fork_parent", true)
        }
        val out = run.invoke(args, ctx(run))
        assertFalse(out.isError, out.text)
        // 真 fork：父会话窗口按消息树结构拷进子会话（不再是文本转述拼进任务）
        val (sourceId, targetId, ids) = fakes.forks.calls.single()
        assertEquals("s1", sourceId)
        assertEquals(listOf("m1", "m2"), ids)
        assertEquals(fakes.turns.requests.single().sessionId, targetId)
        // 任务原文直传（背景在 fork 的消息树里，不进任务文本）
        val taskText = fakes.turns.requests.single().input.filterIsInstance<ChatMessagePart.Text>().single().content
        assertEquals("基于刚才的方案写实施清单", taskText)
        // 标题兜底用短任务原文
        val childRow = fakes.sessions.byId.getValue(targetId)
        assertEquals("基于刚才的方案写实施清单".take(24), childRow.title)
    }

    @Test
    fun `不 fork 时任务原文直传`() = runBlocking {
        val fakes = fakesWithContext()
        fakes.messages.timeline = SessionTimeline(
            messages = listOf(ChatMessage("m1", ChatRole.User, listOf(ChatMessagePart.Text("旧对话")))),
            versions = emptyMap(),
        )
        val run = AgentRunTool(fakes.deps())
        val out = run.invoke(buildJsonObject { put("task", "独立任务") }, ctx(run))
        assertFalse(out.isError, out.text)
        val taskText = fakes.turns.requests.single().input.filterIsInstance<ChatMessagePart.Text>().single().content
        assertEquals("独立任务", taskText, "默认不带背景")
        assertTrue(fakes.forks.calls.isEmpty(), "默认不 fork")
    }
}

// 消息树假件：只喂 timeline；写方法全部空实现（控制面测试不写消息树）。
internal class FakeMessageRepository : MessageRepository {
    var timeline: SessionTimeline = SessionTimeline(messages = emptyList(), versions = emptyMap())

    override suspend fun getWindow(
        sessionId: String,
        request: com.mine.minechat.core.model.TimelineWindowRequest,
    ): com.mine.minechat.core.model.TimelineWindow = error("Unexpected display window read")
    override suspend fun getTimeline(sessionId: String): SessionTimeline = timeline
    override suspend fun hasAnyMessage(sessionId: String): Boolean = timeline.messages.isNotEmpty()
    override suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        parentId: String?,
        source: String,
    ): ChatMessage = error("测试假件不支持写")
    override suspend fun seedGreeting(
        sessionId: String,
        groupId: String,
        texts: List<String>,
        selectedIndex: Int,
        createdAt: Long,
    ): ChatMessage = error("测试假件不支持写")
    override suspend fun appendAssistant(
        sessionId: String,
        id: String,
        parentId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
        finishedAt: Long?,
    ): ChatMessage = error("测试假件不支持写")
    override suspend fun regenerate(
        existingId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
        finishedAt: Long?,
    ): ChatMessage = error("测试假件不支持写")
    override suspend fun insertSummary(
        sessionId: String,
        id: String,
        content: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String?,
    ): ChatMessage = error("测试假件不支持写")
    override suspend fun unfoldSummary(summaryId: String) = Unit
    override suspend fun versionsOf(messageId: String): List<ChatMessage> = emptyList()
    override suspend fun selectVersion(messageId: String) = Unit
    override suspend fun delete(messageId: String) = Unit
    override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage = error("测试假件不支持写")
    override suspend fun resetAfter(messageId: String) = Unit
}