package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.repository.VideoAccess
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.model.WebSearchSettings
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvExtension
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.tools.local.FakeAssistantRepository
import com.mine.mio.core.tools.local.FakeModelRepository
import com.mine.mio.core.tools.local.FakeSessionRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class ExtendedFixture {
    val providers = FakeProviderRepo()
    val models = FakeWritableModelRepo()
    val kbs = FakeKbRepo()
    val workEnvs = FakeWorkEnvRepo()
    val mcpServers = FakeMcpRepo()
    val webSearch = FakeWebSearchRepo()
    val voices = FakeVoiceRepo()
    val advImages = FakeAdvImageRepo()
    val videos = FakeVideoRepo()
    val userProfile = FakeUserProfileRepo()
    val toolDescriptions = FakeToolDescRepo()
    val toolSettings = FakeToolSettingsRepo()
    val automations = FakeAutomationRepo()
    val deps = AppConfigDeps(
        assistants = FakeAssistantRepository(),
        sessions = FakeSessionRepository(),
        presets = FakePresetRepository(),
        regexes = FakeRegexRepository(),
        regexGroups = FakeRegexGroupRepository(),
        models = models,
        config = FakeConfigRepository(),
        deleteAssistant = {},
        cardImport = com.mine.mio.core.domain.assistant.AssistantCardImport(FakeAssistantRepository(), FakeRegexRepository()),
        providers = providers,
        knowledgeBases = kbs,
        workEnvs = workEnvs,
        mcpServers = mcpServers,
        webSearchSettings = webSearch,
        voiceProfiles = voices,
        advancedImageProfiles = advImages,
        videoProfiles = videos,
        userProfile = userProfile,
        toolDescriptions = toolDescriptions,
        toolSettings = toolSettings,
        automations = automations,
    )
}

internal fun fullExtendedTestDeps(): ExtendedFixture = ExtendedFixture()

/** 阶段 B 扩展域契约与安全红线测试：全量域 CRUD、脱敏绝不回吐明文、patch 省略保留原密钥。 */
class AppConfigExtendedDomainsTest {

    @Test
    fun `provider 与 model：脱敏不泄密、patch 省略保留密钥、支持思考档位与参数清空`() = runTest {
        val fx = fullExtendedTestDeps()
        val tools = allAppConfigTools(fx.deps)
        val create = tools.byName("config_create")
        val get = tools.byName("config_get")
        val patch = tools.byName("config_patch")

        val secret = "sk-super-secret-token-9876"
        val pRes = create.invoke(
            buildJsonObject {
                put("domain", "provider")
                put("fields", buildJsonObject { put("name", "DeepSeek"); put("type", "OpenAI"); put("api_key", secret) })
            },
            toolCall(),
        )
        assertTrue(pRes.text.startsWith("✅"), pRes.text)
        val pid = fx.providers.byId.keys.single()

        val pGet = get.invoke(buildJsonObject { put("domain", "provider"); put("id", pid) }, toolCall())
        assertFalse(secret in pGet.text, "严禁回吐明文 API Key：${pGet.text}")
        assertTrue("****9876" in pGet.text, pGet.text)

        // patch 改名不传 api_key 必须保留原密钥
        patch.invoke(
            buildJsonObject { put("domain", "provider"); put("id", pid); put("fields", buildJsonObject { put("name", "DeepSeek-V2") }) },
            toolCall(),
        )
        assertEquals(secret, fx.providers.byId[pid]!!.apiKey)

        // 创建模型并调整温度与思考档位
        val mRes = create.invoke(
            buildJsonObject {
                put("domain", "model")
                put(
                    "fields",
                    buildJsonObject {
                        put("provider_id", pid)
                        put("wire_id", "deepseek-r1")
                        put("temperature", 0.7)
                        put("thinking_selected_index", 2)
                    },
                )
            },
            toolCall(),
        )
        assertTrue(mRes.text.startsWith("✅"), mRes.text)
        val mid = fx.models.modelsSnapshot().single().id
        assertEquals(0.7f, fx.models.getById(mid)!!.temperature)
        assertEquals(2, fx.models.getById(mid)!!.thinking!!.selectedIndex)

        // 显式 null 清空温度
        patch.invoke(
            buildJsonObject { put("domain", "model"); put("id", mid); put("fields", buildJsonObject { put("temperature", JsonNull) }) },
            toolCall(),
        )
        assertNull(fx.models.getById(mid)!!.temperature)
    }

