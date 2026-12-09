package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginDirectedEvent
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginRuntimeAdapter
import com.mine.mio.core.domain.tool.PluginRuntimeDescriptor
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginSignalEvents
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.KernelStore
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// PluginHostApiImpl + PluginDaemonRunner 单测：
// 1) createSession 必须绑定已存在助手，且只继承助手显式配置的模型（不偷用全局残留模型兜底）；
// 2) 未获批 messages.read 的插件仅收到自己触发回合的 turn.ended，绝不窃听普通用户聊天；
// 3) 获批 messages.read 的插件可接收全会话事件；deleteSession 广播 session.deleted。
class PluginHostApiAndDaemonTest {

    @Test
    fun `createSession 强校验绑定助手且无配置模型时不隐式兜底全局模型`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sessions = FakeSessions()
            val assistants = FakeAssistants(modelId = "", configModelId = "")
            val messages = FakeMessages()
            val models = FakeModels()
            val runtime = AgentRuntime(AgentKernel(scope, KernelStore.Noop).apply { executor = TurnExecutor { _, _ -> Unit } })
            val api = PluginHostApiImpl(
                sessions = sessions,
                assistants = assistants,
                messages = messages,
                models = models,
                runtime = runtime,
                fallbackModelId = { "global-model-1" },
            )
            // 未传 assistantId 或助手不存在直接拒绝
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { api.createSession(PluginCreateSessionInput(title = "无助手")) }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { api.createSession(PluginCreateSessionInput(assistantId = "missing", title = "不存在")) }
            }

            // 助手未显式配置模型时，新会话严格为 null（不继承 global-model-1）
            val noModel = api.createSession(PluginCreateSessionInput(assistantId = "a1", title = "Telegram · 小明"))
            assertNull(noModel.modelId)
            assertEquals("", sessions.getById(noModel.id)?.config?.chatModelId)
            assertEquals("global-model-1", api.getDefaultModel()?.id)

            // 删除助手后，旧会话发消息也必须拒绝
            assistants.delete("a1")
            assertThrows(IllegalStateException::class.java) {
                runBlocking { api.sendAgentMessage("tg_bot", noModel.id, PluginAgentSendInput(text = "还在吗")) }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `PluginDaemonRunner 严格隔离未授权插件的回合事件并正确投递自有回合`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sessions = FakeSessions()
            val assistants = FakeAssistants(modelId = "m1")
            val messages = FakeMessages()
            val models = FakeModels()
            val kernel = AgentKernel(scope = scope, store = KernelStore.Noop).apply {
                executor = TurnExecutor { req, listener ->
                    val mid = "reply-${req.sessionId}-${System.nanoTime()}"
                    messages.add(req.sessionId, ChatMessage(id = mid, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text("回复:${req.sessionId}"))))
                    listener.onResult(mid)
                }
            }
            val runtime = AgentRuntime(kernel)
            val receivedByPlugin = mutableMapOf<String, MutableList<PluginRuntimeEvent>>()
            val descriptors = MutableStateFlow(
                listOf(
                    descriptor("tg_private", setOf(PluginPermission.RUNTIME.key, PluginPermission.AGENT_SEND.key)),
                    descriptor("auditor", setOf(PluginPermission.RUNTIME.key, PluginPermission.MESSAGES_READ.key, PluginPermission.SESSIONS_READ.key)),
                ),
            )
            val adapter = object : PluginRuntimeAdapter {
                override val descriptors = descriptors
                override suspend fun start(pluginId: String) = Unit
                override suspend fun poll(pluginId: String) = Unit
                override suspend fun dispatchEvent(pluginId: String, event: PluginRuntimeEvent) {
                    receivedByPlugin.getOrPut(pluginId) { mutableListOf() }.add(event)
                }
            }
            val activeCounts = mutableListOf<Int>()
            val daemon = PluginDaemonRunner(
                adapter = adapter,
                runtime = runtime,
                scope = scope,
                onActivePluginsChanged = { activeCounts += it },
            )
            val api = PluginHostApiImpl(
                sessions = sessions,
                assistants = assistants,
                messages = messages,
                models = models,
                runtime = runtime,
                onRunSubmitted = daemon::registerPluginRun,
                onSessionDeleted = daemon::notifySessionDeleted,
            )
            delay(100)

            // 1) 普通用户在 App 内发起的会话回合：未声明 messages.read 的 tg_private 绝不能收到
            val userSession = api.createSession(PluginCreateSessionInput(assistantId = "a1", title = "私人聊天"))
            daemon.emitSignal(PluginRuntimeEvent(type = PluginSignalEvents.TURN_COMMITTED, sessionId = userSession.id, runId = "user-run-1", messageId = "m-user-1"))
            delay(150)
            assertTrue(receivedByPlugin["tg_private"].orEmpty().isEmpty())
            assertEquals(1, receivedByPlugin["auditor"].orEmpty().size)
            assertFalse(receivedByPlugin["auditor"]!!.single().initiatedBySelf)
            assertTrue(receivedByPlugin["auditor"]!!.single().seq > 0L)

            // 2) tg_private 自己发起的回合：tg_private 能收到轻量信号且 initiatedBySelf=true
            val tgSession = api.createSession(PluginCreateSessionInput(assistantId = "a1", title = "TG 会话"))
            val sent = api.sendAgentMessage("tg_private", tgSession.id, PluginAgentSendInput(text = "你好"))
            daemon.emitSignal(PluginRuntimeEvent(type = PluginSignalEvents.TURN_COMMITTED, sessionId = tgSession.id, runId = sent.runId, messageId = "m-tg-1"), originPluginId = "tg_private")
            delay(150)
            val tgEvents = receivedByPlugin["tg_private"].orEmpty()
            assertEquals(1, tgEvents.size)
            assertEquals(PluginSignalEvents.TURN_COMMITTED, tgEvents[0].type)
            assertTrue(tgEvents[0].initiatedBySelf)
            assertEquals("m-tg-1", tgEvents[0].messageId)

            // 3) 删会话事件只推给具备 sessions.read 的订阅者
            api.deleteSession(tgSession.id)
            delay(150)
            assertTrue(receivedByPlugin["auditor"].orEmpty().any { it.type == PluginSignalEvents.SESSION_DELETED && it.sessionId == tgSession.id })
            assertTrue(activeCounts.last() == 2)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `PluginDaemonRunner 按顺序派发定向 WS 事件、拦截无权限插件并在停用时调用 stop`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val kernel = AgentKernel(scope = scope, store = KernelStore.Noop).apply {
                executor = TurnExecutor { _, _ -> Unit }
            }
            val runtime = AgentRuntime(kernel)
            val directedFlow = MutableSharedFlow<PluginDirectedEvent>(extraBufferCapacity = 32)
            val received = mutableMapOf<String, MutableList<String>>()
            val stopped = mutableListOf<String>()
            val descriptors = MutableStateFlow(
                listOf(
                    descriptor("ws_ok", setOf(PluginPermission.RUNTIME.key, PluginPermission.WEBSOCKET.key)),
                    descriptor("ws_denied", setOf(PluginPermission.RUNTIME.key)),
                ),
            )
            val adapter = object : PluginRuntimeAdapter {
                override val descriptors = descriptors
                override val directedEvents = directedFlow
                override suspend fun start(pluginId: String) = Unit
                override suspend fun poll(pluginId: String) = Unit
                override suspend fun dispatchEvent(pluginId: String, event: PluginRuntimeEvent) {
                    received.getOrPut(pluginId) { mutableListOf() }.add("${event.type}:${event.text}")
                }
                override fun stop(pluginId: String) { stopped += pluginId }
            }
            PluginDaemonRunner(adapter = adapter, runtime = runtime, scope = scope)
            delay(100)

            directedFlow.tryEmit(PluginDirectedEvent("ws_ok", PluginRuntimeEvent(PluginSignalEvents.WS_OPEN, connectionId = "c1")))
            directedFlow.tryEmit(PluginDirectedEvent("ws_ok", PluginRuntimeEvent(PluginSignalEvents.WS_MESSAGE, connectionId = "c1", text = "first")))
            directedFlow.tryEmit(PluginDirectedEvent("ws_ok", PluginRuntimeEvent(PluginSignalEvents.WS_MESSAGE, connectionId = "c1", text = "second")))
            directedFlow.tryEmit(PluginDirectedEvent("ws_denied", PluginRuntimeEvent(PluginSignalEvents.WS_MESSAGE, connectionId = "c1", text = "blocked")))
            delay(150)

            assertEquals(listOf("ws.open:", "ws.message:first", "ws.message:second"), received["ws_ok"])
            assertTrue(received["ws_denied"].orEmpty().isEmpty())

            descriptors.value = descriptors.value.map { if (it.pluginId == "ws_ok") it.copy(enabled = false) else it }
            delay(100)
            assertTrue("ws_ok" in stopped)
        } finally {
            scope.cancel()
        }
    }

    private fun descriptor(id: String, perms: Set<String>) = PluginRuntimeDescriptor(
        pluginId = id,
        pluginName = id,
        enabled = true,
        hasOnStart = false,
        hasOnPoll = false,
        hasOnEvent = true,
        pollIntervalMs = 5_000L,
        subscribedEvents = PluginSignalEvents.RUNTIME_EVENTS,
        permissions = perms,
        missingRequiredSettings = emptyList(),
        configRevision = 0L,
    )

    private class FakeAssistants(modelId: String = "m1", private val configModelId: String = "") : AssistantRepository {
        private val map = linkedMapOf("a1" to Assistant(id = "a1", name = "默认助手", avatar = ""))
        override val assistants: Flow<List<Assistant>> = flowOf(map.values.toList())
        override fun assistantsSnapshot() = map.values.toList()
        override suspend fun assistantsNow() = map.values.toList()
        override suspend fun getById(id: String) = map[id]
        override suspend fun upsert(assistant: Assistant) { map[assistant.id] = assistant }
        override suspend fun delete(id: String) { map.remove(id) }
        override suspend fun copy(id: String) = null
    }

    private class FakeModels : ModelRepository {
        private val item = ModelInfo(id = "global-model-1", wireId = "gpt-test", name = "TestModel", providerId = "p1")
        override val models: Flow<List<ModelInfo>> = flowOf(listOf(item))
        override fun modelsSnapshot() = listOf(item)
        override suspend fun getById(id: String) = item.takeIf { it.id == id }
        override suspend fun getByProvider(providerId: String) = listOf(item)
        override suspend fun upsert(model: ModelInfo) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private class FakeSessions : SessionRepository {
        private val map = linkedMapOf<String, ChatSession>()
        override fun observeByAssistant(assistantId: String) = flowOf(map.values.filter { it.assistantId == assistantId })
        override fun observeMainSessions() = flowOf(map.values.toList())
        override fun observeChildren(parentSessionId: String) = flowOf(emptyList<ChatSession>())
        override suspend fun sessionIdsOfAssistant(assistantId: String) = map.keys.toList()
        override suspend fun mainSessionIds() = map.keys.toList()
        override suspend fun getById(id: String) = map[id]
        override fun observeById(id: String) = flowOf(map[id])
        override suspend fun latestWithMessages(assistantId: String) = null
        override suspend fun upsert(session: ChatSession) { map[session.id] = session }
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
            map[sessionId]?.let { map[sessionId] = it.copy(config = transform(it.config)) }
        }
        override suspend fun delete(id: String) { map.remove(id) }
        override suspend fun delete(ids: List<String>) { ids.forEach(map::remove) }
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long) = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
    }

    private class FakeMessages : MessageRepository {
        private val bySession = mutableMapOf<String, MutableList<ChatMessage>>()
        fun add(sessionId: String, msg: ChatMessage) { bySession.getOrPut(sessionId) { mutableListOf() }.add(msg) }
        override suspend fun getTimeline(sessionId: String) = SessionTimeline(bySession[sessionId].orEmpty(), emptyMap())
        override suspend fun getWindow(sessionId: String, request: com.mine.mio.core.model.TimelineWindowRequest) = error("unused")
        override suspend fun hasAnyMessage(sessionId: String) = !bySession[sessionId].isNullOrEmpty()
        override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, source: String) =
            ChatMessage(id = id, role = ChatRole.User, parts = parts).also { add(sessionId, it) }
        override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: com.mine.mio.core.model.ReceiptPlacement?) = Unit
        override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long) =
            ChatMessage(id = groupId, role = ChatRole.Assistant, parts = emptyList())
        override suspend fun appendAssistant(
            sessionId: String, id: String, parts: List<ChatMessagePart>,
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
        override suspend fun versionsOf(messageId: String) = emptyList<ChatMessage>()
        override suspend fun selectVersion(messageId: String) = Unit
        override suspend fun delete(messageId: String) = Unit
        override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>) = ChatMessage(id = messageId, role = ChatRole.User, parts = parts)
        override suspend fun resetAfter(messageId: String) = Unit
    }
}
