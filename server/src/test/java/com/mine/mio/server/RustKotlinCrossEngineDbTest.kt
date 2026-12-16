package com.mine.mio.server

import com.mine.mio.core.assembly.embeddedMioClientFromKoin
import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AgentConfigScope
import com.mine.mio.core.model.AgentConfigSource
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.AutomationRecipe
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import com.mine.mio.core.model.DispatchMode
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.OPENAI_THINKING_LEVELS
import com.mine.mio.core.model.OPENAI_THINKING_TEMPLATE
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ThinkingConfig
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchEngine
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.AdvancedImageProtocol
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.model.generation.VideoProtocol
import com.mine.mio.core.remote.MioClient
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.io.TempDir

/**
 * Layer 1 — 真 Rust (`mio-server-rs`) ↔ 真 JVM (`HeadlessMioServer` + Room/Repository) 全表双向互读测试：
 * 1. Rust 全量写入所有业务实体/配置/三库/共享 server_setting → 停 Rust → JVM 原地开库逐表反序列化校验；
 * 2. JVM 全量写入所有业务实体/配置/冻结基线/三库/共享 server_setting → 停 JVM → Rust 原地开库经 Kotlin 客户端全量读出校验。
 *
 * 专门捕捉 `BaselineSource` 脏列、枚举大小写、NULL/空串语义、FTS4/FTS5 共存、JSON 字段错位等跨语言隐患。
 */
class RustKotlinCrossEngineDbTest {

    @Test
    fun `rust writes full business dataset and jvm reads every table cleanly`(@TempDir tempDir: File) = runBlocking {
        val dataDir = File(tempDir, "shared-data")
        val workspaceDir = File(tempDir, "ws-rust").apply { mkdirs() }
        val cacheDir = File(tempDir, "client-cache")
        val token = "rust-to-jvm-token-123456"

        val ids = SeedIds()
        val filesDir = File(dataDir, "files").apply { mkdirs() }
        val dbPath = File(dataDir, "databases/mio.db")
        LiveRustServerProcess.start(dataDir = filesDir, dbPath = dbPath, token = token, name = "RustWriter").use { rust ->
            val router = connectRouterToRust(rust, cacheDir)
            try {
                writeFullDataset(router.socket, workspaceDir, ids, allowDirectAssistantWrite = false)
            } finally {
                runCatching { router.current.close() }
            }
        }

        // 停掉 Rust 后，让真实 JVM HeadlessMioServer（Room + 全部 RepositoryImpl）原样打开同一份 5 库并逐表读出校验
        HeadlessMioServer.start(
            ServerLaunchOptions(
                dataDir = dataDir,
                host = "127.0.0.1",
                port = 0,
                explicitToken = token,
                explicitName = "JvmReader",
            ),
        ).use { jvm ->
            val client = embeddedMioClientFromKoin(jvm.koin, nodeId = LOCAL_NODE_ID)
            verifyFullDataset(client, workspaceDir, ids, direction = "Rust->JVM", expectDirectAssistantParts = false)
        }
    }