    @Test
    fun `mcp_server、web_search、tool_settings 与媒体语音配置均严格脱敏且省略保留密钥`() = runTest {
        val fx = fullExtendedTestDeps()
        val tools = allAppConfigTools(fx.deps)
        val create = tools.byName("config_create")
        val get = tools.byName("config_get")
        val patch = tools.byName("config_patch")

        // 1. MCP headers 脱敏
        val mcpSecret = "Bearer mcp-secret-1234"
        create.invoke(
            buildJsonObject {
                put("domain", "mcp_server")
                put(
                    "fields",
                    buildJsonObject {
                        put("name", "DemoMCP")
                        put("url", "https://mcp.example.com")
                        put("headers_json", """{"Authorization":"$mcpSecret"}""")
                    },
                )
            },
            toolCall(),
        )
        val mcpId = fx.mcpServers.byId.keys.single()
        val mcpView = get.invoke(buildJsonObject { put("domain", "mcp_server"); put("id", mcpId) }, toolCall())
        assertFalse(mcpSecret in mcpView.text, mcpView.text)
        assertTrue("****1234" in mcpView.text, mcpView.text)

        // 2. WebSearch api_key 脱敏与省略保留
        val wsSecret = "brave-secret-5566"
        create.invoke(
            buildJsonObject {
                put("domain", "web_search")
                put(
                    "fields",
                    buildJsonObject {
                        put("tool_name", "brave_web")
                        put("display_name", "Brave")
                        put("engine", "BRAVE")
                        put("api_key", wsSecret)
                    },
                )
            },
            toolCall(),
        )
        val wsId = fx.webSearch.items.single().id
        val wsView = get.invoke(buildJsonObject { put("domain", "web_search"); put("id", wsId) }, toolCall())
        assertFalse(wsSecret in wsView.text, wsView.text)
        patch.invoke(
            buildJsonObject { put("domain", "web_search"); put("id", wsId); put("fields", buildJsonObject { put("display_name", "Brave2") }) },
            toolCall(),
        )
        assertEquals(wsSecret, fx.webSearch.items.single().connection.apiKey)

        // 3. ToolSettings 脱敏
        val vcKey = "vc-secret-7788"
        val cookie = "sid=hanime-secret-9900"
        patch.invoke(
            buildJsonObject {
                put("domain", "tool_settings")
                put(
                    "fields",
                    buildJsonObject {
                        put("vercel_gateway_api_key", vcKey)
                        put("hanime_cookie", cookie)
                        put("mcp_long_task_server_ids", buildJsonArray { add(mcpId) })
                    },
                )
            },
            toolCall(),
        )
        val tsView = get.invoke(buildJsonObject { put("domain", "tool_settings") }, toolCall())
        assertFalse(vcKey in tsView.text && cookie in tsView.text, tsView.text)
        assertTrue("****7788" in tsView.text && "****9900" in tsView.text, tsView.text)

        // 4. VoiceProfile 同方向互斥 + 脱敏
        val voiceSecret = "voice-key-4321"
        create.invoke(
            buildJsonObject {
                put("domain", "voice_profile")
                put("fields", buildJsonObject { put("name", "TTS1"); put("kind", "TTS"); put("enabled", true); put("api_key", voiceSecret) })
            },
            toolCall(),
        )
        create.invoke(
            buildJsonObject {
                put("domain", "voice_profile")
                put("fields", buildJsonObject { put("name", "TTS2"); put("kind", "TTS"); put("enabled", true) })
            },
            toolCall(),
        )
        assertEquals(1, fx.voices.items.count { it.kind == VoiceKind.TTS && it.enabled })
        val vView = get.invoke(buildJsonObject { put("domain", "voice_profile"); put("id", fx.voices.items.first().id) }, toolCall())
        assertFalse(voiceSecret in vView.text, vView.text)

        // 5. AdvancedImage / Video patch 省略 api_key 保留旧密钥
        val imgSecret = "img-secret-2233"
        create.invoke(
            buildJsonObject {
                put("domain", "advanced_image_profile")
                put("fields", buildJsonObject { put("name", "Img1"); put("wire_id", "imagen-3"); put("api_key", imgSecret) })
            },
            toolCall(),
        )
        val imgId = fx.advImages.byId.keys.single()
        patch.invoke(
            buildJsonObject { put("domain", "advanced_image_profile"); put("id", imgId); put("fields", buildJsonObject { put("name", "Img2") }) },
            toolCall(),
        )
        assertEquals(imgSecret, fx.advImages.byId[imgId]!!.apiKey)
        assertFalse(imgSecret in get.invoke(buildJsonObject { put("domain", "advanced_image_profile"); put("id", imgId) }, toolCall()).text)
    }

