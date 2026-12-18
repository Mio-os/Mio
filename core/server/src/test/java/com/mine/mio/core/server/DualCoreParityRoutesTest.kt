package com.mine.mio.core.server

import com.mine.mio.core.comfy.ComfyOffer
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.ImageJob
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.domain.repository.OrphanCleanResult
import com.mine.mio.core.domain.repository.OrphanScanReport
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AgentConfigScope
import com.mine.mio.core.model.AgentConfigSource
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.generation.ImageCreationSource
import com.mine.mio.core.model.sanitizeSessionConfigPatch
import com.mine.mio.core.plugin.BrokenPlugin
import com.mine.mio.core.plugin.DevPlugin
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.plugin.StagedPlugin
import com.mine.mio.core.server.api.ApiError
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.ComfyImageJobDto
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerProtocol
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Wave 1 双核 HTTP 路由对齐回归测试（正例 + 反例）：
 * - `GET /api/v1/presets` 水合完整 entries + GET->PUT->GET 往返零清空；
 * - `POST /api/v1/sessions/new` 接受 `{}` 与含额外字段 `{title:...}` 返回 201 且 `assistantId == ""`，脏 `draftConfig` 仍 400；
 * - `GET /api/v1/creation/comfy/jobs/{id}` 不存在/非 UUID 返回 404（非 500）；
 * - `GET /api/v1/automations/config-base` 无参及大小写 `GLOBAL` 返回顶层 `baseline{values,sources}`，非法范围返回 `{}`；
 * - `/api/v1/linux-env*` 无 `WORKENV_PROOT` 能力时返回 501，挂载时返回 200；
 * - `PlatformRoutes` 可选 JSON 仅放行空体、畸形 JSON 严格 400；
 * - `POST /api/v1/regex-groups` 透传可选 `ownerAssistantId`；
 * - `POST /api/v1/plugins/install` 兼容缺省与 null `confirmHighRisk`。
 */
class DualCoreParityRoutesTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    @Test
    fun `presets list hydrates full entries and get-put roundtrip preserves entries`() = runBlocking {
        val harness = ParityHarness()
        val entries = listOf(
            PresetEntry(entryIndex = 0, identifier = "main", name = "Main", content = "System prompt"),
            PresetEntry(entryIndex = 1, identifier = "chatHistory", name = "Chat", marker = true),
        )
        harness.presets["p-b"] = TavernPreset(id = "p-b", name = "Beta", entries = entries)
        harness.presets["p-a"] = TavernPreset(id = "p-a", name = "Alpha", entries = entries.take(1))
        val server = startServer(harness)
        try {
            val base = baseUrl(server)
            val listed = http.newCall(req(base, "/presets").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<List<TavernPreset>>(resp.body.string())
            }
            assertEquals(listOf("p-a", "p-b"), listed.map { it.id })
            assertEquals(1, listed[0].entries.size)
            assertEquals(2, listed[1].entries.size)

            // 模拟桌面端从 GET /presets 取回后改名并 PUT 回写，验证 entries 绝不被清空
            val edited = listed[1].copy(name = "Beta Renamed")
            http.newCall(
                req(base, "/presets/p-b").put(ServerProtocol.json.encodeToString(edited).toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(200, it.code) }

            val afterPut = http.newCall(req(base, "/presets/p-b").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<TavernPreset>(resp.body.string())
            }
            assertEquals("Beta Renamed", afterPut.name)
            assertEquals(2, afterPut.entries.size)
            assertEquals("System prompt", afterPut.entries[0].content)
        } finally {
            server.close()
        }
    }

    @Test
    fun `sessions new accepts empty or extra-key bodies with empty assistantId and rejects dirty draftConfig`() = runBlocking {
        val harness = ParityHarness()
        val server = startServer(harness)
        try {
            val base = baseUrl(server)
            http.newCall(req(base, "/sessions/new").post("{}".toRequestBody(jsonMedia)).build()).execute().use { resp ->
                assertEquals(201, resp.code)
                val created = ServerProtocol.json.decodeFromString<ChatSession>(resp.body.string())
                assertEquals("", created.assistantId)
            }
            http.newCall(
                req(base, "/sessions/new").post("""{"title":"QA Dual Core Parity"}""".toRequestBody(jsonMedia)).build(),
            ).execute().use { resp ->
                assertEquals(201, resp.code)
                val created = ServerProtocol.json.decodeFromString<ChatSession>(resp.body.string())
                assertEquals("", created.assistantId)
            }
            // 反例：非法 draftConfig 仍严格返回 400
            http.newCall(
                req(base, "/sessions/new").post("""{"draftConfig":{"apiKey":"sk-bad"}}""".toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(400, it.code) }
            http.newCall(
                req(base, "/sessions/new").post("""{"draftConfig":{"compressRatio":0}}""".toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(400, it.code) }
        } finally {
            server.close()
        }
    }

    @Test
    fun `comfy job lookup returns 404 on nonexistent or non-uuid id and 200 on existing job`() = runBlocking {
        val harness = ParityHarness()
        val validId = UUID.randomUUID().toString()
        harness.comfyJobs[validId] = ImageJob(id = validId, owner = "s1", state = "生成中")
        val server = startServer(harness)
        try {
            val base = baseUrl(server)
            // 反例：非 UUID（此前因 UUID.fromString 触发 HTTP 500）与不存在的 UUID 均必须返回 404
            http.newCall(req(base, "/creation/comfy/jobs/nonexistent").get().build()).execute().use { resp ->
                assertEquals(404, resp.code)
                val err = ServerProtocol.json.decodeFromString<ApiError>(resp.body.string())
                assertEquals(ApiErrorCodes.NOT_FOUND, err.code)
            }
            http.newCall(req(base, "/creation/comfy/jobs/${UUID.randomUUID()}").get().build()).execute().use { resp ->
                assertEquals(404, resp.code)
            }
            // 正例：存在的任务正常返回 200
            http.newCall(req(base, "/creation/comfy/jobs/$validId?owner=s1").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val dto = ServerProtocol.json.decodeFromString<ComfyImageJobDto>(resp.body.string())
                assertEquals(validId, dto.id)
                assertEquals("生成中", dto.state)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `automations config-base returns baseline wrapper for omitted or global scope and empty object for invalid scope`() = runBlocking {
        val harness = ParityHarness()
        val server = startServer(harness)
        try {
            val base = baseUrl(server)
            for (path in listOf("/automations/config-base", "/automations/config-base?anchorType=GLOBAL", "/automations/config-base?anchorType=global")) {
                http.newCall(req(base, path).get().build()).execute().use { resp ->
                    assertEquals(200, resp.code)
                    val obj = ServerProtocol.json.parseToJsonElement(resp.body.string()).jsonObject
                    val baseline = obj["baseline"]?.jsonObject
                    assertNotNull(baseline, "Expected top-level baseline for $path, got $obj")
                    assertNotNull(baseline["values"]?.jsonObject)
                    assertNotNull(baseline["sources"]?.jsonObject)
                }
            }
            http.newCall(req(base, "/automations/config-base?anchorType=UNKNOWN").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val obj = ServerProtocol.json.parseToJsonElement(resp.body.string()).jsonObject
                assertFalse("baseline" in obj, "Unexpected baseline for UNKNOWN scope: $obj")
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `linux-env endpoints return 501 without proot capability and 200 when proot is enabled`() = runBlocking {
        val harness = ParityHarness()
        val desktopServer = startServer(harness, capabilities = setOf(ServerCapabilities.CORE_CHAT, ServerCapabilities.WORKENV))
        val androidServer = startServer(
            harness,
            capabilities = setOf(ServerCapabilities.CORE_CHAT, ServerCapabilities.WORKENV, ServerCapabilities.WORKENV_PROOT),
        )
        try {
            val desktopBase = baseUrl(desktopServer)
            for (path in listOf("/linux-env", "/linux-env/e1/image", "/linux-env/e1/path")) {
                http.newCall(req(desktopBase, path).get().build()).execute().use { resp ->
                    assertEquals(501, resp.code, "Expected 501 for $path on non-proot host")
                    val err = ServerProtocol.json.decodeFromString<ApiError>(resp.body.string())
                    assertEquals(ApiErrorCodes.NOT_IMPLEMENTED, err.code)
                }
            }
            val androidBase = baseUrl(androidServer)
            for (path in listOf("/linux-env", "/linux-env/e1/image", "/linux-env/e1/path")) {
                http.newCall(req(androidBase, path).get().build()).execute().use { resp ->
                    assertEquals(200, resp.code, "Expected 200 for $path when WORKENV_PROOT is enabled")
                }
            }
        } finally {
            desktopServer.close()
            androidServer.close()
        }
    }

    @Test
    fun `optional json routes accept empty body and reject malformed json with 400`() = runBlocking {
        val harness = ParityHarness()
        val server = startServer(
            harness,
            capabilities = setOf(ServerCapabilities.CORE_CHAT, ServerCapabilities.WORKENV_PROOT),
        )
        try {
            val base = baseUrl(server)
            val empty = "".toRequestBody(null)
            val malformed = "{bad".toRequestBody(jsonMedia)

            for (path in listOf("/storage/cleaner/clean", "/attachments/sweep", "/linux-env/e1/install")) {
                http.newCall(req(base, path).post(empty).build()).execute().use { resp ->
                    assertEquals(200, resp.code, "Empty body should succeed on $path")
                }
                http.newCall(req(base, path).post(malformed).build()).execute().use { resp ->
                    assertEquals(400, resp.code, "Malformed JSON must return 400 on $path")
                    val err = ServerProtocol.json.decodeFromString<ApiError>(resp.body.string())
                    assertEquals(ApiErrorCodes.BAD_REQUEST, err.code)
                }
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `regex-groups forwards optional ownerAssistantId and plugins install accepts null confirmHighRisk`() = runBlocking {
        val harness = ParityHarness()
        val server = startServer(harness)
        try {
            val base = baseUrl(server)
            http.newCall(
                req(base, "/regex-groups").post("""{"name":"Global"}""".toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(201, it.code) }
            http.newCall(
                req(base, "/regex-groups").post("""{"name":"Owned","ownerAssistantId":"a-42"}""".toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(201, it.code) }
            assertEquals(listOf("Global" to null, "Owned" to "a-42"), harness.createdRegexGroups)

            http.newCall(
                req(base, "/plugins/install").post("""{"stagingPath":"/tmp/s1"}""".toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(200, it.code) }
            http.newCall(
                req(base, "/plugins/install").post("""{"stagingPath":"/tmp/s2","confirmHighRisk":null}""".toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(200, it.code) }
            http.newCall(
                req(base, "/plugins/install").post("""{"stagingPath":"/tmp/s3","confirmHighRisk":true}""".toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(200, it.code) }
            assertEquals(listOf(false, false, true), harness.pluginInstallConfirmFlags)
        } finally {
            server.close()
        }
    }

    private fun startServer(
        harness: ParityHarness,
        capabilities: Set<String> = setOf(ServerCapabilities.CORE_CHAT),
    ): MioHttpServer = MioHttpServer(
        config = ServerConfig(
            host = "127.0.0.1",
            port = 0,
            token = "tok-parity",
            capabilities = capabilities,
        ),
        services = harness.services,
    ).start()

    private suspend fun baseUrl(server: MioHttpServer) = "http://127.0.0.1:${server.actualPort()}/api/v1"

    private fun req(base: String, path: String) =
        Request.Builder().url("$base$path").header("Authorization", "Bearer tok-parity")

    private class ParityHarness {
        val presets = linkedMapOf<String, TavernPreset>()
        val comfyJobs = linkedMapOf<String, ImageJob>()
        val createdRegexGroups = mutableListOf<Pair<String, String?>>()
        val pluginInstallConfirmFlags = mutableListOf<Boolean>()

        val services = MioServerServices(
            providers = object : ProviderRepository {
                override val providers: Flow<List<Provider>> = flowOf(emptyList())
                override suspend fun getById(id: String): Provider? = null
                override suspend fun upsert(provider: Provider) {}
                override suspend fun delete(id: String) {}
                override suspend fun reorder(orderedIds: List<String>) {}
            },
            models = object : ModelRepository {
                override val models: Flow<List<ModelInfo>> = flowOf(emptyList())
                override fun modelsSnapshot(): List<ModelInfo> = emptyList()
                override suspend fun getById(id: String): ModelInfo? = null
                override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
                override suspend fun upsert(model: ModelInfo) {}
                override suspend fun delete(id: String) {}
            },
            assistants = object : AssistantRepository {
                override val assistants: Flow<List<Assistant>> = flowOf(emptyList())
                override fun assistantsSnapshot(): List<Assistant> = emptyList()
                override suspend fun assistantsNow(): List<Assistant> = emptyList()
                override suspend fun getById(id: String): Assistant? = null
                override suspend fun upsert(assistant: Assistant) {}
                override suspend fun delete(id: String) {}
                override suspend fun copy(id: String): Assistant? = null
            },
            sessions = object : SessionRepository {
                override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
                override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(emptyList())
                override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
                override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
                override suspend fun mainSessionIds(): List<String> = emptyList()
                override suspend fun getById(id: String): ChatSession? = null
                override fun observeById(id: String): Flow<ChatSession?> = flowOf(null)
                override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
                override suspend fun upsert(session: ChatSession) {}
                override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {}
                override suspend fun delete(id: String) {}
                override suspend fun delete(ids: List<String>) {}
                override suspend fun setPinned(id: String, pinned: Boolean) {}
                override suspend fun setPinned(ids: List<String>, pinned: Boolean) {}
                override suspend fun rename(id: String, title: String) {}
                override suspend fun touch(id: String) {}
                override suspend fun sweepOrphanChildren() {}
                override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
                override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) {}
            },
            messages = object : MessageRepository {
                override suspend fun getTimeline(sessionId: String) = SessionTimeline(emptyList(), emptyMap())
                override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest) =
                    TimelineWindow(getTimeline(sessionId), false, 0, null)
                override suspend fun hasAnyMessage(sessionId: String) = false
                override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, source: String) =
                    ChatMessage(id = id, role = ChatRole.User, parts = parts, source = source)
                override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) {}
                override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long) =
                    ChatMessage(id = groupId, role = ChatRole.Assistant, parts = emptyList())
                override suspend fun appendAssistant(sessionId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?) =
                    ChatMessage(id = id, role = ChatRole.Assistant, parts = parts)
                override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?) =
                    ChatMessage(id = id, role = ChatRole.Assistant, parts = parts)
                override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?) =
                    ChatMessage(id = id, role = ChatRole.Assistant, parts = emptyList())
                override suspend fun unfoldSummary(summaryId: String) {}
                override suspend fun versionsOf(messageId: String) = emptyList<ChatMessage>()
                override suspend fun selectVersion(messageId: String) {}
                override suspend fun delete(messageId: String) {}
                override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>) =
                    ChatMessage(id = messageId, role = ChatRole.User, parts = parts)
                override suspend fun resetAfter(messageId: String) {}
            },
            config = object : ConfigRepository {
                override fun observeGlobal(): Flow<SessionConfig> = flowOf(SessionConfig())
                override suspend fun global(): SessionConfig = SessionConfig()
                override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {}
            },
            selection = object : SelectionStore {
                override val modelId: Flow<String> = flowOf("")
                override val assistantId: Flow<String> = flowOf("")
                override val sessionId: Flow<String> = flowOf("")
                override suspend fun setModelId(id: String) {}
                override suspend fun setAssistantId(id: String) {}
                override suspend fun setSessionId(id: String) {}
                override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {}
                override fun startupSnapshot() = StartupSnapshot("", "", "")
                override fun syncStartupMirror(snapshot: StartupSnapshot) {}
            },
            sessionSend = object : SessionSendCommands {
                override suspend fun create(input: NewChat): ChatSession {
                    input.draftConfig?.let { sanitizeSessionConfigPatch(it, allowWorkspaceId = true) }
                    return ChatSession(id = "s-created", title = "", assistantId = input.assistantId)
                }
                override suspend fun send(input: SendChat): SendChatResult = SendChatResult.Rejected("unused")
            },
            presets = object : PresetRepository {
                // 刻意模拟真实 PresetRepositoryImpl：列表流只含头（entries=[]），明细必须通过 getById 水合
                override val presets: Flow<List<TavernPreset>>
                    get() = flowOf(
                        this@ParityHarness.presets.values
                            .sortedBy { it.name }
                            .map { it.copy(entries = emptyList()) },
                    )
                override suspend fun getById(id: String): TavernPreset? = this@ParityHarness.presets[id]
                override suspend fun upsert(preset: TavernPreset) {
                    this@ParityHarness.presets[preset.id] = preset
                }
                override suspend fun delete(id: String) {
                    this@ParityHarness.presets.remove(id)
                }
            },
            regexGroups = object : RegexGroupRepository {
                override val groupsWithCount: Flow<List<RegexGroup>> = flowOf(emptyList())
                override suspend fun getById(id: String): RegexGroup? = null
                override suspend fun create(name: String): String {
                    createdRegexGroups += name to null
                    return "rg-${createdRegexGroups.size}"
                }
                override suspend fun create(name: String, ownerAssistantId: String?): String {
                    createdRegexGroups += name to ownerAssistantId
                    return "rg-${createdRegexGroups.size}"
                }
                override suspend fun rename(id: String, name: String) {}
                override suspend fun delete(id: String) {}
            },
            automations = object : AutomationRepository {
                override val tasks: Flow<List<AutomationTask>> = flowOf(emptyList())
                override suspend fun getById(id: String): AutomationTask? = null
                override suspend fun upsert(task: AutomationTask) {}
                override fun observeConfigBase(anchorType: String, anchorId: String): Flow<AgentConfigBaseline?> =
                    when (anchorType) {
                        "GLOBAL" -> flowOf(
                            AgentConfigBaseline(
                                values = SessionConfig(),
                                sources = mapOf("presetId" to AgentConfigSource(AgentConfigScope.GLOBAL, "")),
                            ),
                        )
                        else -> flowOf(null)
                    }
                override suspend fun createWithBindings(task: AutomationTask, overrides: AgentConfigOverrides, sessionAssistantId: String?) =
                    AutomationCreateResult.CREATED
                override suspend fun copyTask(id: String, title: String) {}
                override suspend fun setScope(id: String, target: AutomationTarget) = AutomationScopeResult.APPLIED
                override suspend fun updateBinding(id: String, field: kotlin.reflect.KProperty1<SessionConfig, *>, transform: ((SessionConfig) -> SessionConfig)?) {}
                override suspend fun patchBindingField(id: String, fieldName: String, values: SessionConfig?) {}
                override suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int) = false
                override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?) = false
                override suspend fun delete(id: String) {}
                override fun observeExecutionError(sessionId: String): Flow<String?> = flowOf(null)
                override suspend fun recordRun(run: AutomationRun) {}
                override suspend fun deleteByAnchor(anchorId: String) {}
                override suspend fun sweepRuns(cutoff: Long) {}
            },
            comfyImageJobs = object : ComfyImageJobs {
                override val jobs: Flow<List<ImageJob>> get() = flowOf(comfyJobs.values.toList())
                override suspend fun submit(source: ImageCreationSource, args: JsonObject, owner: String, operation: String, offer: ComfyOffer?) =
                    error("unused")
                override suspend fun get(id: String, owner: String): ImageJob? {
                    // 故意调用 UUID.fromString 校验路由层兜底不会 500
                    val parsed = UUID.fromString(id).toString()
                    return comfyJobs[parsed]?.takeIf { it.owner == owner }
                }
                override suspend fun resume(id: String, owner: String) {}
                override suspend fun run() {}
            },
            linuxEnv = object : LinuxEnvRepository {
                override val defaultContainerUrl: String = "https://example.com/rootfs.tar.gz"
                override val status: Flow<Map<String, LinuxEnvStatus>> = flowOf(emptyMap())
                override val installFailures: Flow<Map<String, String>> = flowOf(emptyMap())
                override suspend fun install(envId: String, url: String): String? = null
                override fun startInstall(envId: String, url: String): Boolean = true
                override fun clearInstallFailure(envId: String) {}
                override suspend fun reinstall(envId: String, url: String): String? = null
                override suspend fun uninstall(envId: String): String? = null
                override suspend fun imageInfo(envId: String): RootfsImageInfo? = null
                override fun statusOf(envId: String): LinuxEnvStatus = LinuxEnvStatus.NotInstalled
                override fun containerPath(envId: String): String = "/var/mio/$envId"
            },
            storageCleaner = object : StorageCleanerRepository {
                override suspend fun scanOrphans() = OrphanScanReport(emptyList(), 0L)
                override suspend fun cleanOrphans(categories: Set<OrphanCategory>) = OrphanCleanResult(0, 0L)
            },
            attachments = object : AttachmentRepository {
                override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int = 0
            },
            plugins = object : PluginStore {
                override val plugins: StateFlow<List<InstalledPlugin>> = MutableStateFlow(emptyList())
                override val brokenPlugins: StateFlow<List<BrokenPlugin>> = MutableStateFlow(emptyList())
                override suspend fun configValues(pluginId: String): Map<String, String> = emptyMap()
                override suspend fun setConfigValue(pluginId: String, key: String, value: String) {}
                override suspend fun stageFromZip(zipBytes: ByteArray): StagedPlugin = error("unused")
                override suspend fun scanDevPlugins(): List<DevPlugin> = emptyList()
                override suspend fun installFrom(
                    stagingDir: File,
                    existingToolNames: Set<String>,
                    removeSource: Boolean,
                    confirmHighRisk: Boolean,
                ): PluginManifest {
                    pluginInstallConfirmFlags += confirmHighRisk
                    return PluginManifest(id = "demo", name = "Demo", version = "1.0.0")
                }
                override fun cancelStaged(staged: StagedPlugin) {}
                override suspend fun setEnabled(id: String, enabled: Boolean) {}
                override suspend fun setUiEnabled(id: String, enabled: Boolean) {}
                override suspend fun uninstall(id: String) {}
                override fun resolveUiAsset(pluginId: String, relativePath: String): File? = null
                override suspend fun invokeUiAction(pluginId: String, fn: String, args: JsonObject): JsonElement =
                    JsonPrimitive(true)
            },
        )
    }
}