    @Test
    fun `jvm writes full business dataset including frozen baseline and rust reads everything via kotlin client`(@TempDir tempDir: File) = runBlocking {
        val dataDir = File(tempDir, "shared-data")
        val workspaceDir = File(tempDir, "ws-jvm").apply { mkdirs() }
        val cacheDir = File(tempDir, "client-cache")
        val token = "jvm-to-rust-token-123456"

        val ids = SeedIds()
        HeadlessMioServer.start(
            ServerLaunchOptions(
                dataDir = dataDir,
                host = "127.0.0.1",
                port = 0,
                explicitToken = token,
                explicitName = "JvmWriter",
            ),
        ).use { jvm ->
            val client = embeddedMioClientFromKoin(jvm.koin, nodeId = LOCAL_NODE_ID)
            writeFullDataset(client, workspaceDir, ids)
            // 额外测试 JVM 冻结自动化基线会话（带完整 BaselineSource），验证 Rust 读取与再保存不破坏该行
            val globalBase = jvm.koin.get<com.mine.mio.core.domain.repository.ConfigRepository>().global()
            val baseline = com.mine.mio.core.model.AgentConfigBaseline(
                values = globalBase.copy(chatModelId = ids.chatModelId),
                sources = mapOf(
                    SessionConfig::chatModelId.name to AgentConfigSource(AgentConfigScope.AUTOMATION, ids.automationId),
                ),
            )
            client.chat.sessions.createWithBaseline(
                session = ChatSession(id = ids.frozenSessionId, assistantId = ids.assistantId, title = "冻结自动化会话"),
                baseline = baseline,
                origin = AgentConfigSource(AgentConfigScope.AUTOMATION, ids.automationId),
            )
        }

        // 停掉 JVM 后，用真实 Rust mio-server-rs 打开同一份 5 库与 files/，再通过真实 Kotlin RemoteMioClient 全量读回校验
        val filesDir = File(dataDir, "files").apply { mkdirs() }
        val dbPath = File(dataDir, "databases/mio.db")
        LiveRustServerProcess.start(dataDir = filesDir, dbPath = dbPath, token = token, name = "RustReader").use { rust ->
            val router = connectRouterToRust(rust, cacheDir)
            try {
                verifyFullDataset(router.socket, workspaceDir, ids, direction = "JVM->Rust")
                val frozen = router.socket.chat.sessions.getById(ids.frozenSessionId)
                assertNotNull(frozen, "JVM->Rust: 冻结基线会话缺失")
                assertEquals("冻结自动化会话", frozen.title)
                assertEquals(ids.chatModelId, frozen.config?.chatModelId)
            } finally {
                runCatching { router.current.close() }
            }
        }
    }

    @Test
    fun `jvm self-heals legacy corrupt rust agent_config empty json and run_terminal without turn step`(@TempDir tempDir: File) = runBlocking {
        val dataDir = File(tempDir, "legacy-heal-data")
        val token = "legacy-heal-token-123456"
        val filesDir = File(dataDir, "files").apply { mkdirs() }
        val dbPath = File(dataDir, "databases/mio.db")

        // 先用 Rust 初始化标准库并创建一条会话
        LiveRustServerProcess.start(dataDir = filesDir, dbPath = dbPath, token = token, name = "LegacySeed").use { rust ->
            val router = connectRouterToRust(rust, File(tempDir, "cache"))
            try {
                router.socket.chat.sessions.upsert(
                    ChatSession(id = "sess-legacy-1", assistantId = DEFAULT_ASSISTANT_ID, title = "旧版脏行自愈会话"),
                )
            } finally {
                runCatching { router.current.close() }
            }
        }

        // 人为注入旧版 Rust 留下的两类历史脏行：
        // 1) agent_config.baseline_json='{}', baseline_source_json='{}'（原导致 BaselineSource MissingFieldException）
        // 2) run_terminal.payload 缺 turn/step（原导致 FileKernelStore IllegalStateException）
        androidx.sqlite.driver.bundled.BundledSQLiteDriver().open(dbPath.absolutePath).use { conn ->
            conn.prepare(
                "INSERT OR REPLACE INTO agent_config (scope, owner_id, overrides_json, baseline_json, baseline_source_json, updated_at) " +
                    "VALUES ('SESSION', 'sess-legacy-1', '{\"compressTriggerPercent\":68}', '{}', '{}', 1000)",
            ).use { it.step() }
            conn.prepare(
                "INSERT OR REPLACE INTO run_terminal (run_id, session_id, state, payload) VALUES " +
                    "('run-legacy-1', 'sess-legacy-1', 'COMPLETED', " +
                    "'{\"runId\":\"run-legacy-1\",\"sessionId\":\"sess-legacy-1\",\"source\":\"USER\",\"state\":\"COMPLETED\",\"startedAt\":1000}')",
            ).use { it.step() }
        }

        // 启动真实 JVM HeadlessMioServer：必须 0 崩溃自愈，且原有会话与 68% 配置覆盖完好保留
        HeadlessMioServer.start(
            ServerLaunchOptions(
                dataDir = dataDir,
                host = "127.0.0.1",
                port = 0,
                explicitToken = token,
                explicitName = "JvmHealer",
            ),
        ).use { jvm ->
            val client = embeddedMioClientFromKoin(jvm.koin, nodeId = LOCAL_NODE_ID)
            val sess = client.chat.sessions.getById("sess-legacy-1")
            assertNotNull(sess, "自愈后会话不应丢失")
            assertEquals("旧版脏行自愈会话", sess.title)
            assertEquals(68, sess.config?.compressTriggerPercent, "自愈后会话配置覆盖应完好保留")
        }
    }