    @Test
    fun `knowledge_base、workenv、user_profile、tool_description 与 automation 完整可用`() = runTest {
        val fx = fullExtendedTestDeps()
        val tools = allAppConfigTools(fx.deps)
        val create = tools.byName("config_create")
        val patch = tools.byName("config_patch")
        val get = tools.byName("config_get")

        // KnowledgeBase
        assertTrue(
            create.invoke(
                buildJsonObject { put("domain", "knowledge_base"); put("fields", buildJsonObject { put("name", "文档库"); put("top_k", 8) }) },
                toolCall(),
            ).text.startsWith("✅"),
        )
        assertEquals(8, fx.kbs.byId.values.single().topK)

        // WorkEnv + 拓展开关
        assertTrue(
            create.invoke(
                buildJsonObject { put("domain", "workenv"); put("fields", buildJsonObject { put("name", "代码仓"); put("ext_native_shell", true) }) },
                toolCall(),
            ).text.startsWith("✅"),
        )
        val wid = fx.workEnvs.byId.keys.single()
        assertEquals(true, fx.workEnvs.exts[wid]!!.nativeShell)

        // UserProfile & ToolDescription
        assertTrue(
            patch.invoke(
                buildJsonObject { put("domain", "user_profile"); put("fields", buildJsonObject { put("name", "Alice"); put("persona", "Android 架构师") }) },
                toolCall(),
            ).text.startsWith("✅"),
        )
        assertEquals("Alice", fx.userProfile.profile.name)
        assertTrue(
            patch.invoke(
                buildJsonObject { put("domain", "tool_description"); put("id", "url_content"); put("fields", buildJsonObject { put("description", "精简抓取") }) },
                toolCall(),
            ).text.startsWith("✅"),
        )
        assertEquals("精简抓取", fx.toolDescriptions.map["url_content"])

        // Automation（rounds 触发器 + 绑定覆盖）
        val autoRes = create.invoke(
            buildJsonObject {
                put("domain", "automation")
                put(
                    "fields",
                    buildJsonObject {
                        put("title", "每3轮复盘")
                        put("anchor_type", "GLOBAL")
                        put("execution", "CHILD")
                        put("preset_id", "p1")
                        put(
                            "triggers",
                            buildJsonArray {
                                add(buildJsonObject { put("type", "rounds"); put("every_n_turns", 3) })
                            },
                        )
                    },
                )
            },
            toolCall(),
        )
        assertTrue(autoRes.text.startsWith("✅"), autoRes.text)
        val aid = fx.automations.byId.keys.single()
        assertTrue("每3轮复盘" in get.invoke(buildJsonObject { put("domain", "automation"); put("id", aid) }, toolCall()).text)
    }
}

// ---- 最小内存 Fake 仓库 ----

