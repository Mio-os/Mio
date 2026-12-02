package com.mine.mio.di

import com.mine.mio.core.automation.engine.AutomationDeliverBus
import com.mine.mio.core.automation.engine.AutomationOrchestrator
import com.mine.mio.core.backup.DataBackupRepositoryImpl
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.automation.AutomationResultNotices
import com.mine.mio.core.domain.automation.ManualAutomation
import com.mine.mio.core.domain.generation.ComfyDefinitions
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.ComfyProfileTest
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.remote.LocalNodeServerController
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.AsrRepository
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.domain.repository.FlowExecutionRepository
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.GeminiVoicesRepository
import com.mine.mio.core.domain.repository.ImageGenerationRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.NetworkLogRepository
import com.mine.mio.core.domain.repository.NodeFileRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.RemoteModelRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionForkRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.repository.TtsRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.repository.WebSearchRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.domain.repository.asUserProfileRepository
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.domain.session.SessionLifecycleCommands
import com.mine.mio.core.domain.session.SessionLogSource
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.SessionTodoSource
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.VercelGateway
import com.mine.mio.core.domain.workspace.WorkspaceSourcesInspector
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.remote.BackendHandle
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.ServerNodeStore
import com.mine.mio.core.remote.SwitchableAgentCommands
import com.mine.mio.core.remote.SwitchableAgentInteractions
import com.mine.mio.core.remote.SwitchableAgentPresentation
import com.mine.mio.core.remote.SwitchableAgentQueries
import com.mine.mio.core.remote.SwitchableAdvancedImageGenerationRepository
import com.mine.mio.core.remote.SwitchableAdvancedImageProfileRepository
import com.mine.mio.core.remote.SwitchableAsrRepository
import com.mine.mio.core.remote.SwitchableAssistantRepository
import com.mine.mio.core.remote.SwitchableAttachmentRepository
import com.mine.mio.core.remote.SwitchableAutomationRepository
import com.mine.mio.core.remote.SwitchableAutomationResultNotices
import com.mine.mio.core.remote.SwitchableBackgroundJobCenter
import com.mine.mio.core.remote.SwitchableManualAutomation
import com.mine.mio.core.remote.SwitchableMcpOAuthCoordinator
import com.mine.mio.core.remote.SwitchableMcpToolRegistry
import com.mine.mio.core.remote.SwitchablePermissionEnvironmentSource
import com.mine.mio.core.remote.SwitchableSettingsRepository
import com.mine.mio.core.remote.SwitchableToolCatalog
import com.mine.mio.core.remote.SwitchableUserProfileRepository
import com.mine.mio.core.remote.SwitchableVercelGateway
import com.mine.mio.core.remote.SwitchableWorkspaceSourcesInspector
import com.mine.mio.core.remote.SwitchableChatStreamRepository
import com.mine.mio.core.remote.SwitchableComfyDefinitions
import com.mine.mio.core.remote.SwitchableComfyImageJobs
import com.mine.mio.core.remote.SwitchableComfyProfileTest
import com.mine.mio.core.remote.SwitchableConfigRepository
import com.mine.mio.core.remote.SwitchableDataBackupRepository
import com.mine.mio.core.remote.SwitchableFlowExecutionRepository
import com.mine.mio.core.remote.SwitchableFlowRepository
import com.mine.mio.core.remote.SwitchableGeminiVoicesRepository
import com.mine.mio.core.remote.SwitchableImageGenerationRepository
import com.mine.mio.core.remote.SwitchableKnowledgeBaseRepository
import com.mine.mio.core.remote.SwitchableKnowledgeIndexRepository
import com.mine.mio.core.remote.SwitchableLinuxEnvRepository
import com.mine.mio.core.remote.SwitchableMcpServerRepository
import com.mine.mio.core.remote.SwitchableMediaRepository
import com.mine.mio.core.remote.SwitchableMemoryRepository
import com.mine.mio.core.remote.SwitchableMessageRepository
import com.mine.mio.core.remote.SwitchableModelRepository
import com.mine.mio.core.remote.SwitchableNetworkLogRepository
import com.mine.mio.core.remote.SwitchableNodeFileRepository
import com.mine.mio.core.remote.SwitchablePluginRuntimeStatusProvider
import com.mine.mio.core.remote.SwitchablePluginStore
import com.mine.mio.core.remote.SwitchablePresetRepository
import com.mine.mio.core.remote.SwitchableProviderRepository
import com.mine.mio.core.remote.SwitchableRegexGroupRepository
import com.mine.mio.core.remote.SwitchableRegexRepository
import com.mine.mio.core.remote.SwitchableRemoteModelRepository
import com.mine.mio.core.remote.SwitchableRuntimeTimelineUpdates
import com.mine.mio.core.remote.SwitchableSelectionStore
import com.mine.mio.core.remote.SwitchableSessionForkRepository
import com.mine.mio.core.remote.SwitchableSessionLifecycleCommands
import com.mine.mio.core.remote.SwitchableSessionLogSource
import com.mine.mio.core.remote.SwitchableSessionPermissions
import com.mine.mio.core.remote.SwitchableSessionRepository
import com.mine.mio.core.remote.SwitchableSessionSendCommands
import com.mine.mio.core.remote.SwitchableSessionTodoSource
import com.mine.mio.core.remote.SwitchableSkillRepository
import com.mine.mio.core.remote.SwitchableStorageCleanerRepository
import com.mine.mio.core.remote.SwitchableStorageStatsRepository
import com.mine.mio.core.remote.SwitchableToolDescriptionRepository
import com.mine.mio.core.remote.SwitchableToolSettingsRepository
import com.mine.mio.core.remote.SwitchableTtsRepository
import com.mine.mio.core.remote.SwitchableUsageStatsRepository
import com.mine.mio.core.remote.SwitchableVideoGenerationService
import com.mine.mio.core.remote.SwitchableVideoProfileRepository
import com.mine.mio.core.remote.SwitchableVoiceProfilesRepository
import com.mine.mio.core.remote.SwitchableWebSearchRepository
import com.mine.mio.core.remote.SwitchableWebSearchSettingsRepository
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.remote.SwitchableWorkEnvFileRepository
import com.mine.mio.core.remote.SwitchableWorkEnvRepository
import com.mine.mio.core.remote.SwitchableWorkspaceRebinder
import com.mine.mio.core.remote.SwitchableWorldBookRepository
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
import com.mine.mio.core.runtime.PluginDaemonRunner
import com.mine.mio.core.runtime.RuntimeAgentCommands
import com.mine.mio.core.runtime.RuntimeAgentQueries
import com.mine.mio.core.runtime.RuntimeInteractions
import com.mine.mio.core.runtime.RuntimePresentation
import com.mine.mio.core.runtime.RuntimeSessionSend
import com.mine.mio.core.runtime.RuntimeTimeline
import com.mine.mio.core.runtime.SessionLifecycle
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.session.FileSessionLogSource
import com.mine.mio.core.skill.SkillRepositoryImpl
import com.mine.mio.core.workenv.WorkEnvFileRepositoryImpl
import com.mine.mio.core.workenv.WorkEnvRepositoryImpl
import com.mine.mio.server.LocalNodeServerConfigStore
import com.mine.mio.server.LocalNodeServerControllerImpl
import java.io.File
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