    private data class SeedIds(
        val providerId: String = "prov-cross-1",
        val chatModelId: String = "model-chat-1",
        val embedModelId: String = "model-embed-1",
        val assistantId: String = "asst-cross-1",
        val sessionId: String = "sess-cross-1",
        val frozenSessionId: String = "sess-frozen-1",
        val userMsgId: String = "msg-user-1",
        val assistantMsgId: String = "msg-asst-1",
        val presetId: String = "preset-cross-1",
        val regexScriptId: String = "regex-cross-1",
        val kbId: String = "kb-cross-1",
        val mcpId: String = "mcp-cross-1",
        val automationId: String = "auto-cross-1",
        val voiceId: String = "voice-cross-1",
        val imageProfileId: String = "img-prof-1",
        val videoProfileId: String = "vid-prof-1",
        var regexGroupId: String = "",
        var workEnvId: String = "",
        var workspaceId: String = "",
    )

    private suspend fun writeFullDataset(
        client: MioClient,
        workspaceDir: File,
        ids: SeedIds,
        allowDirectAssistantWrite: Boolean = true,
    ) {
        // 1. Provider + Models (含 ThinkingConfig / Modalities / temperature / topP / maxOutputTokens / capabilityConfig)
        client.chat.providers.upsert(
            Provider(
                id = ids.providerId,
                name = "CrossOpenAI",
                type = ProviderType.OpenAI,
                apiKey = "sk-cross-engine-key",
                baseUrl = "https://api.example.com/v1",
                path = "/chat/completions",
                enabled = true,
            ),
        )
        client.chat.models.upsert(
            ModelInfo(
                id = ids.chatModelId,
                wireId = "gpt-5-mini",
                name = "Cross Chat Model",
                providerId = ids.providerId,
                type = ModelType.CHAT,
                inputModalities = setOf(Modality.TEXT, Modality.IMAGE),
                outputModalities = setOf(Modality.TEXT),
                contextTokens = 128_000,
                temperature = 0.7f,
                topP = 0.9f,
                maxOutputTokens = 4096,
                thinking = ThinkingConfig(
                    template = OPENAI_THINKING_TEMPLATE,
                    levels = OPENAI_THINKING_LEVELS,
                    selectedIndex = 2,
                ),
                capabilityConfig = """{"videoInput":"frames"}""",
            ),
        )
        client.chat.models.upsert(
            ModelInfo(
                id = ids.embedModelId,
                wireId = "text-embedding-3-small",
                name = "Cross Embed Model",
                providerId = ids.providerId,
                type = ModelType.EMBEDDING,
            ),
        )

        // 2. Preset + RegexGroup + RegexScript + KnowledgeBase + WorkEnv + Workspace
        client.assets.presets.upsert(
            TavernPreset(id = ids.presetId, name = "跨引擎预设"),
        )
        ids.regexGroupId = client.assets.regexGroups.create("跨引擎正则组")
        client.assets.regexes.upsert(
            RegexScript(
                id = ids.regexScriptId,
                name = "高亮标签",
                groupId = ids.regexGroupId,
                scope = RegexScope.GLOBAL,
                findRegex = """<tag>(.*?)</tag>""",
                replaceString = "[$1]",
                trimStrings = listOf("trim-me"),
                placement = listOf(RegexPlacement.AI_OUTPUT, RegexPlacement.REASONING),
                disabled = false,
                minDepth = 0,
                maxDepth = 5,
                sortOrder = 1,
            ),
        )
        client.assets.knowledgeBases.upsert(
            KnowledgeBase(id = ids.kbId, name = "跨引擎知识库", embeddingModelId = ids.embedModelId),
        )
        client.assets.knowledgeIndex.importFile(
            kbId = ids.kbId,
            fileName = "guide.md",
            mime = "text/markdown",
            bytes = "# Cross Engine Guide\nMio supports seamless Rust and JVM SQLite interoperability.".toByteArray(),
        )
        val env = client.assets.workEnvs.create("跨引擎环境")
        ids.workEnvId = env.id
        val ws = client.assets.workspaces.create("跨引擎工作区", workspaceDir.absolutePath)
        ids.workspaceId = ws.id

        // 3. Assistant
        client.chat.assistants.upsert(
            Assistant(
                id = ids.assistantId,
                name = "跨引擎测试助手",
                description = "你是跨引擎测试助手",
                firstMessage = "你好！跨引擎开场白。",
                alternateGreetings = listOf("备用开场白一"),
            ),
        )

        // 4. Global Config + Session + Session Config Override (关键：直接覆盖 agent_config GLOBAL & SESSION 两行！)
        client.chat.config.updateGlobal { cur ->
            cur.copy(
                chatModelId = ids.chatModelId,
                presetId = ids.presetId,
                regexGroupIds = listOf(ids.regexGroupId),
                knowledgeBaseId = ids.kbId,
                workenvId = ids.workEnvId,
                defaultAssistantId = ids.assistantId,
                localTools = listOf("workenv_read_file", "memory_read"),
                compressTriggerPercent = 70,
            )
        }
        client.chat.sessions.upsert(
            ChatSession(
                id = ids.sessionId,
                assistantId = ids.assistantId,
                title = "跨引擎核心会话",
                modelId = ids.chatModelId,
                pinned = true,
            ),
        )
        client.chat.sessions.updateConfig(ids.sessionId) { cur ->
            (cur ?: SessionConfig()).copy(
                presetId = ids.presetId,
                regexGroupIds = listOf(ids.regexGroupId),
                workspaceId = ids.workspaceId,
                compressTriggerPercent = 65,
                localTools = listOf("workenv_read_file"),
            )
        }
        client.agent.permissions.requestChange(ids.sessionId, SessionPermission.FULL)
        client.agent.permissions.observe(ids.sessionId).first().challengeId?.let { ch ->
            client.agent.permissions.confirmChange(ids.sessionId, ch)
        }

        // 5. Messages (User + Assistant with Thinking + Tool + Text + Usage/Stats)
        client.chat.messages.appendUser(
            sessionId = ids.sessionId,
            id = ids.userMsgId,
            parts = listOf(ChatMessagePart.Text("请验证 Rust 与 JVM 双向读库")),
        )
        val nowMs = System.currentTimeMillis()
        if (allowDirectAssistantWrite) {
            client.chat.messages.appendAssistant(
                sessionId = ids.sessionId,
                id = ids.assistantMsgId,
                parts = listOf(
                    ChatMessagePart.Thinking(content = "正在校验所有分片字段", createdAt = nowMs - 120L, finishedAt = nowMs),
                    ChatMessagePart.Tool(
                        name = "workenv_read_file",
                        content = "ok",
                        arguments = """{"path":"README.md"}""",
                        running = false,
                        toolCallId = "call-1",
                    ),
                    ChatMessagePart.Text("双向读库验证完成！"),
                ),
                modelId = ids.chatModelId,
                usage = TokenUsage(promptTokens = 100, cachedTokens = 20, completionTokens = 50),
                stats = GenerationStats(requestCount = 1, modelTimeMs = 300L, toolTimeMs = 50L, ttftSumMs = 80L, ttftCount = 1),
                finishedAt = nowMs,
            )
        } else {
            client.chat.messages.editMessage(
                messageId = ids.userMsgId,
                parts = listOf(ChatMessagePart.Text("双向读库验证完成！")),
            )
        }

        // 6. Memory (memory.db)
        val memRes = client.assets.memory.writeFile(
            scope = MemoryScope.global(),
            category = MemoryCategory.PROFILE,
            name = "cross_pref",
            content = "---\ndescription: 跨引擎用户偏好\n---\n喜欢极简且可靠的软件。",
            ifVersion = null,
        )
        assertTrue(memRes is MemoryWriteResult.Success, "写入记忆失败: $memRes")
        client.assets.memory.setPinned(MemoryScope.global(), MemoryCategory.PROFILE, "cross_pref", true)

        // 7. Automation Task (automation_tasks + agent_config AUTOMATION)
        val autoRes = client.automation.automations.createWithBindings(
            task = AutomationTask(
                id = ids.automationId,
                title = "跨引擎巡检",
                enabled = true,
                triggers = listOf(AutomationTrigger.Rounds(3)),
                anchorType = "SESSION",
                anchorId = ids.sessionId,
                recipe = AutomationRecipe(userInput = "巡检本会话", mode = DispatchMode.SILENT),
            ),
            overrides = AgentConfigOverrides(
                JsonObject(mapOf(SessionConfig::chatModelId.name to JsonPrimitive(ids.chatModelId))),
            ),
            sessionAssistantId = ids.assistantId,
        )
        assertEquals(AutomationCreateResult.CREATED, autoRes)

        // 8. MCP + Media Profiles (Voice / AdvancedImage / Video)
        client.tools.mcpServers.upsert(
            McpServer(
                id = ids.mcpId,
                name = "CrossMcp",
                transport = McpTransport.HTTP,
                url = "https://mcp.example.com/rpc",
                headersJson = """{"X-Test":"1"}""",
                enabled = true,
            ),
        )
        client.media.voiceProfiles.save(
            listOf(
                VoiceProfile(
                    id = ids.voiceId,
                    name = "CrossVoice",
                    kind = VoiceKind.TTS,
                    protocol = VoiceProtocol.OpenAICompat,
                    baseUrl = "https://api.example.com/v1",
                    apiKey = "sk-voice-1",
                    model = "tts-1",
                    voice = "alloy",
                    enabled = true,
                ),
            ),
        )
        client.media.advancedImageProfiles.save(
            AdvancedImageProfile(
                id = ids.imageProfileId,
                name = "CrossImage",
                baseUrl = "https://api.example.com/v1",
                wireId = "gpt-image-1",
                aspectRatio = "1:1",
                protocol = AdvancedImageProtocol.OPENAI_IMAGES,
            ),
            apiKey = "sk-img-1",
        )
        client.media.videoProfiles.save(
            VideoProfile(
                id = ids.videoProfileId,
                name = "CrossVideo",
                baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
                wireId = "seedance-1-0",
                aspectRatio = "16:9",
                protocol = VideoProtocol.SEEDANCE,
                duration = 5,
                resolution = "720p",
            ),
            apiKey = "sk-vid-1",
        )

        // 9. Shared server_setting stores + Selection
        client.system.userProfile.setProfileName("跨引擎舰长")
        client.system.userProfile.setProfilePersona("只看实测证据")
        client.tools.toolSettings.setVercelGatewayApiKey("vck_cross_123")
        client.tools.toolSettings.setHanimeCookie("hc_cross_456")
        client.tools.toolSettings.setMcpLongTask(ids.mcpId, true)
        client.tools.toolDescriptions.setOverride("web_grab", "跨引擎自定义抓取说明")
        client.tools.webSearchSettings.save(
            WebSearchService(
                id = "ws-cross-1",
                toolName = "cross_brave_search",
                displayName = "CrossBrave",
                connection = WebSearchConnection(
                    engine = WebSearchEngine.BRAVE,
                    apiKey = "brave-cross-1",
                ),
                enabled = true,
            ),
            creating = true,
        )
        client.chat.selection.setModelId(ids.chatModelId)
        client.chat.selection.setAssistantAndSession(ids.assistantId, ids.sessionId)
    }