internal class FakeWritableModelRepo : ModelRepository {
    val byId = linkedMapOf<String, ModelInfo>()
    override val models: Flow<List<ModelInfo>> get() = MutableStateFlow(byId.values.toList())
    override fun modelsSnapshot(): List<ModelInfo> = byId.values.toList()
    override suspend fun getById(id: String): ModelInfo? = byId[id]
    override suspend fun getByProvider(providerId: String): List<ModelInfo> = byId.values.filter { it.providerId == providerId }
    override suspend fun upsert(model: ModelInfo) { byId[model.id] = model }
    override suspend fun delete(id: String) { byId.remove(id) }
}

internal class FakeProviderRepo : ProviderRepository {
    val byId = linkedMapOf<String, Provider>()
    override val providers: Flow<List<Provider>> get() = MutableStateFlow(byId.values.toList())
    override suspend fun getById(id: String): Provider? = byId[id]
    override suspend fun upsert(provider: Provider) { byId[provider.id] = provider }
    override suspend fun delete(id: String) { byId.remove(id) }
    override suspend fun reorder(orderedIds: List<String>) = Unit
}

internal class FakeKbRepo : KnowledgeBaseRepository {
    val byId = linkedMapOf<String, KnowledgeBase>()
    override val knowledgeBases: Flow<List<KnowledgeBase>> get() = MutableStateFlow(byId.values.toList())
    override suspend fun getById(id: String): KnowledgeBase? = byId[id]
    override suspend fun upsert(knowledgeBase: KnowledgeBase) { byId[knowledgeBase.id] = knowledgeBase }
    override suspend fun delete(id: String) { byId.remove(id) }
}

internal class FakeWorkEnvRepo : WorkEnvRepository {
    val byId = linkedMapOf<String, WorkEnv>()
    val exts = linkedMapOf<String, WorkEnvExtension>()
    override val workEnvs: Flow<List<WorkEnv>> get() = MutableStateFlow(byId.values.toList())
    override suspend fun getById(id: String): WorkEnv? = byId[id]
    override suspend fun create(name: String): WorkEnv =
        WorkEnv(id = "w-${byId.size + 1}", name = name, kind = WorkEnvKind.ANDROID_PROOT).also { byId[it.id] = it }
    override suspend fun rename(id: String, name: String) { byId[id]?.let { byId[id] = it.copy(name = name) } }
    override suspend fun delete(id: String) { byId.remove(id) }
    override suspend fun extension(id: String): WorkEnvExtension? = exts[id] ?: WorkEnvExtension()
    override suspend fun setExtension(id: String, extension: WorkEnvExtension) { exts[id] = extension }
}

internal class FakeMcpRepo : McpServerRepository {
    val byId = linkedMapOf<String, McpServer>()
    override val servers: Flow<List<McpServer>> get() = MutableStateFlow(byId.values.toList())
    override suspend fun getById(id: String): McpServer? = byId[id]
    override suspend fun upsert(server: McpServer) { byId[server.id] = server }
    override suspend fun delete(id: String) { byId.remove(id) }
}

internal class FakeWebSearchRepo : WebSearchSettingsRepository {
    val items = mutableListOf<WebSearchService>()
    override val settings: Flow<WebSearchSettings> get() = MutableStateFlow(WebSearchSettings(items.toList()))
    override suspend fun save(service: WebSearchService, creating: Boolean) {
        items.removeAll { it.id == service.id }
        items += service
    }
    override suspend fun setServiceEnabled(id: String, enabled: Boolean) {
        items.replaceAll { if (it.id == id) it.copy(enabled = enabled) else it }
    }
    override suspend fun remove(id: String) { items.removeAll { it.id == id } }
}

internal class FakeVoiceRepo : VoiceProfilesRepository {
    val items = mutableListOf<VoiceProfile>()
    override val profiles: Flow<List<VoiceProfile>> get() = MutableStateFlow(items.toList())
    override suspend fun save(profiles: List<VoiceProfile>) { items.clear(); items.addAll(profiles) }
}

internal class FakeAdvImageRepo : AdvancedImageProfileRepository {
    val byId = linkedMapOf<String, AdvancedImageAccess>()
    override val profiles: Flow<List<AdvancedImageProfile>> get() = MutableStateFlow(byId.values.map { it.profile })
    override suspend fun access(id: String): AdvancedImageAccess? = byId[id]
    override suspend fun save(profile: AdvancedImageProfile, apiKey: String) { byId[profile.id] = AdvancedImageAccess(profile, apiKey) }
    override suspend fun delete(id: String) { byId.remove(id) }
}

