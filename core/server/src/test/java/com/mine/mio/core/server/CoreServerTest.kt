package com.mine.mio.core.server

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.PendingMessage
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.server.api.ApprovalResolveDto
import com.mine.mio.core.server.api.NewChatDto
import com.mine.mio.core.server.api.QuestionAnswerDto
import com.mine.mio.core.server.api.RunViewDto
import com.mine.mio.core.server.api.SelectionDto
import com.mine.mio.core.server.api.SendChatDto
import com.mine.mio.core.server.api.SendChatResponseDto
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerInfoResponse
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.SetSelectionDto
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class CoreServerTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    @Test
    fun `non-loopback bind without token fails closed`() {
        assertFailsWith<IllegalArgumentException> {
            ServerConfig(host = "0.0.0.0", port = 8765, token = "").validate()
        }
        ServerConfig(host = "127.0.0.1", port = 8765, token = "").validate()
    }

    @Test
    fun `auth rejects missing or wrong token and blocks mutations`() = runBlocking {
        val harness = FakeServicesHarness()
        val server = MioHttpServer(
            config = ServerConfig(host = "127.0.0.1", port = 0, token = "secret-token", nodeId = "node-1", nodeName = "DevPC"),
            services = harness.services,
        ).start()
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"

            http.newCall(Request.Builder().url("$base/health").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(ServerProtocol.VERSION.toString(), resp.header(ServerProtocol.HEADER_PROTOCOL))
            }

            http.newCall(Request.Builder().url("$base/info").get().build()).execute().use { resp ->
                assertEquals(401, resp.code)
            }
            http.newCall(
                Request.Builder().url("$base/info").header("Authorization", "Bearer wrong").get().build(),
            ).execute().use { resp ->
                assertEquals(401, resp.code)
            }

            // Unauthorized PUT must be rejected AND never mutate repository.
            val badProv = ServerProtocol.json.encodeToString(Provider(id = "p-unauth", name = "Bad", type = ProviderType.OpenAI))
            http.newCall(
                Request.Builder().url("$base/providers/p-unauth").put(badProv.toRequestBody(jsonMedia)).build(),
            ).execute().use { resp ->
                assertEquals(401, resp.code)
            }
            assertEquals(null, harness.services.providers.getById("p-unauth"))

            http.newCall(
                Request.Builder().url("$base/info").header("Authorization", "Bearer secret-token").get().build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val info = ServerProtocol.json.decodeFromString<ServerInfoResponse>(resp.body!!.string())
                assertEquals("node-1", info.nodeId)
                assertEquals("DevPC", info.name)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `core crud runtime actions and sse events work over live http`() = runBlocking {
        val harness = FakeServicesHarness()
        val server = MioHttpServer(
            config = ServerConfig(host = "127.0.0.1", port = 0, token = "tok"),
            services = harness.services,
        ).start()
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"
            fun req(path: String) = Request.Builder().url("$base$path").header("Authorization", "Bearer tok")

            // Subscribe SSE in background and verify mutation publishes Invalidate event
            val sseFuture = async(Dispatchers.IO) {
                http.newCall(req("/events").header("Accept", "text/event-stream").get().build()).execute().use { resp ->
                    assertEquals(200, resp.code)
                    val reader = resp.body!!.charStream().buffered()
                    var matched: ServerEventEnvelope? = null
                    while (matched == null) {
                        val line = reader.readLine() ?: break
                        if (line.startsWith("data:")) {
                            val env = ServerProtocol.json.decodeFromString<ServerEventEnvelope>(line.removePrefix("data:").trim())
                            if (env.event !is ServerEvent.Heartbeat) matched = env
                        }
                    }
                    matched
                }
            }
            delay(150)

            val provider = Provider(id = "p1", name = "OpenAI", type = ProviderType.OpenAI, apiKey = "sk-test")
            http.newCall(
                req("/providers/p1").put(ServerProtocol.json.encodeToString(provider).toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(200, it.code) }

            val env = sseFuture.await()
            assertTrue(env != null, "Expected SSE event payload")
            assertEquals(ServerEvent.Invalidate("providers", "p1"), env.event)

            val provList = http.newCall(req("/providers").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<List<Provider>>(resp.body!!.string())
            }
            assertEquals(listOf(provider), provList)

            // Selection roundtrip
            http.newCall(
                req("/selection").put(
                    ServerProtocol.json.encodeToString(SetSelectionDto("m1", "a1", "s1")).toRequestBody(jsonMedia),
                ).build(),
            ).execute().use { assertEquals(200, it.code) }
            val sel = http.newCall(req("/selection").get().build()).execute().use { resp ->
                ServerProtocol.json.decodeFromString<SelectionDto>(resp.body!!.string())
            }
            assertEquals(SelectionDto("m1", "a1", "s1", true), sel)

            // Runtime send + run query + approval + question + cancel
            val sendBody = ServerProtocol.json.encodeToString(
                SendChatDto(
                    sessionId = "s1",
                    newChat = NewChatDto(assistantId = "a1", modelId = "m1"),
                    parts = listOf(ChatMessagePart.Text("hi")),
                    requestId = "req-1",
                ),
            )
            val accepted = http.newCall(req("/sessions/send").post(sendBody.toRequestBody(jsonMedia)).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<SendChatResponseDto>(resp.body!!.string())
            }
            assertTrue(accepted.accepted)
            assertEquals("run-req-1", accepted.runId)

            val runView = http.newCall(req("/runs/${accepted.runId}").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<RunViewDto>(resp.body!!.string())
            }
            assertEquals("RUNNING", runView.state)

            http.newCall(
                req("/approvals/ap-1").post(
                    ServerProtocol.json.encodeToString(ApprovalResolveDto("s1", true)).toRequestBody(jsonMedia),
                ).build(),
            ).execute().use { assertEquals(200, it.code) }
            assertEquals(listOf("ap-1" to true), harness.resolvedApprovals)

            http.newCall(
                req("/questions/q-1").post(
                    ServerProtocol.json.encodeToString(QuestionAnswerDto("s1", "yes")).toRequestBody(jsonMedia),
                ).build(),
            ).execute().use { assertEquals(200, it.code) }
            assertEquals(listOf("q-1" to "yes"), harness.answeredQuestions)

            http.newCall(
                req("/runs/${accepted.runId}/cancel").post("".toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(200, it.code) }
            assertEquals(listOf("run-req-1"), harness.cancelledRuns)

            http.newCall(req("/providers/p1").delete().build()).execute().use { assertEquals(200, it.code) }
        } finally {
            server.close()
        }
    }

    @Test
    fun `config and session routes reject Class B dirty inputs with 400 merge sparse patches and 404 missing sessions`() = runBlocking {
        val harness = FakeServicesHarness()
        val server = MioHttpServer(
            config = ServerConfig(
                nodeId = "test-node-cfg",
                nodeName = "TestNodeCfg",
                host = "127.0.0.1",
                port = 0,
                token = "tok-cfg",
            ),
            services = harness.services,
        ).start()
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"
            val jsonMedia = "application/json".toMediaType()
            fun req(path: String) = Request.Builder()
                .url("$base$path")
                .header("Authorization", "Bearer tok-cfg")

            // 1. PUT /config 拒收 Class B 键与 compressRatio=0（HTTP 400）
            http.newCall(req("/config").put("""{"apiKey":"sk-leak"}""".toRequestBody(jsonMedia)).build())
                .execute().use { assertEquals(400, it.code) }
            http.newCall(req("/config").put("""{"compressRatio":0}""".toRequestBody(jsonMedia)).build())
                .execute().use { assertEquals(400, it.code) }

            // 2. PUT /config 合法稀疏更新成功保留未改字段
            http.newCall(req("/config").put("""{"presetId":"p-global","sandboxMode":"strict"}""".toRequestBody(jsonMedia)).build())
                .execute().use { resp ->
                    assertEquals(200, resp.code)
                    val saved = ServerProtocol.json.decodeFromString<SessionConfig>(resp.body!!.string())
                    assertEquals("p-global", saved.presetId)
                    assertEquals("strict", saved.sandboxMode)
                }

            // 3. PUT/RESET 不存在会话返回 404
            http.newCall(req("/sessions/missing-s/config").put("""{"presetId":"x"}""".toRequestBody(jsonMedia)).build())
                .execute().use { assertEquals(404, it.code) }
            http.newCall(req("/sessions/missing-s/config/reset").post("".toRequestBody(jsonMedia)).build())
                .execute().use { assertEquals(404, it.code) }

            // 4. PUT /sessions/{id}/config 稀疏合并且拒收 Class B 键
            val s = ChatSession(id = "s-merge", title = "Merge", assistantId = "", config = SessionConfig(presetId = "p-init", sandboxMode = "strict"))
            http.newCall(req("/sessions/s-merge").put(ServerProtocol.json.encodeToString(s).toRequestBody(jsonMedia)).build())
                .execute().use { assertEquals(200, it.code) }
            http.newCall(req("/sessions/s-merge/config").put("""{"apiKey":"sk-bad"}""".toRequestBody(jsonMedia)).build())
                .execute().use { assertEquals(400, it.code) }
            http.newCall(req("/sessions/s-merge/config").put("""{"localTools":["workenv"]}""".toRequestBody(jsonMedia)).build())
                .execute().use { resp ->
                    assertEquals(200, resp.code)
                    val merged = ServerProtocol.json.decodeFromString<SessionConfig>(resp.body!!.string())
                    assertEquals(listOf("workenv"), merged.localTools)
                    assertEquals("p-init", merged.presetId)
                    assertEquals("strict", merged.sandboxMode)
                }

            // 5. POST /sessions/new & /sessions/send 脏 draftConfig 返回 400
            http.newCall(req("/sessions/new").post("""{"draftConfig":{"apiKey":"sk-bad"}}""".toRequestBody(jsonMedia)).build())
                .execute().use { assertEquals(400, it.code) }
            http.newCall(
                req("/sessions/send").post(
                    """{"newChat":{"draftConfig":{"compressRatio":0}},"parts":[{"type":"text","content":"hi"}]}""".toRequestBody(jsonMedia),
                ).build(),
            ).execute().use { assertEquals(400, it.code) }

            // 6. PUT /providers/{id} 严格校验 protocolConfig：脏入参 400 且绝不写库，合法方言补丁 200 落库
            val dirtyConfigs = listOf(
                """{"hallucinatedKey":true}""",
                """{"fallbackMaxTokens":0}""",
                """{"presetId":"unknown_preset_xyz"}""",
                """[1,2,3]""",
            )
            for (badCfg in dirtyConfigs) {
                val badProv = Provider(
                    id = "p-dialect-bad",
                    name = "BadDialect",
                    type = ProviderType.GeminiInteractions,
                    protocolConfig = badCfg,
                )
                http.newCall(
                    req("/providers/p-dialect-bad")
                        .put(ServerProtocol.json.encodeToString(badProv).toRequestBody(jsonMedia))
                        .build(),
                ).execute().use { assertEquals(400, it.code, "dirty protocolConfig must fail with 400: $badCfg") }
            }
            assertEquals(null, harness.services.providers.getById("p-dialect-bad"))

            val goodProv = Provider(
                id = "p-dialect-ok",
                name = "GoodDialect",
                type = ProviderType.GeminiInteractions,
                protocolConfig = """{"presetId":"gemini_interactions_ga","fallbackMaxTokens":8192}""",
            )
            http.newCall(
                req("/providers/p-dialect-ok")
                    .put(ServerProtocol.json.encodeToString(goodProv).toRequestBody(jsonMedia))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val saved = ServerProtocol.json.decodeFromString<Provider>(resp.body!!.string())
                assertEquals(goodProv.protocolConfig, saved.protocolConfig)
                assertEquals(ProviderType.GeminiInteractions, saved.type)
            }

            // 7. PUT /models/{id} 与 POST /models 严格校验 capabilityConfig.dialect：脏入参 400 且不写库，合法 200 落库
            val dirtyModelCaps = listOf(
                """{"dialect":{"hallucinatedKey":true}}""",
                """{"dialect":{"fallbackMaxTokens":0}}""",
                """{"dialect":"not-an-object"}""",
                """[1,2]""",
            )
            for (badCap in dirtyModelCaps) {
                val badModel = ModelInfo(
                    id = "m-dialect-bad",
                    wireId = "gpt-5",
                    name = "BadModel",
                    providerId = "p-dialect-ok",
                    capabilityConfig = badCap,
                )
                http.newCall(
                    req("/models/m-dialect-bad")
                        .put(ServerProtocol.json.encodeToString(badModel).toRequestBody(jsonMedia))
                        .build(),
                ).execute().use { assertEquals(400, it.code, "PUT /models dirty capabilityConfig must 400: $badCap") }
                http.newCall(
                    req("/models")
                        .post(ServerProtocol.json.encodeToString(badModel).toRequestBody(jsonMedia))
                        .build(),
                ).execute().use { assertEquals(400, it.code, "POST /models dirty capabilityConfig must 400: $badCap") }
            }
            assertEquals(null, harness.services.models.getById("m-dialect-bad"))

            val goodModel = ModelInfo(
                id = "m-dialect-ok",
                wireId = "gpt-5",
                name = "GoodModel",
                providerId = "p-dialect-ok",
                capabilityConfig = """{"nativeWebSearch":true,"dialect":{"presetId":"openai_chat_modern","fallbackMaxTokens":4096}}""",
            )
            http.newCall(
                req("/models/m-dialect-ok")
                    .put(ServerProtocol.json.encodeToString(goodModel).toRequestBody(jsonMedia))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val saved = ServerProtocol.json.decodeFromString<ModelInfo>(resp.body!!.string())
                assertEquals(goodModel.capabilityConfig, saved.capabilityConfig)
            }
            val postedModel = goodModel.copy(id = "m-dialect-post-ok")
            http.newCall(
                req("/models")
                    .post(ServerProtocol.json.encodeToString(postedModel).toRequestBody(jsonMedia))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val saved = ServerProtocol.json.decodeFromString<ModelInfo>(resp.body!!.string())
                assertEquals(postedModel.capabilityConfig, saved.capabilityConfig)
            }
        } finally {
            server.close()
        }
    }

    private class FakeServicesHarness {
        private val providerMap = linkedMapOf<String, Provider>()
        private val modelMap = linkedMapOf<String, ModelInfo>()
        private val assistantMap = linkedMapOf<String, Assistant>()
        private val sessionMap = linkedMapOf<String, ChatSession>()
        private val messageMap = linkedMapOf<String, MutableList<ChatMessage>>()
        private var globalConfig = SessionConfig()
        private var modelId = ""
        private var assistantId = ""
        private var sessionId = ""
        val cancelledRuns = mutableListOf<String>()
        val resolvedApprovals = mutableListOf<Pair<String, Boolean>>()
        val answeredQuestions = mutableListOf<Pair<String, String>>()
        private val runs = linkedMapOf<String, AgentRunView>()

        val services = MioServerServices(
            providers = object : ProviderRepository {
                override val providers: Flow<List<Provider>> get() = flowOf(providerMap.values.toList())
                override suspend fun getById(id: String) = providerMap[id]
                override suspend fun upsert(provider: Provider) { providerMap[provider.id] = provider }
                override suspend fun delete(id: String) { providerMap.remove(id) }
                override suspend fun reorder(orderedIds: List<String>) {}
            },
            models = object : ModelRepository {
                override val models: Flow<List<ModelInfo>> get() = flowOf(modelMap.values.toList())
                override fun modelsSnapshot() = modelMap.values.toList()
                override suspend fun getById(id: String) = modelMap[id]
                override suspend fun getByProvider(providerId: String) = modelMap.values.filter { it.providerId == providerId }
                override suspend fun upsert(model: ModelInfo) { modelMap[model.id] = model }
                override suspend fun delete(id: String) { modelMap.remove(id) }
            },
            assistants = object : AssistantRepository {
                override val assistants: Flow<List<Assistant>> get() = flowOf(assistantMap.values.toList())
                override fun assistantsSnapshot() = assistantMap.values.toList()
                override suspend fun assistantsNow() = assistantMap.values.toList()
                override suspend fun getById(id: String) = assistantMap[id]
                override suspend fun upsert(assistant: Assistant) { assistantMap[assistant.id] = assistant }
                override suspend fun delete(id: String) { assistantMap.remove(id) }
                override suspend fun copy(id: String): Assistant? = assistantMap[id]?.copy(id = "${id}_copy")
            },
            sessions = object : SessionRepository {
                override fun observeByAssistant(assistantId: String) = flowOf(sessionMap.values.filter { it.assistantId == assistantId })
                override fun observeMainSessions() = flowOf(sessionMap.values.toList())
                override fun observeChildren(parentSessionId: String) = flowOf(sessionMap.values.filter { it.parentSessionId == parentSessionId })
                override suspend fun sessionIdsOfAssistant(assistantId: String) = sessionMap.values.filter { it.assistantId == assistantId }.map { it.id }
                override suspend fun mainSessionIds() = sessionMap.keys.toList()
                override suspend fun getById(id: String) = sessionMap[id]
                override fun observeById(id: String) = flowOf(sessionMap[id])
                override suspend fun latestWithMessages(assistantId: String) = sessionMap.values.firstOrNull { it.assistantId == assistantId }
                override suspend fun upsert(session: ChatSession) { sessionMap[session.id] = session }
                override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
                    val cur = sessionMap[sessionId] ?: return
                    sessionMap[sessionId] = cur.copy(config = transform(cur.config))
                }
                override suspend fun delete(id: String) { sessionMap.remove(id) }
                override suspend fun delete(ids: List<String>) { ids.forEach(sessionMap::remove) }
                override suspend fun setPinned(id: String, pinned: Boolean) { sessionMap[id]?.let { sessionMap[id] = it.copy(pinned = pinned) } }
                override suspend fun setPinned(ids: List<String>, pinned: Boolean) { ids.forEach { setPinned(it, pinned) } }
                override suspend fun rename(id: String, title: String) { sessionMap[id]?.let { sessionMap[id] = it.copy(title = title) } }
                override suspend fun touch(id: String) {}
                override suspend fun sweepOrphanChildren() {}
                override suspend fun sweepDerivedSessions(cutoff: Long) = 0
                override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) {}
            },
            messages = object : MessageRepository {
                override suspend fun getTimeline(sessionId: String) = SessionTimeline(messageMap[sessionId].orEmpty(), emptyMap())
                override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest) = TimelineWindow(getTimeline(sessionId), false, 0, null)
                override suspend fun hasAnyMessage(sessionId: String) = messageMap[sessionId].orEmpty().isNotEmpty()
                override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, source: String): ChatMessage {
                    val msg = ChatMessage(id = id, role = ChatRole.User, parts = parts, slotId = id, source = source)
                    messageMap.getOrPut(sessionId) { mutableListOf() }.add(msg)
                    return msg
                }
                override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) {}
                override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long) =
                    ChatMessage(id = groupId, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(texts[selectedIndex])))
                override suspend fun appendAssistant(sessionId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?) =
                    ChatMessage(id = id, role = ChatRole.Assistant, parts = parts, slotId = id, modelId = modelId)
                override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?) =
                    ChatMessage(id = id, role = ChatRole.Assistant, parts = parts, modelId = modelId)
                override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?) =
                    ChatMessage(id = id, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(content)))
                override suspend fun unfoldSummary(summaryId: String) {}
                override suspend fun versionsOf(messageId: String) = emptyList<ChatMessage>()
                override suspend fun selectVersion(messageId: String) {}
                override suspend fun delete(messageId: String) {}
                override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>) = ChatMessage(id = messageId, role = ChatRole.User, parts = parts)
                override suspend fun resetAfter(messageId: String) {}
            },
            config = object : ConfigRepository {
                override fun observeGlobal() = flowOf(globalConfig)
                override suspend fun global() = globalConfig
                override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) { globalConfig = transform(globalConfig) }
            },
            selection = object : SelectionStore {
                override val modelId: Flow<String> get() = flowOf(this@FakeServicesHarness.modelId)
                override val assistantId: Flow<String> get() = flowOf(this@FakeServicesHarness.assistantId)
                override val sessionId: Flow<String> get() = flowOf(this@FakeServicesHarness.sessionId)
                override suspend fun setModelId(id: String) { this@FakeServicesHarness.modelId = id }
                override suspend fun setAssistantId(id: String) { this@FakeServicesHarness.assistantId = id }
                override suspend fun setSessionId(id: String) { this@FakeServicesHarness.sessionId = id }
                override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
                    this@FakeServicesHarness.assistantId = assistantId
                    this@FakeServicesHarness.sessionId = sessionId
                }
                override fun startupSnapshot() = StartupSnapshot(
                    this@FakeServicesHarness.modelId,
                    this@FakeServicesHarness.assistantId,
                    this@FakeServicesHarness.sessionId,
                )
                override fun syncStartupMirror(snapshot: StartupSnapshot) {}
            },
            sessionSend = object : SessionSendCommands {
                override suspend fun create(input: NewChat): ChatSession {
                    input.draftConfig?.let { com.mine.mio.core.model.sanitizeSessionConfigPatch(it, allowWorkspaceId = true) }
                    return ChatSession(id = "s-new", title = "New", assistantId = input.assistantId)
                }
                override suspend fun send(input: SendChat): SendChatResult {
                    input.newChat.draftConfig?.let { com.mine.mio.core.model.sanitizeSessionConfigPatch(it, allowWorkspaceId = true) }
                    val runId = "run-${input.requestId}"
                    val sid = input.sessionId ?: "s-new"
                    runs[runId] = AgentRunView(runId, sid, RunSource.USER, AgentRunView.State.RUNNING, null, null)
                    return SendChatResult.Accepted(sid, runId, queued = false)
                }
            },
            agentQueries = object : AgentQueries {
                override suspend fun run(runId: String) = runs[runId]
                override suspend fun awaitRun(runId: String) = runs[runId]
                override suspend fun runs() = runs.values.toList()
                override suspend fun timeline(sessionId: String) = messageMap[sessionId].orEmpty()
            },
            agentCommands = object : AgentCommands {
                override suspend fun submitExternal(sessionId: String, parts: List<ChatMessagePart>) = "run-ext"
                override suspend fun submitCard(sessionId: String, text: String) {}
                override suspend fun cancelRun(runId: String): Boolean { cancelledRuns += runId; return true }
                override suspend fun cancelSession(sessionId: String) = true
                override fun stopSession(sessionId: String) {}
                override fun stopAndSendPending(sessionId: String, expectedRunId: String, pendingId: String) = false
                override fun held(sessionId: String) = false
                override fun busy(sessionId: String) = false
                override suspend fun regenerate(sessionId: String, messageId: String, replyId: String) = "run-regen"
                override suspend fun edit(sessionId: String, messageId: String, text: String) {}
                override suspend fun deleteMessage(sessionId: String, messageId: String) {}
                override suspend fun selectVersion(sessionId: String, versionId: String) {}
                override suspend fun chooseModel(sessionId: String?, assistantId: String, modelId: String) {}
                override suspend fun compress(sessionId: String): BudgetOutcome? = null
                override fun pending(sessionId: String): Flow<List<PendingMessage>> = flowOf(emptyList())
                override suspend fun enqueue(sessionId: String, parts: List<ChatMessagePart>) = true
                override fun promote(sessionId: String, id: String) = false
                override fun removePending(sessionId: String, id: String) = false
                override fun takePending(sessionId: String, id: String): List<ChatMessagePart>? = null
            },
            agentInteractions = object : AgentInteractions {
                override suspend fun attach(sessionId: String): InteractionClient = object : InteractionClient {
                    override val rootSessionId = sessionId
                    override val questions: Flow<List<PendingQuestion>> = flowOf(emptyList())
                    override val approvals: Flow<List<ToolApprovalRequest>> = flowOf(emptyList())
                    override fun answer(questionId: String, value: String) { answeredQuestions += questionId to value }
                    override fun resolveApproval(requestId: String, allow: Boolean, rememberPattern: String?) { resolvedApprovals += requestId to allow }
                    override fun close() {}
                }
            },
            agentPresentation = object : AgentPresentation {
                override val events: Flow<AgentDisplayEvent> = MutableSharedFlow()
                override fun running(sessionId: String) = flowOf(false)
                override fun live(sessionId: String): Flow<AgentLiveView?> = flowOf(null)
                override fun observeGoal(sessionId: String): StateFlow<Goal?> = MutableStateFlow(null)
            },
        )
    }
}