    private suspend fun verifyFullDataset(
        client: MioClient,
        workspaceDir: File,
        ids: SeedIds,
        direction: String,
        expectDirectAssistantParts: Boolean = true,
    ) {
        // 1. Provider & Model
        val providers = client.chat.providers.providers.first()
        val prov = providers.firstOrNull { it.id == ids.providerId }
        assertNotNull(prov, "$direction: Provider 丢失")
        assertEquals("CrossOpenAI", prov.name)
        assertEquals(ProviderType.OpenAI, prov.type)
        assertEquals("sk-cross-engine-key", prov.apiKey, "$direction: Provider.apiKey 跨引擎解密不一致")

        val models = client.chat.models.models.first()
        val chatModel = models.firstOrNull { it.id == ids.chatModelId }
        assertNotNull(chatModel, "$direction: Chat Model 丢失")
        assertEquals("gpt-5-mini", chatModel.wireId)
        assertEquals(128_000, chatModel.contextTokens)
        assertEquals(4096, chatModel.maxOutputTokens)
        assertEquals(2, chatModel.thinking?.selectedIndex, "$direction: ThinkingConfig 丢失或失真")
        assertTrue(Modality.IMAGE in chatModel.inputModalities, "$direction: inputModalities 失真")

        // 2. Global Config & Session & Session Config (核心：直接校验 agent_config 无 BaselineSource 崩坏！)
        val globalCfg = client.chat.config.global()
        assertEquals(ids.chatModelId, globalCfg.chatModelId, "$direction: GlobalConfig.chatModelId 不一致")
        assertEquals(ids.presetId, globalCfg.presetId, "$direction: GlobalConfig.presetId 不一致")
        assertEquals(70, globalCfg.compressTriggerPercent, "$direction: GlobalConfig.compressTriggerPercent 不一致")

        val mainSessions = client.chat.sessions.observeMainSessions().first()
        val sess = mainSessions.firstOrNull { it.id == ids.sessionId }
        assertNotNull(sess, "$direction: Main session 丢失")
        assertEquals("跨引擎核心会话", sess.title)
        assertTrue(sess.pinned, "$direction: Session.pinned 丢失")
        assertEquals(65, sess.config?.compressTriggerPercent, "$direction: SessionConfig 覆写丢失")
        assertEquals(ids.workspaceId, sess.config?.workspaceId, "$direction: SessionConfig.workspaceId 丢失")

        // 3. Messages & Parts
        val timeline = client.chat.messages.getTimeline(ids.sessionId)
        if (expectDirectAssistantParts) {
            assertEquals(2, timeline.messages.size, "$direction: 消息数量不对: ${timeline.messages.map { it.id }}")
            val asstMsg = timeline.messages.firstOrNull { it.id == ids.assistantMsgId }
            assertNotNull(asstMsg, "$direction: 助手消息丢失")
            assertTrue(asstMsg.parts.any { it is ChatMessagePart.Thinking && it.content.contains("校验") }, "$direction: Thinking 分片丢失")
            assertTrue(asstMsg.parts.any { it is ChatMessagePart.Tool && it.name == "workenv_read_file" && it.content == "ok" }, "$direction: Tool 分片丢失")
            assertTrue(asstMsg.parts.any { it is ChatMessagePart.Text && it.content.contains("验证完成") }, "$direction: Text 分片丢失")
        } else {
            assertTrue(
                timeline.messages.any { msg -> msg.parts.any { it is ChatMessagePart.Text && it.content.contains("验证完成") } },
                "$direction: 用户编辑后的消息丢失: ${timeline.messages}",
            )
        }

        // 4. Assistant, Preset, Regex, Knowledge, WorkEnv, Workspace
        val asst = client.chat.assistants.getById(ids.assistantId)
        assertNotNull(asst, "$direction: Assistant 丢失")
        assertEquals("跨引擎测试助手", asst.name)

        val preset = client.assets.presets.getById(ids.presetId)
        assertNotNull(preset, "$direction: Preset 丢失")
        assertEquals("跨引擎预设", preset.name)

        val groups = client.assets.regexGroups.groupsWithCount.first()
        assertTrue(groups.any { it.id == ids.regexGroupId && it.name == "跨引擎正则组" }, "$direction: RegexGroup 丢失")
        val regex = client.assets.regexes.getById(ids.regexScriptId)
        assertNotNull(regex, "$direction: RegexScript 丢失")
        assertEquals(listOf(RegexPlacement.AI_OUTPUT, RegexPlacement.REASONING), regex.placement)

        val kb = client.assets.knowledgeBases.getById(ids.kbId)
        assertNotNull(kb, "$direction: KnowledgeBase 丢失")
        val docs = client.assets.knowledgeIndex.documents(ids.kbId).first()
        assertTrue(docs.any { it.name == "guide.md" }, "$direction: KnowledgeDocument 丢失")

        val workEnv = client.assets.workEnvs.getById(ids.workEnvId)
        assertNotNull(workEnv, "$direction: WorkEnv 丢失")
        val workspace = client.assets.workspaces.getById(ids.workspaceId)
        assertNotNull(workspace, "$direction: Workspace 丢失")
        assertEquals(workspaceDir.canonicalPath, File(workspace.path).canonicalPath)

        // 5. Memory (memory.db)
        val memFile = client.assets.memory.getFile(MemoryScope.global(), MemoryCategory.PROFILE, "cross_pref")
        assertNotNull(memFile, "$direction: MemoryFile 丢失")
        assertTrue(memFile.pinned, "$direction: MemoryFile.pinned 丢失")
        assertTrue(memFile.body.contains("极简且可靠"), "$direction: MemoryFile 正文丢失: ${memFile.body}")

        // 6. Automation
        val autoTasks = client.automation.automations.tasks.first()
        val task = autoTasks.firstOrNull { it.id == ids.automationId }
        assertNotNull(task, "$direction: AutomationTask 丢失")
        assertEquals("跨引擎巡检", task.title)
        assertEquals("SESSION", task.anchorType)
        assertEquals(ids.sessionId, task.anchorId)

        // 7. MCP + Media Profiles
        val mcp = client.tools.mcpServers.getById(ids.mcpId)
        assertNotNull(mcp, "$direction: McpServer 丢失")
        assertEquals(McpTransport.HTTP, mcp.transport)

        val voices = client.media.voiceProfiles.profiles.first()
        assertTrue(voices.any { it.id == ids.voiceId && it.name == "CrossVoice" }, "$direction: VoiceProfile 丢失")
        val imgProfiles = client.media.advancedImageProfiles.profiles.first()
        assertTrue(imgProfiles.any { it.id == ids.imageProfileId && it.name == "CrossImage" }, "$direction: AdvancedImageProfile 丢失")
        val vidProfiles = client.media.videoProfiles.profiles.first()
        assertTrue(vidProfiles.any { it.id == ids.videoProfileId && it.name == "CrossVideo" }, "$direction: VideoProfile 丢失")

        // 8. Shared server_setting stores
        val userProfile = client.system.userProfile.userProfile.first()
        assertEquals("跨引擎舰长", userProfile.name, "$direction: UserProfile.name 不一致")
        assertEquals("只看实测证据", userProfile.persona, "$direction: UserProfile.persona 不一致")
        assertEquals("vck_cross_123", client.tools.toolSettings.vercelGatewayApiKey.first(), "$direction: vercelGatewayKey 不一致")
        assertEquals("hc_cross_456", client.tools.toolSettings.hanimeCookie.first(), "$direction: hanimeCookie 不一致")
        assertTrue(ids.mcpId in client.tools.toolSettings.mcpLongTaskServerIds.first(), "$direction: mcpLongTask 不一致")
        assertEquals("跨引擎自定义抓取说明", client.tools.toolDescriptions.overrides.first()["web_grab"], "$direction: toolDescription 不一致")
        val wsCfg = client.tools.webSearchSettings.settings.first()
        assertTrue(wsCfg.services.any { it.id == "ws-cross-1" && it.enabled }, "$direction: WebSearchSettings 不一致")
    }
}
