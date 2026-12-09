package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.domain.harness.HarnessEventBus
import com.mine.mio.core.domain.harness.HarnessScopeMatch
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.SubagentEndContext
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.lifecycle.TurnSettledContext
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeDocumentSource
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.tool.PluginAgentSteerInput
import com.mine.mio.core.domain.tool.PluginCreateKnowledgeBaseInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginCustomEventPayload
import com.mine.mio.core.domain.tool.PluginImportKnowledgeTextInput
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginRuntimeAdapter
import com.mine.mio.core.domain.tool.PluginRuntimeDescriptor
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginSignalEvents
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.KernelStore
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.KnowledgeDocument
import com.mine.mio.core.model.KnowledgeDocumentStatus
import com.mine.mio.core.model.KnowledgeSearchResult
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 端到端验证统一信号灯总线（UnifiedSignalBridge + PluginDaemonRunner）与新增宿主 API：
// 1) 唯一信号灯 + 前缀通配订阅 + 单调递增 seq + custom.* 跨插件广播；
// 2) mio.messages 完整无损 Part 投影（Text/Thinking/Tool/Image/Document/Summary/Deliverable/A2ui/McpApp）；
// 3) mio.sessions.getConfig/updateConfig 合并更新、mio.agent.steer/regenerate/compact 与 mio.knowledge 写口。
class UnifiedSignalBusAndPluginApiTest {

    @Test
    fun `UnifiedSignalBridge 将全链路事件与 custom 信号灯统一按订阅表轻量化广播`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val registry = TurnPipelineRegistry()
            val bus = HarnessEventBus()
            val kernel = AgentKernel(scope, KernelStore.Noop).apply { executor = TurnExecutor { _, _ -> Unit } }
            val runtime = AgentRuntime(kernel)