internal class FakeVideoRepo : VideoProfileRepository {
    val byId = linkedMapOf<String, VideoAccess>()
    override val profiles: Flow<List<VideoProfile>> get() = MutableStateFlow(byId.values.map { it.profile })
    override suspend fun access(id: String): VideoAccess? = byId[id]
    override suspend fun save(profile: VideoProfile, apiKey: String) { byId[profile.id] = VideoAccess(profile, apiKey) }
    override suspend fun delete(id: String) { byId.remove(id) }
}

internal class FakeUserProfileRepo : UserProfileRepository {
    var profile = UserProfile()
    override val userProfile: Flow<UserProfile> get() = MutableStateFlow(profile)
    override fun userProfileSnapshot(): UserProfile = profile
    override suspend fun setProfileName(name: String) { profile = profile.copy(name = name) }
    override suspend fun setProfileAvatar(avatar: String) { profile = profile.copy(avatar = avatar) }
    override suspend fun setProfilePersona(persona: String) { profile = profile.copy(persona = persona) }
}

internal class FakeToolDescRepo : ToolDescriptionRepository {
    val map = linkedMapOf<String, String>()
    override val overrides: Flow<Map<String, String>> get() = MutableStateFlow(map.toMap())
    override suspend fun setOverride(toolName: String, description: String) { map[toolName] = description }
}

internal class FakeToolSettingsRepo : ToolSettingsRepository {
    var vercel = ""
    var cookie = ""
    val longTasks = linkedSetOf<String>()
    override val vercelGatewayApiKey: Flow<String> get() = MutableStateFlow(vercel)
    override suspend fun setVercelGatewayApiKey(apiKey: String) { vercel = apiKey }
    override val hanimeCookie: Flow<String> get() = MutableStateFlow(cookie)
    override suspend fun setHanimeCookie(cookie: String) { this.cookie = cookie }
    override val mcpLongTaskServerIds: Flow<Set<String>> get() = MutableStateFlow(longTasks.toSet())
    override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) {
        if (enabled) longTasks += serverId else longTasks -= serverId
    }
}

internal class FakeAutomationRepo : AutomationRepository {
    val byId = linkedMapOf<String, AutomationTask>()
    override val tasks: Flow<List<AutomationTask>> get() = MutableStateFlow(byId.values.toList())
    override suspend fun getById(id: String): AutomationTask? = byId[id]
    override suspend fun upsert(task: AutomationTask) { byId[task.id] = task }
    override fun observeConfigBase(anchorType: String, anchorId: String): Flow<AgentConfigBaseline?> = flowOf(null)
    override suspend fun createWithBindings(task: AutomationTask, overrides: AgentConfigOverrides, sessionAssistantId: String?): AutomationCreateResult {
        byId[task.id] = task.copy(bindingOverrides = overrides)
        return AutomationCreateResult.CREATED
    }
    override suspend fun copyTask(id: String, title: String) {
        val src = byId[id] ?: return
        val nid = "copy-${byId.size + 1}"
        byId[nid] = src.copy(id = nid, title = title, enabled = false)
    }
    override suspend fun setScope(id: String, target: AutomationTarget): AutomationScopeResult {
        val old = byId[id] ?: return AutomationScopeResult.MISSING_TASK
        byId[id] = old.copy(anchorType = target.anchorType, anchorId = target.anchorId)
        return AutomationScopeResult.APPLIED
    }
    override suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int): Boolean = false
    override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean = false
    override suspend fun delete(id: String) { byId.remove(id) }
    override fun observeExecutionError(sessionId: String): Flow<String?> = flowOf(null)
    override suspend fun recordRun(run: AutomationRun) = Unit
    override suspend fun deleteByAnchor(anchorId: String) = Unit
    override suspend fun sweepRuns(cutoff: Long) = Unit
}
