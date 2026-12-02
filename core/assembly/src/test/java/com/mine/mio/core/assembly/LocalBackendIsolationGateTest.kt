package com.mine.mio.core.assembly

import com.mine.mio.core.agent.orchestrate.SubagentTurnRunner
import com.mine.mio.core.automation.di.automationModule
import com.mine.mio.core.automation.engine.AutomationOrchestrator
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.backup.BackupHostInfo
import com.mine.mio.core.backup.di.dataBackupCoreModule
import com.mine.mio.core.database.db.FlowExecutionDatabase
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.database.db.VideoDatabase
import com.mine.mio.core.database.di.databaseJvmModule
import com.mine.mio.core.datastore.di.dataStoreCoreModule
import com.mine.mio.core.domain.assistant.AssistantDeletion
import com.mine.mio.core.domain.automation.AutomationResultNotices
import com.mine.mio.core.domain.automation.ManualAutomation
import com.mine.mio.core.domain.automation.RoundAutomation
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.generation.ComfyDefinitions
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.ComfyProfileTest
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.session.*
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.domain.workspace.WorkspaceSourcesInspector
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.knowledge.di.knowledgeJvmModule
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.memory.di.memoryJvmModule
import com.mine.mio.core.memory.tool.MemoryToolRuns
import com.mine.mio.core.model.*
import com.mine.mio.core.network.di.networkCoreModule
import com.mine.mio.core.plugin.PluginBridge
import com.mine.mio.core.plugin.PluginJsEngine
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.repository.StorageCleanerRepositoryImpl
import com.mine.mio.core.repository.StorageStatsRepositoryImpl
import com.mine.mio.core.repository.di.RepositoryPaths
import com.mine.mio.core.repository.di.repositoryCoreModule
import com.mine.mio.core.repository.generation.VideoTasks
import com.mine.mio.core.runtime.*
import com.mine.mio.core.tools.di.toolCoreModule
import com.mine.mio.core.workenv.di.hostWorkEnvModule
import java.io.File
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.core.KoinApplication
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * 本机后端与远端路由（Switchable*）隔离门禁：
 * 模拟 Android 侧 `BackendRouterModule` 将全部 63 个可切节点接口覆盖为毒化远端代理的场景，
 * 1) 递归扫描全部本机后台运行时根对象图，断言零字段持有任何毒化代理（杜绝 DI 串台）；
 * 2) 端到端重现 `qq_bot` 创建会话 + `sendAgentMessage` 链路，断言会话、消息与流式模型调用全部落在本机仓，
 *    零触达远端代理（根治双端建会话 + `RemoteChatStreamRepository` `max_tokens=16` 截断）。
 */
class LocalBackendIsolationGateTest {

    private interface PoisonedSwitchableMarker {
        val poisonedInterfaceName: String
    }