// 双实现同契约热切换装配：须在 appModule + repositoryModule 之后加载，
// 将 58 个节点归属仓库与运行时门面统一路由至 BackendRouter（默认命中本机 LocalBackend，零破坏本机库）。
internal val backendRouterModule = module {
    single<ServerNodeStore> {
        val dir = androidContext().noBackupFilesDir
        EncryptedFileServerNodeStore(File(dir, "server_nodes.json"), get())
    }
    single {
        val ctx = androidContext()
        LocalNodeServerConfigStore(
            configFile = LocalNodeServerConfigStore.configFile(ctx),
            statusFile = LocalNodeServerConfigStore.statusFile(ctx),
            cipher = get(),
        )
    }
    single {
        val koin = getKoin()
        val localHandleLazy = lazy {
            BackendHandle(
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
                sessionPermissions = koin.get<SessionPermissions>(named("local_backend")),
                todos = koin.get<SessionTodoSource>(named("local_backend")),
                workEnvs = koin.get<WorkEnvRepositoryImpl>(),
                workEnvFiles = koin.get<WorkEnvFileRepositoryImpl>(),
                knowledgeBases = koin.get<KnowledgeBaseRepository>(named("local_backend")),
                knowledgeIndex = koin.get<KnowledgeIndexRepository>(named("local_backend")),
                memory = koin.get<MemoryRepository>(named("local_backend")),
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
                media = koin.get<MediaRepository>(named("local_backend")),
                usageStats = koin.get<UsageStatsRepositoryImpl>(),
                storageStats = koin.get<StorageStatsRepositoryImpl>(),
                remoteModels = koin.get<RemoteModelRepository>(named("local_backend")),
                chatStream = koin.get<ChatStreamRepository>(named("local_backend")),
                linuxEnv = koin.get<LinuxEnvRepository>(named("local_backend")),
                dataBackup = koin.get<DataBackupRepositoryImpl>(),
                storageCleaner = koin.get<StorageCleanerRepositoryImpl>(),
                attachments = koin.get<AttachmentRepositoryImpl>(),
                nodeFiles = koin.get<NodeFileRepositoryImpl>(),
                toolSettings = koin.get<ToolSettingsRepositoryImpl>(),
                toolDescriptions = koin.get<ToolDescriptionRepositoryImpl>(),
                webSearchSettings = koin.get<WebSearchSettingsRepository>(named("local_backend")),
                webSearch = koin.get<WebSearchRepository>(named("local_backend")),
                networkLogs = koin.get<NetworkLogRepository>(named("local_backend")),
                sessionLogs = koin.get<FileSessionLogSource>(),
                plugins = koin.get<PluginManager>(),
                pluginRuntimeStatus = koin.get<PluginDaemonRunner>(),
                voiceProfiles = koin.get<VoiceProfilesRepository>(named("local_backend")),
                asr = koin.get<AsrRepository>(named("local_backend")),
                tts = koin.get<TtsRepository>(named("local_backend")),
                geminiVoices = koin.get<GeminiVoicesRepository>(named("local_backend")),
                advancedImageProfiles = koin.get<AdvancedImageProfileRepository>(named("local_backend")),
                videoProfiles = koin.get<VideoProfileRepository>(named("local_backend")),
                imageGeneration = koin.get<ImageGenerationRepository>(named("local_backend")),
                advancedImageGeneration = koin.get<AdvancedImageGenerationRepository>(named("local_backend")),
                comfyDefinitions = koin.get<ComfyDefinitions>(named("local_backend")),
                comfyProfileTest = koin.get<ComfyProfileTest>(named("local_backend")),
                comfyImageJobs = koin.get<ComfyImageJobs>(named("local_backend")),
                videoGeneration = koin.get<VideoGenerationService>(named("local_backend")),
                backgroundJobs = koin.get<BackgroundJobCenter>(named("local_backend")),
                userProfile = koin.get<SettingsRepository>(named("local_backend")).asUserProfileRepository(),
                toolCatalog = koin.get<ToolCatalog>(named("local_backend")),
                vercelGateway = koin.get<VercelGateway>(named("local_backend")),
                mcpToolRegistry = koin.get<McpToolRegistry>(named("local_backend")),
                mcpOAuth = koin.get<McpOAuthCoordinator>(named("local_backend")),
                permissionEnvironments = koin.get<PermissionEnvironmentSource>(named("local_backend")),
                workspaceSources = koin.get<WorkspaceSourcesInspector>(named("local_backend")),
            )
        }
        BackendRouter(
            localBackendLazy = localHandleLazy,
            nodeStore = get(),
            cacheRoot = androidContext().cacheDir,
            httpClientProvider = { koin.get<OkHttpClient>() },
            onBackendSwitched = {
                val active = koin.get<BackendRouter>().current
                val fallbackAssistant = runCatching { active.assistants.assistantsNow().firstOrNull()?.id.orEmpty() }
                    .getOrDefault("")
                koin.get<ChatSelection>().reloadFrom(active.selection.startupSnapshot(), fallbackAssistant)
            },
            loopbackServerProfileProvider = {
                val cfg = koin.get<LocalNodeServerConfigStore>().readOrInit()
                if (cfg.mode.isServer) cfg.toLoopbackProfile() else null
            },
        )
    }
    single<ServerNodesController> { ServerNodesControllerImpl(get()) }
    single {
        val ctx = androidContext()
        LocalNodeServerControllerImpl(ctx, get(), get())
    }
    single<LocalNodeServerController> { get<LocalNodeServerControllerImpl>() }

    single<ProviderRepository> { SwitchableProviderRepository(get()) }
    single<ModelRepository> { SwitchableModelRepository(get()) }
    single<AssistantRepository> { SwitchableAssistantRepository(get()) }
    single<SessionRepository> { SwitchableSessionRepository(get()) }
    single<MessageRepository> { SwitchableMessageRepository(get()) }
    single<ConfigRepository> { SwitchableConfigRepository(get()) }
    single<SelectionStore> { SwitchableSelectionStore(get()) }
    single<SessionForkRepository> { SwitchableSessionForkRepository(get()) }
    single<SessionSendCommands> { SwitchableSessionSendCommands(get()) }
    single<SessionLifecycleCommands> { SwitchableSessionLifecycleCommands(get()) }
    single<AgentCommands> { SwitchableAgentCommands(get()) }
    single<AgentQueries> { SwitchableAgentQueries(get()) }
    single<AgentInteractions> { SwitchableAgentInteractions(get()) }
    single<AgentPresentation> { SwitchableAgentPresentation(get()) }
    single<RuntimeTimelineUpdates> { SwitchableRuntimeTimelineUpdates(get()) }
    single<SessionPermissions> { SwitchableSessionPermissions(get()) }
    single<SessionTodoSource> { SwitchableSessionTodoSource(get()) }
    single<WorkEnvRepository> { SwitchableWorkEnvRepository(get()) }
    single<WorkEnvFileRepository> { SwitchableWorkEnvFileRepository(get()) }
    single<WorkspaceRebinder> { SwitchableWorkspaceRebinder(get(), get(named("local_backend"))) }
    single<KnowledgeBaseRepository> { SwitchableKnowledgeBaseRepository(get()) }
    single<KnowledgeIndexRepository> { SwitchableKnowledgeIndexRepository(get()) }
    single<MemoryRepository> { SwitchableMemoryRepository(get()) }
    single<PresetRepository> { SwitchablePresetRepository(get()) }
    single<WorldBookRepository> { SwitchableWorldBookRepository(get()) }
    single<RegexRepository> { SwitchableRegexRepository(get()) }
    single<RegexGroupRepository> { SwitchableRegexGroupRepository(get()) }
    single<SkillRepository> { SwitchableSkillRepository(get()) }
    single<McpServerRepository> { SwitchableMcpServerRepository(get()) }
    single<FlowRepository> { SwitchableFlowRepository(get()) }
    single<FlowExecutionRepository> { SwitchableFlowExecutionRepository(get()) }
    single<AutomationRepository> { SwitchableAutomationRepository(get()) }
    single<ManualAutomation> { SwitchableManualAutomation(get()) }
    single<AutomationResultNotices> { SwitchableAutomationResultNotices(get()) }
    single<MediaRepository> { SwitchableMediaRepository(get()) }
    single<UsageStatsRepository> { SwitchableUsageStatsRepository(get()) }
    single<StorageStatsRepository> { SwitchableStorageStatsRepository(get()) }
    single<RemoteModelRepository> { SwitchableRemoteModelRepository(get()) }
    single<ChatStreamRepository> { SwitchableChatStreamRepository(get()) }
    single<LinuxEnvRepository> { SwitchableLinuxEnvRepository(get()) }
    single<DataBackupRepository> { SwitchableDataBackupRepository(get()) }
    single<StorageCleanerRepository> { SwitchableStorageCleanerRepository(get()) }
    single<AttachmentRepository> { SwitchableAttachmentRepository(get()) }
    single<NodeFileRepository> { SwitchableNodeFileRepository(get()) }
    single<ToolSettingsRepository> { SwitchableToolSettingsRepository(get()) }
    single<ToolDescriptionRepository> { SwitchableToolDescriptionRepository(get()) }
    single<WebSearchSettingsRepository> { SwitchableWebSearchSettingsRepository(get()) }
    single<WebSearchRepository> { SwitchableWebSearchRepository(get()) }
    single<NetworkLogRepository> { SwitchableNetworkLogRepository(get()) }
    single<SessionLogSource> { SwitchableSessionLogSource(get()) }
    single<PluginStore> { SwitchablePluginStore(get()) }
    single<PluginRuntimeStatusProvider> { SwitchablePluginRuntimeStatusProvider(get()) }
    single<VoiceProfilesRepository> { SwitchableVoiceProfilesRepository(get()) }
    single<AsrRepository> { SwitchableAsrRepository(get()) }
    single<TtsRepository> { SwitchableTtsRepository(get()) }
    single<GeminiVoicesRepository> { SwitchableGeminiVoicesRepository(get()) }
    single<AdvancedImageProfileRepository> { SwitchableAdvancedImageProfileRepository(get()) }
    single<VideoProfileRepository> { SwitchableVideoProfileRepository(get()) }
    single<ImageGenerationRepository> { SwitchableImageGenerationRepository(get()) }
    single<AdvancedImageGenerationRepository> { SwitchableAdvancedImageGenerationRepository(get()) }
    single<ComfyDefinitions> { SwitchableComfyDefinitions(get()) }
    single<ComfyProfileTest> { SwitchableComfyProfileTest(get()) }
    single<ComfyImageJobs> { SwitchableComfyImageJobs(get()) }
    single<VideoGenerationService> { SwitchableVideoGenerationService(get()) }
    single<BackgroundJobCenter> { SwitchableBackgroundJobCenter(get()) }
    single<UserProfileRepository> { SwitchableUserProfileRepository(get()) }
    single<SettingsRepository> { SwitchableSettingsRepository(get(named("local_backend")), get()) }
    single<ToolCatalog> { SwitchableToolCatalog(get()) }
    single<VercelGateway> { SwitchableVercelGateway(get()) }
    single<McpToolRegistry> { SwitchableMcpToolRegistry(get()) }
    single<McpOAuthCoordinator> { SwitchableMcpOAuthCoordinator(get()) }
    single<PermissionEnvironmentSource> { SwitchablePermissionEnvironmentSource(get()) }
    single<WorkspaceSourcesInspector> { SwitchableWorkspaceSourcesInspector(get()) }
}
