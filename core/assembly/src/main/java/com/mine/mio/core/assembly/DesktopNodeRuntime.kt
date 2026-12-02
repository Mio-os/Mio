package com.mine.mio.core.assembly

import com.mine.mio.core.automation.engine.AutomationDeliverBus
import com.mine.mio.core.automation.engine.AutomationOrchestrator
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.backup.DataBackupRepositoryImpl
import com.mine.mio.core.backup.RestoreReconciler
import com.mine.mio.core.browser.cdp.CdpBrowserProcessManager
import com.mine.mio.core.database.db.FlowExecutionDatabase
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.database.db.VideoDatabase
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.generation.ComfyDefinitions
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.ComfyProfileTest
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.AsrRepository
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.GeminiVoicesRepository
import com.mine.mio.core.domain.repository.ImageGenerationRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.NetworkLogRepository
import com.mine.mio.core.domain.repository.RemoteModelRepository
import com.mine.mio.core.domain.repository.TtsRepository
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.repository.WebSearchRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.repository.asUserProfileRepository
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.SessionTodoSource
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.remote.BackendHandle
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.RemoteHttpClient
import com.mine.mio.core.repository.AssistantRepositoryImpl
import com.mine.mio.core.repository.AttachmentRepositoryImpl
import com.mine.mio.core.repository.AutomationRepositoryImpl
import com.mine.mio.core.repository.ConfigRepositoryImpl
import com.mine.mio.core.repository.FlowExecutionRepositoryImpl
import com.mine.mio.core.repository.FlowRepositoryImpl
import com.mine.mio.core.repository.McpServerRepositoryImpl
import com.mine.mio.core.repository.MessageRepositoryImpl
import com.mine.mio.core.repository.ModelRepositoryImpl
import com.mine.mio.core.repository.NodeFileRepositoryImpl
import com.mine.mio.core.repository.PresetRepositoryImpl
import com.mine.mio.core.repository.ProviderRepositoryImpl
import com.mine.mio.core.repository.RegexGroupRepositoryImpl
import com.mine.mio.core.repository.RegexRepositoryImpl
import com.mine.mio.core.repository.SelectionStoreImpl
import com.mine.mio.core.repository.SessionForker
import com.mine.mio.core.repository.SessionRepositoryImpl
import com.mine.mio.core.repository.StorageCleanerRepositoryImpl
import com.mine.mio.core.repository.StorageStatsRepositoryImpl
import com.mine.mio.core.repository.ToolDescriptionRepositoryImpl
import com.mine.mio.core.repository.ToolSettingsRepositoryImpl
import com.mine.mio.core.repository.UsageStatsRepositoryImpl
import com.mine.mio.core.repository.WorldBookRepositoryImpl
import com.mine.mio.core.runtime.HeadlessBootstrap
import com.mine.mio.core.runtime.PluginDaemonRunner
import com.mine.mio.core.runtime.RuntimeAgentCommands
import com.mine.mio.core.runtime.RuntimeAgentQueries
import com.mine.mio.core.runtime.RuntimeInteractions
import com.mine.mio.core.runtime.RuntimePresentation
import com.mine.mio.core.runtime.RuntimeSessionSend
import com.mine.mio.core.runtime.RuntimeTimeline
import com.mine.mio.core.runtime.SessionLifecycle
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.session.FileSessionLogSource
import com.mine.mio.core.skill.SkillRepositoryImpl
import com.mine.mio.core.workenv.WorkEnvFileRepositoryImpl
import com.mine.mio.core.workenv.WorkEnvRepositoryImpl
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.koin.core.Koin
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication

/**
 * 全平台统一默认服务端能力集（唯一真相，按 `HostPlatform` 正交分流）：
 * - `ANDROID`：`MOBILE` + `DEVICE` + `BROWSER`
 * - `WINDOWS`：`DEVICE` + `BROWSER`
 * - `LINUX`：`BROWSER`（无头模式，零桌面设备操控）
 */