    @Test
    fun `local backend object graph holds zero Switchable or Remote references`(@TempDir dir: File) {
        withIsolatedGraph(dir) { app ->
            val koin = app.koin
            val local = named("local_backend")
            val roots: Map<String, Any> = linkedMapOf(
                "AgentRuntime" to koin.get<AgentRuntime>(),
                "PluginManager" to koin.get<PluginManager>(),
                "PluginHostApi" to koin.get<PluginHostApi>(),
                "PluginDaemonRunner" to koin.get<PluginDaemonRunner>(),
                "AutomationOrchestrator" to koin.get<AutomationOrchestrator>(),
                "TimeTriggerEngine" to koin.get<TimeTriggerEngine>(),
                "RoundAutomation" to koin.get<RoundAutomation>(),
                "ToolCatalog(local)" to koin.get<ToolCatalog>(local).also { it.all() },
                "ToolDispatcher" to koin.get<ToolDispatcher>(),
                "SessionPermissions(local)" to koin.get<SessionPermissions>(local),
                "ChatPromptAssembler" to koin.get<ChatPromptAssembler>(),
                "ContextBudget" to koin.get<ContextBudget>(),
                "TurnPipelineRegistry" to koin.get<TurnPipelineRegistry>(),
                "SlashCommandRegistry" to koin.get<SlashCommandRegistry>(),
                "SubagentTurnRunner" to koin.get<SubagentTurnRunner>(),
                "SubagentSupervisor" to koin.get<SubagentSupervisor>(),
                "McpToolRegistry(local)" to koin.get<McpToolRegistry>(local),
                "McpOAuthCoordinator(local)" to koin.get<McpOAuthCoordinator>(local),
                "BackgroundJobCenter(local)" to koin.get<BackgroundJobCenter>(local),
                "VercelGateway(local)" to koin.get<VercelGateway>(local),
                "PermissionEnvironmentSource(local)" to koin.get<PermissionEnvironmentSource>(local),
                "WorkspaceSourcesInspector(local)" to koin.get<WorkspaceSourcesInspector>(local),
                "RuntimeSessionSend" to koin.get<RuntimeSessionSend>(),
                "RuntimeInteractions" to koin.get<RuntimeInteractions>(),
                "RuntimeAgentCommands" to koin.get<RuntimeAgentCommands>(),
                "SessionLifecycle" to koin.get<SessionLifecycle>(),
                "AssistantDeletion" to koin.get<AssistantDeletion>(),
                "WorkspaceRebinder" to koin.get<WorkspaceRebinder>(),
                "RuntimeBackgroundDelivery" to koin.get<RuntimeBackgroundDelivery>(),
                "MediaRepository(local)" to koin.get<MediaRepository>(local),
                "StorageStatsRepositoryImpl" to koin.get<StorageStatsRepositoryImpl>(),
                "StorageCleanerRepositoryImpl" to koin.get<StorageCleanerRepositoryImpl>(),
                "SessionQuery" to koin.get<SessionQuery>(),
                "ComfyImageJobs(local)" to koin.get<ComfyImageJobs>(local),
                "VideoTasks" to koin.get<VideoTasks>(),
                "MemoryToolRuns" to koin.get<MemoryToolRuns>(),
                "KnowledgeIndexRepository(local)" to koin.get<KnowledgeIndexRepository>(local),
            )
            // 同时校验本地与远端覆盖确实生效：未限定接口指向毒化代理，本机根图绝不引用任何毒化代理。
            assertTrue(koin.get<SessionRepository>() is PoisonedSwitchableMarker)
            assertTrue(koin.get<ChatStreamRepository>() is PoisonedSwitchableMarker)

            val leaks = mutableListOf<String>()
            val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
            for ((name, root) in roots) {
                scanForPoisoned(root, name, visited, leaks, depth = 0)
            }
            assertTrue(leaks.isEmpty(), "检测到本机后端串台引用 Switchable/Remote：\n${leaks.joinToString("\n")}")
        }
    }

