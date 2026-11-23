package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.ChannelChatType
import com.mine.mio.core.domain.tool.ChannelGroupTrigger
import com.mine.mio.core.domain.tool.ChannelInboundMessage
import com.mine.mio.core.domain.tool.ChannelOutboundMessage
import com.mine.mio.core.domain.tool.ChannelPluginDescriptor
import com.mine.mio.core.domain.tool.ChannelScope
import com.mine.mio.core.domain.tool.ChannelTargetBinding
import com.mine.mio.core.domain.tool.PluginChannelAdapter
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// P2 宿主私有通道缓冲、路由持久化与 ChannelHost 入站/出站闭环单测。
class ChannelBufferAndHostTest {

    @TempDir
    lateinit var root: File

    private fun descriptor(
        scope: ChannelScope = ChannelScope.PER_CHAT,
        trigger: ChannelGroupTrigger = ChannelGroupTrigger.MENTION,
        historyLimit: Int = 2,
        keywords: List<String> = listOf("小助手"),
        binding: ChannelTargetBinding? = ChannelTargetBinding.Assistant("a1"),
    ) = ChannelPluginDescriptor(
        pluginId = "tg",
        pluginName = "Telegram",
        enabled = true,
        pollIntervalMs = 60_000L,
        defaultScope = scope,
        defaultGroupTrigger = trigger,
        historyLimit = historyLimit,
        keywords = keywords,
        missingRequiredSettings = emptyList(),
        targetBinding = binding,
        configRevision = 1L,
    )

    @Test
    fun `群聊未触发进入环形旁路缓冲，命中后合并注入并去重`() {
        val buffer = ChannelBuffer()
        val desc = descriptor(historyLimit = 2)

        assertNull(buffer.ingest(desc, ChannelInboundMessage(ChannelChatType.GROUP, "-100", messageId = "1", senderName = "甲", text = "第一句")))
        assertNull(buffer.ingest(desc, ChannelInboundMessage(ChannelChatType.GROUP, "-100", messageId = "2", senderName = "乙", text = "第二句")))
        assertNull(buffer.ingest(desc, ChannelInboundMessage(ChannelChatType.GROUP, "-100", messageId = "3", senderName = "丙", text = "第三句")))

        // 触发消息（命中关键词）
        val turn = buffer.ingest(desc, ChannelInboundMessage(ChannelChatType.GROUP, "-100", messageId = "4", senderName = "丁", text = "小助手 总结一下"))
        assertNotNull(turn)
        assertEquals("plugin:tg:group:-100", turn!!.sessionKey)
        assertTrue(!turn.promptText.contains("第一句"), "环形缓冲上限 2 条，最旧条被挤出")
        assertTrue(turn.promptText.contains("[乙]: 第二句"))
        assertTrue(turn.promptText.contains("[丙]: 第三句"))
        assertTrue(turn.promptText.contains("[丁]: 小助手 总结一下"))

        // 同 messageId 重放被去重拦截
        assertNull(buffer.ingest(desc, ChannelInboundMessage(ChannelChatType.GROUP, "-100", messageId = "4", senderName = "丁", text = "小助手 总结一下")))
    }

    @Test
    fun `SessionKey 随隔离粒度稳定区分`() {
        val msg = ChannelInboundMessage(ChannelChatType.TOPIC, "-100", threadId = "42", senderId = "u7", text = "hi")
        assertEquals("plugin:tg:topic:-100", ChannelBuffer.computeSessionKey("tg", ChannelScope.PER_CHAT, msg))
        assertEquals("plugin:tg:topic:-100:thread:42", ChannelBuffer.computeSessionKey("tg", ChannelScope.PER_THREAD, msg))
        assertEquals("plugin:tg:topic:-100:user:u7", ChannelBuffer.computeSessionKey("tg", ChannelScope.PER_USER, msg))
        assertEquals("plugin:tg:shared", ChannelBuffer.computeSessionKey("tg", ChannelScope.SHARED, msg))
    }