fun defaultServerCapabilitiesFor(platform: HostPlatform): Set<String> = buildSet {
    add(ServerCapabilities.CORE_CHAT)
    add(ServerCapabilities.WORKENV)
    add(ServerCapabilities.KNOWLEDGE)
    add(ServerCapabilities.MEMORY)
    add(ServerCapabilities.SKILLS)
    add(ServerCapabilities.PLUGINS)
    add(ServerCapabilities.AUTOMATION)
    add(ServerCapabilities.FLOWS)
    add(ServerCapabilities.MEDIA)
    add(ServerCapabilities.STATS)
    add(ServerCapabilities.BROWSER)
    when (platform) {
        HostPlatform.ANDROID -> {
            add(ServerCapabilities.MOBILE)
            add(ServerCapabilities.DEVICE)
        }
        HostPlatform.WINDOWS -> add(ServerCapabilities.DEVICE)
        HostPlatform.LINUX -> Unit
    }
}

/**
 * 枚举本机可用局域网 IPv4 地址（排除回环与 link-local），供桌面 CLI 与移动端展示可直连地址。
 */
fun detectLanIpv4Addresses(): List<String> = runCatching {
    val result = linkedSetOf<String>()
    val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
    while (ifaces.hasMoreElements()) {
        val iface = ifaces.nextElement()
        if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
        val addrs = iface.inetAddresses
        while (addrs.hasMoreElements()) {
            val addr = addrs.nextElement()
            if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                addr.hostAddress?.takeIf { it.isNotBlank() }?.let(result::add)
            }
        }
    }
    result.toList().sorted()
}.getOrDefault(emptyList())

/**
 * 桌面端正交运行时总门面（供 Windows / Linux 客户端零例外复用，支持 `EMBEDDED` 单进程与 `SERVER` 双进程回环）：
 * - [startEmbedded]：本地单进程直连内核（零 HTTP 端口），同时支持热切至任意 Android / Windows / Linux 远端节点；
 * - [connectLoopbackServer]：双进程客户端模式，默认经 `127.0.0.1` 连本机 Server（绝不触碰本地库），可随时热切局域网/公网对等节点并一键回 `127.0.0.1`。
 */