    @Test
    fun `plugin createSession and sendAgentMessage stay on local backend when Switchable routes to remote`(@TempDir dir: File) = runBlocking {
        val localStreamRequests = CopyOnWriteArrayList<ChatStreamRequest>()
        val fakeLocalStream = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                localStreamRequests += request
                emit(ChatStreamEvent.TextDelta("本机正常回复"))
                emit(ChatStreamEvent.Done())
            }
        }
        withIsolatedGraph(
            dir = dir,
            extraOverride = module {
                single<ChatStreamRepository>(named("local_backend")) { fakeLocalStream }
            },
        ) { app ->
            val koin = app.koin
            val local = named("local_backend")
            val localProviders = koin.get<ProviderRepository>(local)
            val localModels = koin.get<ModelRepository>(local)
            val localAssistants = koin.get<AssistantRepository>(local)
            val localSessions = koin.get<SessionRepository>(local)
            val localMessages = koin.get<MessageRepository>(local)
            val localSelection = koin.get<SelectionStore>(local)

            localProviders.upsert(
                Provider(
                    id = "p-local",
                    name = "LocalOpenAI",
                    type = ProviderType.OpenAI,
                    baseUrl = "https://example.invalid/v1",
                    apiKey = "sk-test",
                ),
            )
            localModels.upsert(
                ModelInfo(
                    id = "m-local",
                    wireId = "deepseek/deepseek-v4.1-flash",
                    name = "deepseek/deepseek-v4.1-flash",
                    providerId = "p-local",
                ),
            )
            localAssistants.upsert(Assistant(id = "a1", name = "默认助手", avatar = "默", modelId = "m-local"))
            com.mine.mio.core.domain.prompt.preset.BuiltinPresetSeeder.seed(koin.get(local))
            localSelection.setModelId("m-local")
            localSelection.syncStartupMirror(StartupSnapshot(modelId = "m-local", assistantId = "a1"))
            koin.get<AgentRuntime>().awaitReady()

            val hostApi = koin.get<PluginHostApi>()
            val created = hostApi.createSession(PluginCreateSessionInput(assistantId = "a1", title = "QQ · test"))
            assertNotNull(localSessions.getById(created.id))

            val submitted = hostApi.sendAgentMessage(
                pluginId = "qq_bot",
                sessionId = created.id,
                input = PluginAgentSendInput(text = "小猫咪？"),
            )
            val terminal = withTimeout(10_000L) {
                koin.get<AgentQueries>(local).awaitRun(submitted.runId)
            }
            val logFile = File(dir, "files/session-log/${created.id}.jsonl")
            val logSnippet = if (logFile.isFile) logFile.readText() else "<no log>"
            assertEquals(
                AgentRunView.State.COMPLETED,
                terminal?.state,
                "run failed: $terminal\nlog:\n$logSnippet",
            )
            assertEquals(1, localStreamRequests.size)
            assertEquals("deepseek/deepseek-v4.1-flash", localStreamRequests.single().modelId)
            assertEquals(null, localStreamRequests.single().maxTokens)
            val messages = localMessages.getTimeline(created.id).messages
            assertTrue(messages.any { msg -> msg.role == ChatRole.User && msg.parts.filterIsInstance<ChatMessagePart.Text>().any { it.content == "小猫咪？" } })
            assertTrue(messages.any { msg -> msg.role == ChatRole.Assistant && msg.parts.filterIsInstance<ChatMessagePart.Text>().any { it.content.contains("本机正常回复") } })
        }
    }

    private fun withIsolatedGraph(
        dir: File,
        extraOverride: org.koin.core.module.Module? = null,
        block: suspend (KoinApplication) -> Unit,
    ) = runBlocking {
        val local = named("local_backend")
        val config = DesktopNodeConfig(
            platform = HostPlatform.LINUX,
            dataDir = dir,
            nodeName = "isolation-gate",
            autoProvisionRuntime = false,
        )
        val backupPaths = config.ensureDirectories()
        val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val baseModules = buildList {
            add(databaseJvmModule(config.dbDir))
            add(dataStoreCoreModule({ config.dsDir }, scope = { dataStoreScope }))
            add(networkCoreModule { config.cacheDir })
            add(memoryJvmModule(config.dbDir))
            add(knowledgeJvmModule(config.dbDir, config.cacheDir))
            add(repositoryCoreModule(paths = { RepositoryPaths(config.filesDir, config.cacheDir, config.noBackupDir) }))
            add(dataBackupCoreModule(paths = { backupPaths }, hostInfo = { BackupHostInfo(device = "test") }))
            add(toolCoreModule(localQualifier = local) { config.cacheDir })
            add(hostWorkEnvModule(baseDir = File(config.filesDir, "workenv"), skillsDir = File(config.filesDir, "skills")))
            add(automationModule(local))
            add(sharedAgentRuntimeModule(localQualifier = local) { config.filesDir })
            add(sharedPluginAndSkillModule(filesDir = { config.filesDir }, logcatReader = { emptyList() }, localQualifier = local))
            add(
                sharedCoreServicesAndToolsModule(
                    filesDir = { config.filesDir },
                    cacheDir = { config.cacheDir },
                    platformTools = { _, _, _ -> emptyList() },
                    localQualifier = local,
                ),
            )
            add(platformStubsModule())
            if (extraOverride != null) add(extraOverride)
            add(poisonedSwitchableOverrideModule())
        }
        val app = koinApplication { modules(baseModules) }
        try {
            block(app)
        } finally {
            runCatching { app.koin.get<MioCoreScopes>().shutdown() }
            runCatching { app.koin.get<MioDatabase>().close() }
            runCatching { app.koin.get<UsageDatabase>().close() }
            runCatching { app.koin.get<VideoDatabase>().close() }
            runCatching { app.koin.get<FlowExecutionDatabase>().close() }
            runCatching { app.koin.get<MemoryDatabase>().close() }
            runCatching { app.koin.get<KnowledgeDatabase>().close() }
            runCatching { runBlocking { dataStoreScope.coroutineContext.job.cancelAndJoin() } }
            runCatching { app.close() }
        }
    }

    private fun platformStubsModule() = module {
        single<HostPlatform> { HostPlatform.LINUX }
        single<com.mine.mio.core.domain.media.PlatformMediaCodec> { com.mine.mio.core.domain.media.PlatformMediaCodec.Noop }
        single<PluginJsEngine> {
            object : PluginJsEngine {
                override suspend fun execute(
                    script: String,
                    scriptName: String,
                    bridges: Map<String, PluginBridge>,
                    preamble: String?,
                    entryExpression: String,
                    timeoutMs: Long,
                ): String? = null

                override suspend fun precheck(
                    script: String,
                    pluginId: String,
                    requiredFunctions: List<Pair<String, Boolean>>,
                ) = Unit
            }
        }
        single<KeepAliveControl> {
            object : KeepAliveControl {
                override val daemonState: StateFlow<DaemonState> = MutableStateFlow(DaemonState(running = false))
                override fun isBatteryOptimizationIgnored() = true
                override fun requestIgnoreBatteryOptimization() {}
                override fun isNotificationAllowed() = true
                override fun openNotificationSettings() {}
                override fun openAutoStartSettings() {}
                override fun syncDaemonState() {}
            }
        }
        single<SystemPermissionGateway> {
            object : SystemPermissionGateway {
                override fun snapshot() = SystemPermissionSnapshot()
                override fun openNotificationSettings() {}
                override fun requestBatteryOptimization() {}
                override fun openAutoStartSettings() = AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK
                override fun openAssociatedStartSettings() = AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK
                override fun openOverlaySettings() {}
                override fun openAllFilesSettings() {}
                override fun openAccessibilitySettings() {}
                override fun openShizukuApp() = false
                override fun openAppDetailsSettings() {}
            }
        }
        single<MobileStatusRepository> {
            object : MobileStatusRepository {
                override val accessibilityEnabled: Flow<Boolean> = flowOf(false)
                override val captureReady: Flow<Boolean> = flowOf(false)
                override val adbState: Flow<MobileAdbState> = flowOf(MobileAdbState.UNAVAILABLE)
                override fun requestAdbPermission() {}
                override suspend fun refresh() {}
            }
        }
    }

    private fun poisonedSwitchableOverrideModule() = module {
        single<ProviderRepository> { poisoned() }
        single<ModelRepository> { poisoned() }
        single<AssistantRepository> { poisoned() }
        single<SessionRepository> { poisoned() }
        single<MessageRepository> { poisoned() }
        single<ConfigRepository> { poisoned() }
        single<SelectionStore> { poisoned() }
        single<SessionForkRepository> { poisoned() }
        single<SessionSendCommands> { poisoned() }
        single<SessionLifecycleCommands> { poisoned() }
        single<AgentCommands> { poisoned() }
        single<AgentQueries> { poisoned() }
        single<AgentInteractions> { poisoned() }
        single<AgentPresentation> { poisoned() }
        single<RuntimeTimelineUpdates> { poisoned() }
        single<SessionPermissions> { poisoned() }
        single<SessionTodoSource> { poisoned() }
        single<WorkEnvRepository> { poisoned() }
        single<WorkEnvFileRepository> { poisoned() }
        single<KnowledgeBaseRepository> { poisoned() }
        single<KnowledgeIndexRepository> { poisoned() }
        single<MemoryRepository> { poisoned() }
        single<PresetRepository> { poisoned() }
        single<WorldBookRepository> { poisoned() }
        single<RegexRepository> { poisoned() }
        single<RegexGroupRepository> { poisoned() }
        single<SkillRepository> { poisoned() }
        single<McpServerRepository> { poisoned() }
        single<FlowRepository> { poisoned() }
        single<FlowExecutionRepository> { poisoned() }
        single<AutomationRepository> { poisoned() }
        single<ManualAutomation> { poisoned() }
        single<AutomationResultNotices> { poisoned() }
        single<MediaRepository> { poisoned() }
        single<UsageStatsRepository> { poisoned() }
        single<StorageStatsRepository> { poisoned() }
        single<RemoteModelRepository> { poisoned() }
        single<ChatStreamRepository> { poisoned() }
        single<LinuxEnvRepository> { poisoned() }
        single<DataBackupRepository> { poisoned() }
        single<StorageCleanerRepository> { poisoned() }
        single<AttachmentRepository> { poisoned() }
        single<NodeFileRepository> { poisoned() }
        single<ToolSettingsRepository> { poisoned() }
        single<ToolDescriptionRepository> { poisoned() }
        single<WebSearchSettingsRepository> { poisoned() }
        single<WebSearchRepository> { poisoned() }
        single<NetworkLogRepository> { poisoned() }
        single<SessionLogSource> { poisoned() }
        single<PluginStore> { poisoned() }
        single<PluginRuntimeStatusProvider> { poisoned() }
        single<VoiceProfilesRepository> { poisoned() }
        single<AsrRepository> { poisoned() }
        single<TtsRepository> { poisoned() }
        single<GeminiVoicesRepository> { poisoned() }
        single<AdvancedImageProfileRepository> { poisoned() }
        single<VideoProfileRepository> { poisoned() }
        single<ImageGenerationRepository> { poisoned() }
        single<AdvancedImageGenerationRepository> { poisoned() }
        single<ComfyDefinitions> { poisoned() }
        single<ComfyProfileTest> { poisoned() }
        single<ComfyImageJobs> { poisoned() }
        single<VideoGenerationService> { poisoned() }
        single<BackgroundJobCenter> { poisoned() }
        single<UserProfileRepository> { poisoned() }
        single<SettingsRepository> { poisoned() }
        single<ToolCatalog> { poisoned() }
        single<VercelGateway> { poisoned() }
        single<McpToolRegistry> { poisoned() }
        single<McpOAuthCoordinator> { poisoned() }
        single<PermissionEnvironmentSource> { poisoned() }
        single<WorkspaceSourcesInspector> { poisoned() }
    }

    private inline fun <reified T : Any> poisoned(): T {
        val name = T::class.java.simpleName
        return Proxy.newProxyInstance(
            T::class.java.classLoader,
            arrayOf(T::class.java, PoisonedSwitchableMarker::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "getPoisonedInterfaceName" -> name
                "toString" -> "PoisonedSwitchableProxy($name)"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> throw AssertionError("本机后端越界调用了 Switchable/Remote 接口：$name.${method.name}")
            }
        } as T
    }

    private fun scanForPoisoned(
        node: Any?,
        path: String,
        visited: MutableSet<Any>,
        leaks: MutableList<String>,
        depth: Int,
    ) {
        if (node == null || depth > 14) return
        if (node is PoisonedSwitchableMarker) {
            leaks += "$path -> ${node.poisonedInterfaceName}"
            return
        }
        val cls = node.javaClass
        if (cls.isPrimitive || node is String || node is Number || node is Boolean || node is Char || node is Enum<*> || node is File || node is Class<*>) {
            return
        }
        val pkg = cls.name
        if (
            pkg.startsWith("org.koin.") ||
            pkg.startsWith("kotlinx.coroutines.") ||
            pkg.startsWith("okhttp3.") ||
            pkg.startsWith("okio.") ||
            pkg.startsWith("androidx.room.") ||
            pkg.startsWith("androidx.sqlite.") ||
            pkg.startsWith("androidx.datastore.") ||
            pkg.startsWith("sun.") ||
            pkg.startsWith("jdk.") ||
            pkg.startsWith("java.lang.") ||
            pkg.startsWith("java.nio.") ||
            pkg.startsWith("java.io.") ||
            pkg.startsWith("java.net.") ||
            pkg.startsWith("java.security.") ||
            pkg.startsWith("java.util.concurrent.locks.") ||
            pkg.startsWith("java.util.concurrent.atomic.")
        ) {
            return
        }
        if (!visited.add(node)) return

        when (node) {
            is Lazy<*> -> if (node.isInitialized()) scanForPoisoned(node.value, "$path.value", visited, leaks, depth + 1)
            is Array<*> -> node.forEachIndexed { i, v -> scanForPoisoned(v, "$path[$i]", visited, leaks, depth + 1) }
            is Iterable<*> -> {
                var i = 0
                for (v in node) scanForPoisoned(v, "$path[${i++}]", visited, leaks, depth + 1)
            }
            is Map<*, *> -> node.entries.forEach { (k, v) ->
                scanForPoisoned(v, "$path[$k]", visited, leaks, depth + 1)
            }
            else -> {
                if (!pkg.startsWith("com.mine.mio.") && !pkg.startsWith("kotlin.")) return
                var cur: Class<*>? = cls
                while (cur != null && cur != Any::class.java) {
                    for (field in cur.declaredFields) {
                        if (Modifier.isStatic(field.modifiers)) continue
                        val value = runCatching {
                            field.isAccessible = true
                            field.get(node)
                        }.getOrNull()
                        scanForPoisoned(value, "$path.${field.name}", visited, leaks, depth + 1)
                    }
                    cur = cur.superclass
                }
            }
        }
    }
}