    @Test
    fun `ChannelHost 入站自动建会话并出站回发，NO_REPLY 静默拦截`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sessions = FakeSessions()
            val assistants = FakeAssistants()
            val messages = FakeMessages()
            val sent = mutableListOf<ChannelOutboundMessage>()
            val descriptors = MutableStateFlow(listOf(descriptor()))
            val adapter = noopAdapter(descriptors) { sent += it }
            var replyText = "你好，已收到！"
            val kernel = AgentKernel(scope)
            kernel.executor = TurnExecutor { req, listener ->
                val msgId = "msg-${System.nanoTime()}"
                messages.add(
                    req.sessionId,
                    ChatMessage(id = msgId, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(replyText))),
                )
                listener.onResult(msgId)
            }
            val activeCounts = mutableListOf<Int>()
            val routeStore = ChannelRouteStore(File(root, "channel-routes.json"))
            val host = ChannelHost(
                adapter = adapter,
                runtime = AgentRuntime(kernel),
                sessions = sessions,
                assistants = assistants,
                messages = messages,
                routeStore = routeStore,
                scope = scope,
                onActiveChannelsChanged = { activeCounts += it },
            )
            delay(100)
            assertTrue(activeCounts.contains(1), "启用通道时应触发保活计数同步")

            // 1. 正常回复 → 自动建会话 + 出站回发
            host.handleInbound(
                descriptor(),
                ChannelInboundMessage(ChannelChatType.DM, "chat-1", messageId = "m1", senderName = "Alice", text = "hi"),
            )
            delay(250)
            assertEquals(1, sent.size)
            assertEquals("chat-1", sent[0].chatId)
            assertEquals("m1", sent[0].replyToMessageId)
            assertEquals("你好，已收到！", sent[0].text)

            // 2. NO_REPLY → 静默拦截，不外发
            replyText = ChannelHost.NO_REPLY_MARKER
            host.handleInbound(
                descriptor(),
                ChannelInboundMessage(ChannelChatType.DM, "chat-1", messageId = "m2", senderName = "Alice", text = "ok"),
            )
            delay(250)
            assertEquals(1, sent.size, "NO_REPLY 不得回发外部平台")
            assertEquals(1, sessions.all().size, "同一 chat-1 复用同一个 Mio 会话")

            // 3. resetSession 后，下条消息应开启全新 Mio 会话
            val resetOk = host.handleResetSession(
                descriptor(),
                com.mine.mio.core.domain.tool.ChannelSessionRef(ChannelChatType.DM, "chat-1"),
            )
            assertTrue(resetOk, "已存在路由应被成功重置")
            replyText = "新会话回复"
            host.handleInbound(
                descriptor(),
                ChannelInboundMessage(ChannelChatType.DM, "chat-1", messageId = "m3", senderName = "Alice", text = "新话题"),
            )
            delay(250)
            assertEquals(2, sessions.all().size, "resetSession 后自动建第二个新会话")
            assertEquals(2, sent.size)
            assertEquals("新会话回复", sent[1].text)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `助手未配默认模型时自动建会话不覆写空串且继承全局或兜底模型`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sessions = FakeSessions()
            val assistants = FakeAssistants(modelId = "", configModelId = "")
            val messages = FakeMessages()
            val descriptors = MutableStateFlow(listOf(descriptor()))
            val adapter = noopAdapter(descriptors) {}
            val kernel = AgentKernel(scope)
            kernel.executor = TurnExecutor { _, listener -> listener.onResult(null) }
            val host = ChannelHost(
                adapter = adapter,
                runtime = AgentRuntime(kernel),
                sessions = sessions,
                assistants = assistants,
                messages = messages,
                routeStore = ChannelRouteStore(File(root, "routes-fallback.json")),
                scope = scope,
                fallbackModelId = { "global-fallback-model" },
            )
            host.handleInbound(
                descriptor(),
                ChannelInboundMessage(ChannelChatType.DM, "chat-9", messageId = "m9", senderName = "Bob", text = "hello"),
            )
            val created = sessions.all().single()
            assertEquals("global-fallback-model", created.modelId)
            assertEquals("global-fallback-model", created.config?.chatModelId)
        } finally {
            scope.cancel()
        }
    }

    private fun noopAdapter(
        descriptors: MutableStateFlow<List<ChannelPluginDescriptor>>,
        onSend: (ChannelOutboundMessage) -> Unit,
    ) = object : PluginChannelAdapter {
        override val descriptors = descriptors
        override suspend fun poll(
            pluginId: String,
            onEmit: (ChannelInboundMessage) -> Unit,
            onResetSession: (com.mine.mio.core.domain.tool.ChannelSessionRef) -> Boolean,
            onStop: (com.mine.mio.core.domain.tool.ChannelSessionRef) -> Boolean,
        ) = Unit
        override suspend fun send(pluginId: String, outbound: ChannelOutboundMessage) = onSend(outbound)
    }

    private class FakeAssistants(
        modelId: String = "m1",
        private val configModelId: String = "",
    ) : AssistantRepository {
        private val item = Assistant(id = "a1", name = "默认助手", avatar = "", modelId = modelId)
        override val assistants: Flow<List<Assistant>> = flowOf(listOf(item))
        override fun assistantsSnapshot(): List<Assistant> = listOf(item)
        override suspend fun assistantsNow(): List<Assistant> = listOf(item)
        override suspend fun getById(id: String): Assistant? = item.takeIf { it.id == id }
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
        override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig(chatModelId = configModelId)
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
    }

    private class FakeSessions : SessionRepository {
        private val map = linkedMapOf<String, ChatSession>()
        fun all() = map.values.toList()
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(map.values.toList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(map.values.toList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = map.keys.toList()
        override suspend fun mainSessionIds(): List<String> = map.keys.toList()
        override suspend fun getById(id: String): ChatSession? = map[id]
        override fun observeById(id: String): Flow<ChatSession?> = flowOf(map[id])
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) { map[session.id] = session }
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
        override suspend fun delete(id: String) { map.remove(id) }
        override suspend fun delete(ids: List<String>) { ids.forEach(map::remove) }
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
    }

    private class FakeMessages : MessageRepository {
        private val bySession = mutableMapOf<String, MutableList<ChatMessage>>()
        fun add(sessionId: String, msg: ChatMessage) {
            bySession.getOrPut(sessionId) { mutableListOf() }.add(msg)
        }
        override suspend fun getTimeline(sessionId: String) =
            com.mine.mio.core.model.SessionTimeline(bySession[sessionId].orEmpty(), emptyMap())
        override suspend fun getWindow(sessionId: String, request: com.mine.mio.core.model.TimelineWindowRequest) =
            error("unused")
        override suspend fun hasAnyMessage(sessionId: String): Boolean = !bySession[sessionId].isNullOrEmpty()
        override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, parentId: String?, source: String) =
            ChatMessage(id = id, role = ChatRole.User, parts = parts).also { add(sessionId, it) }
        override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: com.mine.mio.core.model.ReceiptPlacement?) = Unit
        override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long) =
            ChatMessage(id = groupId, role = ChatRole.Assistant, parts = emptyList())
        override suspend fun appendAssistant(
            sessionId: String, id: String, parentId: String, parts: List<ChatMessagePart>,
            modelId: String?, usage: com.mine.mio.core.model.TokenUsage?, lastUsage: com.mine.mio.core.model.TokenUsage?,
            stats: com.mine.mio.core.model.GenerationStats?, createdAt: Long, finishedAt: Long?,
        ) = ChatMessage(id = id, role = ChatRole.Assistant, parts = parts).also { add(sessionId, it) }
        override suspend fun regenerate(
            existingId: String, id: String, parts: List<ChatMessagePart>,
            modelId: String?, usage: com.mine.mio.core.model.TokenUsage?, lastUsage: com.mine.mio.core.model.TokenUsage?,
            stats: com.mine.mio.core.model.GenerationStats?, createdAt: Long, finishedAt: Long?,
        ) = ChatMessage(id = id, role = ChatRole.Assistant, parts = parts)
        override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?) =
            ChatMessage(id = id, role = ChatRole.Assistant, parts = emptyList())
        override suspend fun unfoldSummary(summaryId: String) = Unit
        override suspend fun versionsOf(messageId: String): List<ChatMessage> = emptyList()
        override suspend fun selectVersion(messageId: String) = Unit
        override suspend fun delete(messageId: String) = Unit
        override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>) =
            ChatMessage(id = messageId, role = ChatRole.User, parts = parts)
        override suspend fun resetAfter(messageId: String) = Unit
    }
}