class DesktopNodeRuntime private constructor(
    val platform: HostPlatform,
    val mode: NodeRuntimeMode,
    val router: BackendRouter,
    val nodeStore: DesktopServerNodeStore,
    private val koinApp: KoinApplication?,
    private val dataStoreScope: CoroutineScope?,
) : AutoCloseable {

    val koin: Koin? get() = koinApp?.koin

    override fun close() {
        runCatching { router.current.takeIf { it.isRemote }?.close() }
        val koin = koinApp?.koin
        if (koin != null) {
            runCatching { koin.get<TimeTriggerEngine>().stop() }
            runCatching { koin.getOrNull<com.mine.mio.core.domain.harness.HarnessContext>()?.dispose() }
            runCatching { (koin.getOrNull<com.mine.mio.core.plugin.PluginJsEngine>() as? AutoCloseable)?.close() }
            runCatching { koin.get<CdpBrowserProcessManager>().close() }
            runCatching { koin.get<MioCoreScopes>().shutdown() }
            closeDesktopDatabases(koin)
        }
        val dsScope = dataStoreScope
        if (dsScope != null) {
            runCatching { runBlocking { dsScope.coroutineContext.job.cancelAndJoin() } }
        }
        runCatching { koinApp?.close() }
    }

    companion object {
        /**
         * 单进程嵌入式模式（`NodeRuntimeMode.EMBEDDED`）：适合 Windows 单进程桌面运行或测试直连。
         */
        suspend fun startEmbedded(config: DesktopNodeConfig): DesktopNodeRuntime {
            val backupPaths = config.ensureDirectories()
            runCatching { RestoreReconciler(backupPaths).reconcile() }
            val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val app = koinApplication {
                modules(mioDesktopNodeModules(config, backupPaths, dataStoreScope))
            }
            try {
                app.koin.get<HeadlessBootstrap>().run(waitForSeeding = true)
                val nodeStore = DesktopServerNodeStore(config.noBackupDir)
                val localHandleLazy = lazy { buildLocalHandleFromKoin(app.koin) }
                lateinit var router: BackendRouter
                router = BackendRouter(
                    localBackendLazy = localHandleLazy,
                    nodeStore = nodeStore,
                    cacheRoot = config.cacheDir,
                    httpClientProvider = { app.koin.get<OkHttpClient>() },
                    onBackendSwitched = {
                        val active = router.current
                        val fallbackAssistant = runCatching { active.assistants.assistantsNow().firstOrNull()?.id.orEmpty() }
                            .getOrDefault("")
                        app.koin.get<ChatSelection>().reloadFrom(active.selection.startupSnapshot(), fallbackAssistant)
                    },
                )
                return DesktopNodeRuntime(
                    platform = config.platform,
                    mode = NodeRuntimeMode.EMBEDDED,
                    router = router,
                    nodeStore = nodeStore,
                    koinApp = app,
                    dataStoreScope = dataStoreScope,
                )
            } catch (t: Throwable) {
                runCatching { app.koin.get<MioCoreScopes>().shutdown() }
                closeDesktopDatabases(app.koin)
                runCatching { dataStoreScope.coroutineContext.job.cancelAndJoin() }
                runCatching { app.close() }
                throw t
            }
        }

        /**
         * 双进程客户端模式（`NodeRuntimeMode.SERVER`）：客户端不打开本地库，默认经 `127.0.0.1` 连本机 Server，
         * 亦可随时切换至局域网/公网 Android / Windows / Linux 对等节点。
         */
        suspend fun connectLoopbackServer(
            platform: HostPlatform,
            clientDataDir: File,
            loopbackProfile: ServerNodeProfile,
            httpClient: OkHttpClient = RemoteHttpClient.defaultClient(),
        ): DesktopNodeRuntime {
            val noBackupDir = File(clientDataDir, "no-backup").apply { mkdirs() }
            val cacheDir = File(clientDataDir, "cache").apply { mkdirs() }
            val nodeStore = DesktopServerNodeStore(noBackupDir)
            val normalizedLoopback = loopbackProfile.copy(id = LOCAL_NODE_ID, name = loopbackProfile.name.ifBlank { "本机 Server" })
            val router = BackendRouter(
                localBackendLazy = lazy { error("SERVER 模式下桌面客户端不打开本地内核库") },
                nodeStore = nodeStore,
                cacheRoot = cacheDir,
                httpClientProvider = { httpClient },
                loopbackServerProfileProvider = { normalizedLoopback },
            )
            router.primeLoopbackServer(normalizedLoopback)
            router.connectLoopbackServer(normalizedLoopback).getOrThrow()
            return DesktopNodeRuntime(
                platform = platform,
                mode = NodeRuntimeMode.SERVER,
                router = router,
                nodeStore = nodeStore,
                koinApp = null,
                dataStoreScope = null,
            )
        }

        private fun buildLocalHandleFromKoin(koin: Koin): BackendHandle = BackendHandle(
            nodeId = LOCAL_NODE_ID,
            isRemote = false,
            providers = koin.get<ProviderRepositoryImpl>(),
            models = koin.get<ModelRepositoryImpl>(),
            assistants = koin.get<AssistantRepositoryImpl>(),
            sessions = koin.get<SessionRepositoryImpl>(),
            messages = koin.get<MessageRepositoryImpl>(),
            config = koin.get<ConfigRepositoryImpl>(),
            selection = koin.get<SelectionStoreImpl>(),
            sessionFork = koin.get<SessionForker>(),
            sessionSend = koin.get<RuntimeSessionSend>(),
            sessionLifecycle = koin.get<SessionLifecycle>(),
            agentCommands = koin.get<RuntimeAgentCommands>(),
            agentQueries = koin.get<RuntimeAgentQueries>(),
            agentInteractions = koin.get<RuntimeInteractions>(),
            agentPresentation = koin.get<RuntimePresentation>(),
            timelineUpdates = koin.get<RuntimeTimeline>(),
            sessionPermissions = koin.get<SessionPermissions>(),
            todos = koin.get<SessionTodoSource>(),
            workEnvs = koin.get<WorkEnvRepositoryImpl>(),
            workEnvFiles = koin.get<WorkEnvFileRepositoryImpl>(),
            knowledgeBases = koin.get<KnowledgeBaseRepository>(),
            knowledgeIndex = koin.get<KnowledgeIndexRepository>(),
            memory = koin.get<MemoryRepository>(),
            presets = koin.get<PresetRepositoryImpl>(),
            worldBooks = koin.get<WorldBookRepositoryImpl>(),
            regexes = koin.get<RegexRepositoryImpl>(),
            regexGroups = koin.get<RegexGroupRepositoryImpl>(),
            skills = koin.get<SkillRepositoryImpl>(),
            mcpServers = koin.get<McpServerRepositoryImpl>(),
            flows = koin.get<FlowRepositoryImpl>(),
            flowExecutions = koin.get<FlowExecutionRepositoryImpl>(),
            automations = koin.get<AutomationRepositoryImpl>(),
            manualAutomation = koin.get<AutomationOrchestrator>(),
            automationResultNotices = koin.get<AutomationDeliverBus>(),
            media = koin.get<MediaRepository>(),
            usageStats = koin.get<UsageStatsRepositoryImpl>(),
            storageStats = koin.get<StorageStatsRepositoryImpl>(),
            remoteModels = koin.get<RemoteModelRepository>(),
            chatStream = koin.get<ChatStreamRepository>(),
            linuxEnv = koin.get<LinuxEnvRepository>(),
            dataBackup = koin.get<DataBackupRepositoryImpl>(),
            storageCleaner = koin.get<StorageCleanerRepositoryImpl>(),
            attachments = koin.get<AttachmentRepositoryImpl>(),
            nodeFiles = koin.get<NodeFileRepositoryImpl>(),
            toolSettings = koin.get<ToolSettingsRepositoryImpl>(),
            toolDescriptions = koin.get<ToolDescriptionRepositoryImpl>(),
            webSearchSettings = koin.get<WebSearchSettingsRepository>(),
            webSearch = koin.get<WebSearchRepository>(),
            networkLogs = koin.get<NetworkLogRepository>(),
            sessionLogs = koin.get<FileSessionLogSource>(),
            plugins = koin.get<PluginManager>(),
            pluginRuntimeStatus = koin.get<PluginDaemonRunner>(),
            voiceProfiles = koin.get<VoiceProfilesRepository>(),
            asr = koin.get<AsrRepository>(),
            tts = koin.get<TtsRepository>(),
            geminiVoices = koin.get<GeminiVoicesRepository>(),
            advancedImageProfiles = koin.get<AdvancedImageProfileRepository>(),
            videoProfiles = koin.get<VideoProfileRepository>(),
            imageGeneration = koin.get<ImageGenerationRepository>(),
            advancedImageGeneration = koin.get<AdvancedImageGenerationRepository>(),
            comfyDefinitions = koin.get<ComfyDefinitions>(),
            comfyProfileTest = koin.get<ComfyProfileTest>(),
            comfyImageJobs = koin.get<ComfyImageJobs>(),
            videoGeneration = koin.get<VideoGenerationService>(),
            backgroundJobs = koin.get(),
            userProfile = koin.get<SettingsRepository>().asUserProfileRepository(),
            toolCatalog = koin.get(),
            vercelGateway = koin.get(),
            mcpToolRegistry = koin.get(),
            mcpOAuth = koin.get(),
            permissionEnvironments = koin.get(),
            workspaceSources = koin.get(),
        )

        private fun closeDesktopDatabases(koin: Koin) {
            runCatching { koin.get<MioDatabase>().close() }
            runCatching { koin.get<UsageDatabase>().close() }
            runCatching { koin.get<VideoDatabase>().close() }
            runCatching { koin.get<FlowExecutionDatabase>().close() }
            runCatching { koin.get<MemoryDatabase>().close() }
            runCatching { koin.get<KnowledgeDatabase>().close() }
        }
    }
}