            val received = mutableMapOf<String, MutableList<PluginRuntimeEvent>>()
            val descriptors = MutableStateFlow(
                listOf(
                    desc("wildcard_auditor", setOf("turn.*", "tool.*", "subagent.*", "compact.*", "session.*"), setOf(PluginPermission.RUNTIME.key, PluginPermission.MESSAGES_READ.key, PluginPermission.SESSIONS_READ.key)),
                    desc("custom_watcher", setOf("custom.order.*"), setOf(PluginPermission.RUNTIME.key)),
                    desc("unsubscribed", setOf("ws.open"), setOf(PluginPermission.RUNTIME.key, PluginPermission.WEBSOCKET.key)),
                ),
            )
            val adapter = object : PluginRuntimeAdapter {
                override val descriptors = descriptors
                override suspend fun start(pluginId: String) = Unit
                override suspend fun poll(pluginId: String) = Unit
                override suspend fun dispatchEvent(pluginId: String, event: PluginRuntimeEvent) {
                    received.getOrPut(pluginId) { mutableListOf() } += event
                }
            }
            val daemon = PluginDaemonRunner(adapter, runtime, scope)
            val signalBridge = UnifiedSignalBridge(registry, daemon, bus)
            try {
                delay(80)
                registry.turnPipeline("s1").notifyCommitted(
                    TurnCommittedContext("s1", "m1", listOf(ChatMessagePart.Text("hi")), RunSource.USER, RunContext.user("s1")),
                    backgroundScope = scope,
                )
                registry.turnPipeline("s1").runTurnSettled(TurnSettledContext("s1", "r1", "completed", "a1"))
                val dummyTool = object : Tool {
                    override val definition = ToolDefinition("read_file", "read", JsonObject(emptyMap()), ToolSource.LOCAL, "fs")
                    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("ok")
                }
                registry.stepHookBus.toolPostExecute(
                    ToolCallContext(dummyTool, "read_file", JsonObject(emptyMap()), "s1", "c1"),
                    ToolResultContent("ok"),
                )
                registry.subagentPipeline("sub-1").runEnd(
                    SubagentEndContext("sub-1", "s1", "a1", "worker", "completed", "done", null, 42L),
                )
                registry.sessionPipeline("s1", "a1").run(SessionLifecycleInput("s1", "a1", SessionLifecycleSource.COMPACT))
                bus.emitRaw(
                    eventName = "custom.order.paid",
                    payload = PluginCustomEventPayload(sourcePluginId = "plugin_pay", rawJson = """{"orderId":"ord-9"}"""),
                    match = HarnessScopeMatch(sessionId = "s1"),
                )
                delay(150)

                val auditorEvents = received["wildcard_auditor"].orEmpty()
                val auditorTypes = auditorEvents.map { it.type }
                assertTrue(PluginSignalEvents.TURN_COMMITTED in auditorTypes)
                assertTrue(PluginSignalEvents.TURN_SETTLED in auditorTypes)
                assertTrue(PluginSignalEvents.TOOL_AFTER in auditorTypes)
                assertTrue(PluginSignalEvents.SUBAGENT_END in auditorTypes)
                assertTrue(PluginSignalEvents.SESSION_COMPACT in auditorTypes)
                assertTrue(PluginSignalEvents.COMPACT_DONE in auditorTypes)
                // 单调递增 seq
                assertEquals(auditorEvents.map { it.seq }.sorted(), auditorEvents.map { it.seq })
                assertTrue(auditorEvents.all { it.seq > 0L && it.timestamp > 0L })

                // 自定义信号灯无需 messages.read 即可精准触发订阅方
                val customEvents = received["custom_watcher"].orEmpty()
                assertEquals(1, customEvents.size)
                assertEquals("custom.order.paid", customEvents[0].type)
                assertEquals("plugin_pay", customEvents[0].sourcePluginId)
                assertEquals("ord-9", customEvents[0].data?.get("orderId")?.jsonPrimitive?.content)

                // 未订阅这些灯的插件零唤醒
                assertTrue(received["unsubscribed"].orEmpty().isEmpty())
            } finally {
                signalBridge.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `PluginHostApiImpl 完整投影消息分片并支持 SessionConfig 合并读写与 steer regenerate compact`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sessions = MemSessions()
            val assistants = MemAssistants()
            val messages = MemMessages()
            val models = MemModels()
            val kernel = AgentKernel(scope, KernelStore.Noop).apply { executor = TurnExecutor { _, _ -> Unit } }
            val runtime = AgentRuntime(kernel)

            var regeneratedTarget: String? = null
            var compactedSession: String? = null
            val fakeCommands = object : AgentCommands {
                override suspend fun submitExternal(sessionId: String, parts: List<ChatMessagePart>) = "r"
                override suspend fun submitCard(sessionId: String, text: String) = Unit
                override suspend fun cancelRun(runId: String) = false
                override suspend fun cancelSession(sessionId: String) = false
                override fun stopSession(sessionId: String) = Unit
                override fun stopAndSendPending(sessionId: String, expectedRunId: String, pendingId: String) = false
                override fun held(sessionId: String) = false
                override fun busy(sessionId: String) = false
                override fun pending(sessionId: String) = flowOf(emptyList<com.mine.mio.core.domain.session.PendingMessage>())
                override suspend fun enqueue(sessionId: String, parts: List<ChatMessagePart>) = true
                override fun promote(sessionId: String, id: String) = false
                override fun removePending(sessionId: String, id: String) = false
                override fun takePending(sessionId: String, id: String): List<ChatMessagePart>? = null
                override suspend fun regenerate(sessionId: String, messageId: String, replyId: String): String {
                    regeneratedTarget = messageId
                    return "run-regen-1"
                }
                override suspend fun edit(sessionId: String, messageId: String, text: String) = Unit
                override suspend fun deleteMessage(sessionId: String, messageId: String) = Unit
                override suspend fun selectVersion(sessionId: String, versionId: String) = Unit
                override suspend fun chooseModel(sessionId: String?, assistantId: String, modelId: String) = Unit
                override suspend fun compress(sessionId: String): BudgetOutcome {
                    compactedSession = sessionId
                    val summaryMsg = ChatMessage("sum-1", ChatRole.Assistant, listOf(ChatMessagePart.Summary("阶段总结", "m1", "m2")))
                    return BudgetOutcome.Compressed(listOf(summaryMsg), foldedCount = 2)
                }
            }
            val updatedEvents = mutableListOf<String>()
            val api = PluginHostApiImpl(
                sessions = sessions,
                assistants = assistants,
                messages = messages,
                models = models,
                runtime = runtime,
                onSessionUpdated = { sid, _ -> updatedEvents += sid },
                agentCommandsProvider = { fakeCommands },
            )
            val created = api.createSession(PluginCreateSessionInput(assistantId = "a1", title = "测试"))
            messages.add(
                created.id,
                ChatMessage(
                    id = "m-rich",
                    role = ChatRole.Assistant,
                    parts = listOf(
                        ChatMessagePart.Thinking("思考内容", createdAt = 1L, finishedAt = 2L),
                        ChatMessagePart.Tool(name = "read_file", content = "文件内容", arguments = """{"path":"x"}""", toolCallId = "tc1"),
                        ChatMessagePart.Text("最终回复"),
                        ChatMessagePart.Image("file:///img.png"),
                        ChatMessagePart.Document("file:///a.pdf", "a.pdf"),
                        ChatMessagePart.Deliverable("file:///out.zip", "打包产物"),
                        ChatMessagePart.A2ui("<a2ui-json>{}</a2ui-json>"),
                        ChatMessagePart.McpApp("srv", "tool", "ui://a", title = "视图"),
                    ),
                ),
            )
            val msg = api.getMessage(created.id, "m-rich")
            assertNotNull(msg)
            assertEquals("最终回复", msg!!.text)
            assertEquals(listOf("file:///img.png"), msg.images)
            assertEquals(
                listOf("thinking", "tool", "text", "image", "document", "deliverable", "a2ui", "mcp_app"),
                msg.parts.map { it.type },
            )
            assertEquals("tc1", msg.parts[1].toolCallId)
            assertEquals(true, msg.parts[6].closed)

            // SessionConfig 合并读写
            val cfgBefore = api.getSessionConfig(created.id)
            assertNotNull(cfgBefore)
            val cfgAfter = api.updateSessionConfig(
                created.id,
                buildJsonObject {
                    put("presetId", "p-new")
                    put("memoryAutoExtract", true)
                },
            )
            assertEquals("p-new", cfgAfter["presetId"]?.jsonPrimitive?.content)
            assertEquals("true", cfgAfter["memoryAutoExtract"]?.jsonPrimitive?.content)
            assertTrue(created.id in updatedEvents)

            // steer / regenerate / compact
            val steer = api.steerAgent("p1", created.id, PluginAgentSteerInput(text = "补充一下"))
            assertTrue(steer.queued)
            val regen = api.regenerateAgent("p1", created.id)
            assertTrue(regen.started)
            assertEquals("m-rich", regeneratedTarget)
            assertEquals("run-regen-1", regen.runId)
            val compact = api.compactSession(created.id)
            assertTrue(compact.compacted)
            assertEquals(created.id, compactedSession)
            assertEquals("阶段总结", compact.summary)
            assertEquals(2, compact.foldedCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `PluginHostExtendedApiImpl 知识库建库导入文档与删库闭环`() = runBlocking {
        val kbRepo = MemKnowledgeBases()
        val idxRepo = MemKnowledgeIndex()
        val ext = PluginHostExtendedApiImpl(
            sessions = MemSessions(),
            memory = unusedProxy(),
            knowledgeBases = kbRepo,
            knowledgeIndex = idxRepo,
            presets = unusedProxy(),
            regexes = unusedProxy(),
            toolCatalog = lazy { error("unused") },
            toolDispatcher = lazy { error("unused") },
        )
        val kb = ext.createKnowledgeBase(PluginCreateKnowledgeBaseInput(name = "项目文档", topK = 8))
        assertEquals("项目文档", kb.name)
        assertEquals(8, kb.topK)

        val doc = ext.importKnowledgeText(kb.id, PluginImportKnowledgeTextInput(fileName = "guide.md", text = "Mio 架构说明"))
        assertEquals("guide.md", doc.name)
        assertEquals("ready", doc.status)
        assertEquals(1, ext.listKnowledgeDocuments(kb.id).size)

        assertTrue(ext.deleteKnowledgeDocument(doc.id))
        assertEquals(0, ext.listKnowledgeDocuments(kb.id).size)
        assertTrue(ext.deleteKnowledgeBase(kb.id))
        assertFalse(ext.deleteKnowledgeBase(kb.id))
    }

    private fun desc(id: String, events: Set<String>, perms: Set<String>) = PluginRuntimeDescriptor(
        pluginId = id, pluginName = id, enabled = true, hasOnStart = false, hasOnPoll = false, hasOnEvent = true,
        pollIntervalMs = 5_000L, subscribedEvents = events, permissions = perms, missingRequiredSettings = emptyList(), configRevision = 0L,
    )

    private class MemAssistants : AssistantRepository {
        private val map = linkedMapOf("a1" to Assistant("a1", "Mio", ""))
        override val assistants: Flow<List<Assistant>> = flowOf(map.values.toList())
        override fun assistantsSnapshot() = map.values.toList()
        override suspend fun assistantsNow() = map.values.toList()
        override suspend fun getById(id: String) = map[id]
        override suspend fun upsert(assistant: Assistant) { map[assistant.id] = assistant }
        override suspend fun delete(id: String) { map.remove(id) }
        override suspend fun copy(id: String) = null
    }

    private class MemModels : ModelRepository {
        private val item = ModelInfo("m1", "gpt-5", "GPT", "p1")
        override val models: Flow<List<ModelInfo>> = flowOf(listOf(item))
        override fun modelsSnapshot() = listOf(item)
        override suspend fun getById(id: String) = item.takeIf { it.id == id }
        override suspend fun getByProvider(providerId: String) = listOf(item)
        override suspend fun upsert(model: ModelInfo) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private class MemSessions : SessionRepository {
        private val map = linkedMapOf<String, ChatSession>()
        override fun observeByAssistant(assistantId: String) = flowOf(map.values.filter { it.assistantId == assistantId })
        override fun observeMainSessions() = flowOf(map.values.toList())
        override fun observeChildren(parentSessionId: String) = flowOf(emptyList<ChatSession>())
        override suspend fun sessionIdsOfAssistant(assistantId: String) = map.keys.toList()
        override suspend fun mainSessionIds() = map.keys.toList()
        override suspend fun getById(id: String) = map[id]
        override fun observeById(id: String) = flowOf(map[id])
        override suspend fun latestWithMessages(assistantId: String) = map.values.lastOrNull { it.assistantId == assistantId }
        override suspend fun upsert(session: ChatSession) { map[session.id] = session }
        override suspend fun delete(id: String) { map.remove(id) }
        override suspend fun delete(ids: List<String>) { ids.forEach { map.remove(it) } }
        override suspend fun touch(id: String) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
            val s = map[sessionId] ?: return
            map[sessionId] = s.copy(config = transform(s.config))
        }
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long) = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }

    private class MemMessages : MessageRepository {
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

    private class MemKnowledgeBases : KnowledgeBaseRepository {
        private val map = linkedMapOf<String, KnowledgeBase>()
        override val knowledgeBases: Flow<List<KnowledgeBase>> get() = flowOf(map.values.toList())
        override suspend fun getById(id: String) = map[id]
        override suspend fun upsert(knowledgeBase: KnowledgeBase) { map[knowledgeBase.id] = knowledgeBase }
        override suspend fun delete(id: String) { map.remove(id) }
    }

    private class MemKnowledgeIndex : KnowledgeIndexRepository {
        private val docs = mutableListOf<KnowledgeDocument>()
        override fun documents(kbId: String) = flowOf(docs.filter { it.kbId == kbId })
        override suspend fun readDocumentSource(docId: String): KnowledgeDocumentSource? = null
        override suspend fun renameDocument(docId: String, name: String) = Unit
        override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) {
            docs += KnowledgeDocument("doc-${docs.size + 1}", kbId, fileName, bytes.size, 1, KnowledgeDocumentStatus.READY, "", System.currentTimeMillis())
        }
        override suspend fun retryDocument(docId: String) = Unit
        override suspend fun deleteDocument(docId: String) { docs.removeIf { it.id == docId } }
        override suspend fun search(kbId: String, query: String) = KnowledgeSearchResult(emptyList(), 0, 0, null)
        override suspend fun rebuild(kbId: String) = Unit
        override suspend fun staleCount(kbId: String) = 0
    }

    private inline fun <reified T : Any> unusedProxy(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ ->
            error("unexpected call ${m.name}")
        } as T
}
