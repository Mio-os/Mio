package com.mine.mio.core.remote

import com.mine.mio.core.domain.automation.AutomationResultNotices
import com.mine.mio.core.domain.automation.ManualAutomation
import com.mine.mio.core.domain.generation.ComfyDefinitions
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.ComfyProfileTest
import com.mine.mio.core.domain.generation.VideoGenerationService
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
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerInfoResponse
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

data class BackendHandle(
    val nodeId: String,
    val isRemote: Boolean,
    val providers: ProviderRepository,
    val models: ModelRepository,
    val assistants: AssistantRepository,
    val sessions: SessionRepository,
    val messages: MessageRepository,
    val config: ConfigRepository,
    val selection: SelectionStore,
    val sessionFork: SessionForkRepository,
    val sessionSend: SessionSendCommands,
    val sessionLifecycle: SessionLifecycleCommands,
    val agentCommands: AgentCommands,
    val agentQueries: AgentQueries,
    val agentInteractions: AgentInteractions,
    val agentPresentation: AgentPresentation,
    val timelineUpdates: RuntimeTimelineUpdates,
    val sessionPermissions: SessionPermissions,
    val todos: SessionTodoSource,
    val workEnvs: WorkEnvRepository,
    val workEnvFiles: WorkEnvFileRepository,
    val knowledgeBases: KnowledgeBaseRepository,
    val knowledgeIndex: KnowledgeIndexRepository,
    val memory: MemoryRepository,
    val presets: PresetRepository,
    val worldBooks: WorldBookRepository,
    val regexes: RegexRepository,
    val regexGroups: RegexGroupRepository,
    val skills: SkillRepository,
    val mcpServers: McpServerRepository,
    val flows: FlowRepository,
    val flowExecutions: FlowExecutionRepository,
    val automations: AutomationRepository,
    val manualAutomation: ManualAutomation,
    val automationResultNotices: AutomationResultNotices,
    val media: MediaRepository,
    val usageStats: UsageStatsRepository,
    val storageStats: StorageStatsRepository,
    val remoteModels: RemoteModelRepository,
    val chatStream: ChatStreamRepository,
    val linuxEnv: LinuxEnvRepository,
    val dataBackup: DataBackupRepository,
    val storageCleaner: StorageCleanerRepository,
    val attachments: AttachmentRepository,
    val nodeFiles: NodeFileRepository,
    val toolSettings: ToolSettingsRepository,
    val toolDescriptions: ToolDescriptionRepository,
    val webSearchSettings: WebSearchSettingsRepository,
    val webSearch: WebSearchRepository,
    val networkLogs: NetworkLogRepository,
    val sessionLogs: SessionLogSource,
    val plugins: PluginStore,
    val pluginRuntimeStatus: PluginRuntimeStatusProvider,
    val voiceProfiles: VoiceProfilesRepository,
    val asr: AsrRepository,
    val tts: TtsRepository,
    val geminiVoices: GeminiVoicesRepository,
    val advancedImageProfiles: AdvancedImageProfileRepository,
    val videoProfiles: VideoProfileRepository,
    val imageGeneration: ImageGenerationRepository,
    val advancedImageGeneration: AdvancedImageGenerationRepository,
    val comfyDefinitions: ComfyDefinitions,
    val comfyProfileTest: ComfyProfileTest,
    val comfyImageJobs: ComfyImageJobs,
    val videoGeneration: VideoGenerationService,
    val backgroundJobs: BackgroundJobCenter = NoopBackgroundJobCenter,
    val userProfile: UserProfileRepository = NoopUserProfileRepository,
    val toolCatalog: ToolCatalog = NoopToolCatalog,
    val vercelGateway: VercelGateway = NoopVercelGateway,
    val mcpToolRegistry: McpToolRegistry = NoopMcpToolRegistry,
    val mcpOAuth: McpOAuthCoordinator = McpOAuthCoordinator.Noop,
    val permissionEnvironments: PermissionEnvironmentSource = NoopPermissionEnvironmentSource,
    val workspaceSources: WorkspaceSourcesInspector = NoopWorkspaceSourcesInspector,
    val onClose: () -> Unit = {},
) : AutoCloseable {
    override fun close() = onClose()
}

interface ServerNodeStore {
    val nodes: StateFlow<List<ServerNodeProfile>>
    val activeNodeId: StateFlow<String>
    suspend fun upsert(profile: ServerNodeProfile)
    suspend fun delete(id: String)
    suspend fun setActiveNodeId(id: String)
}

class InMemoryServerNodeStore(
    initialNodes: List<ServerNodeProfile> = emptyList(),
) : ServerNodeStore {
    private val _nodes = MutableStateFlow(initialNodes)
    override val nodes: StateFlow<List<ServerNodeProfile>> = _nodes.asStateFlow()

    private val _activeNodeId = MutableStateFlow(LOCAL_NODE_ID)
    override val activeNodeId: StateFlow<String> = _activeNodeId.asStateFlow()

    override suspend fun upsert(profile: ServerNodeProfile) {
        if (profile.isLocal) return
        val cur = _nodes.value.toMutableList()
        val idx = cur.indexOfFirst { it.id == profile.id }
        if (idx >= 0) cur[idx] = profile else cur += profile
        _nodes.value = cur
    }

    override suspend fun delete(id: String) {
        if (id == LOCAL_NODE_ID) return
        _nodes.value = _nodes.value.filterNot { it.id == id }
        if (_activeNodeId.value == id) _activeNodeId.value = LOCAL_NODE_ID
    }

    override suspend fun setActiveNodeId(id: String) {
        _activeNodeId.value = id.ifBlank { LOCAL_NODE_ID }
    }
}

enum class BackendStatus { LOCAL, CONNECTING, CONNECTED, ERROR }

data class ActiveBackendState(
    val profile: ServerNodeProfile = LOCAL_NODE_PROFILE,
    val status: BackendStatus = BackendStatus.LOCAL,
    val remoteInfo: ServerInfoResponse? = null,
    val errorMessage: String? = null,
) {
    val isRemote: Boolean get() = !profile.isLocal && status == BackendStatus.CONNECTED
}

val LOCAL_NODE_PROFILE = ServerNodeProfile(id = LOCAL_NODE_ID, name = "本机", baseUrl = "")

class BackendRouter(
    private val localBackendLazy: Lazy<BackendHandle>,
    val nodeStore: ServerNodeStore,
    private val cacheRoot: File,
    private val httpClientProvider: () -> OkHttpClient = { RemoteHttpClient.defaultClient() },
    private val onBackendSwitched: suspend (ActiveBackendState) -> Unit = {},
    private val loopbackServerProfileProvider: () -> ServerNodeProfile? = { null },
) {
    constructor(
        localBackend: BackendHandle,
        nodeStore: ServerNodeStore,
        cacheRoot: File,
        httpClientProvider: () -> OkHttpClient = { RemoteHttpClient.defaultClient() },
        onBackendSwitched: suspend (ActiveBackendState) -> Unit = {},
    ) : this(lazyOf(localBackend), nodeStore, cacheRoot, httpClientProvider, onBackendSwitched)

    val localBackend: BackendHandle get() = localBackendLazy.value

    private val switchMutex = Mutex()
    private val _activeRemote = MutableStateFlow<BackendHandle?>(null)
    val activeBackend: Flow<BackendHandle> = _activeRemote.map { it ?: localBackend }

    private val _state = MutableStateFlow(ActiveBackendState())
    val state: StateFlow<ActiveBackendState> = _state.asStateFlow()

    val current: BackendHandle get() = _activeRemote.value ?: localBackend

    /**
     * 在独立 Server 模式下同步预挂回环远端句柄（零磁盘/网络阻塞），确保 UI 首帧前绝不触碰 `localBackendLazy`。
     */
    fun primeLoopbackServer(profile: ServerNodeProfile) {
        val loopback = profile.copy(id = LOCAL_NODE_ID, name = profile.name.ifBlank { "本机 Server" })
        val previous = _activeRemote.value
        _activeRemote.value = buildRemoteBackendHandle(loopback, prewarmNow = false)
        _state.value = ActiveBackendState(profile = loopback, status = BackendStatus.CONNECTING)
        if (previous != null) runCatching { previous.close() }
    }

    suspend fun connectLoopbackServer(profile: ServerNodeProfile): Result<ActiveBackendState> = switchMutex.withLock {
        val loopback = profile.copy(id = LOCAL_NODE_ID, name = profile.name.ifBlank { "本机 Server" })
        val prevState = _state.value
        _state.value = prevState.copy(profile = loopback, status = BackendStatus.CONNECTING, errorMessage = null)
        val info = probe(loopback).getOrElse { err ->
            _state.value = prevState.copy(profile = loopback, status = BackendStatus.ERROR, errorMessage = err.message ?: "无法连接本机 Server")
            return@withLock Result.failure(err)
        }
        val enriched = loopback.copy(
            lastNodeId = info.nodeId,
            lastOsName = info.osName,
            lastCapabilities = info.capabilities,
        )
        val newRemote = createRemoteBackend(enriched)
        val previous = _activeRemote.value
        _activeRemote.value = newRemote
        val next = ActiveBackendState(
            profile = enriched,
            status = BackendStatus.CONNECTED,
            remoteInfo = info,
            errorMessage = null,
        )
        _state.value = next
        nodeStore.setActiveNodeId(LOCAL_NODE_ID)
        if (previous != null) runCatching { previous.close() }
        runCatching { onBackendSwitched(next) }
        Result.success(next)
    }

    suspend fun probe(profile: ServerNodeProfile): Result<ServerInfoResponse> = runCatching {
        require(profile.normalizedBaseUrl().isNotBlank()) { "服务器地址不能为空" }
        RemoteHttpClient(profile, httpClientProvider()).probeInfo()
    }

    suspend fun switchToLocal(): Result<ActiveBackendState> {
        loopbackServerProfileProvider()?.let { loopback ->
            return connectLoopbackServer(loopback)
        }
        return switchMutex.withLock {
            val previous = _activeRemote.value
            _activeRemote.value = null
            val next = ActiveBackendState(profile = LOCAL_NODE_PROFILE, status = BackendStatus.LOCAL)
            _state.value = next
            nodeStore.setActiveNodeId(LOCAL_NODE_ID)
            if (previous != null) runCatching { previous.close() }
            runCatching { onBackendSwitched(next) }
            Result.success(next)
        }
    }

    suspend fun switchToRemote(profile: ServerNodeProfile): Result<ActiveBackendState> {
        if (profile.isLocal) return switchToLocal()
        return switchMutex.withLock {
            val prevState = _state.value
            _state.value = prevState.copy(status = BackendStatus.CONNECTING, errorMessage = null)
            val probeResult = probe(profile)
            val info = probeResult.getOrElse { err ->
                _state.value = prevState.copy(errorMessage = err.message ?: "无法连接远端服务器")
                return@withLock Result.failure(err)
            }
            val enrichedProfile = profile.copy(
                lastNodeId = info.nodeId,
                lastOsName = info.osName,
                lastCapabilities = info.capabilities,
            )
            val newRemote = createRemoteBackend(enrichedProfile)
            val previous = _activeRemote.value
            _activeRemote.value = newRemote
            val next = ActiveBackendState(
                profile = enrichedProfile,
                status = BackendStatus.CONNECTED,
                remoteInfo = info,
                errorMessage = null,
            )
            _state.value = next
            nodeStore.upsert(enrichedProfile)
            nodeStore.setActiveNodeId(enrichedProfile.id)
            if (previous != null) runCatching { previous.close() }
            runCatching { onBackendSwitched(next) }
            Result.success(next)
        }
    }

    private suspend fun createRemoteBackend(profile: ServerNodeProfile): BackendHandle {
        val handle = buildRemoteBackendHandle(profile, prewarmNow = true)
        (handle.models as? com.mine.mio.core.remote.RemoteModelRepository)?.prewarm()
        (handle.assistants as? RemoteAssistantRepository)?.prewarm()
        (handle.selection as? RemoteSelectionStore)?.prewarm()
        return handle
    }

    private fun buildRemoteBackendHandle(
        profile: ServerNodeProfile,
        prewarmNow: Boolean,
    ): BackendHandle {
        val client = RemoteHttpClient(profile, httpClientProvider())
        val stream = ServerEventStream(client)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sessionHub = RemoteSessionHub(client, stream)
        val safeNodeDir = profile.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val mediaCache = File(cacheRoot, "remote-media/$safeNodeDir")
        val nodeFilesCache = File(cacheRoot, "remote-files/$safeNodeDir")
        val workEnvFilesCache = File(cacheRoot, "remote-workenv/$safeNodeDir")
        val pluginUiCache = File(cacheRoot, "remote-plugin-ui/$safeNodeDir")
        val videoCache = File(cacheRoot, "remote-videos/$safeNodeDir")
        val avatarCache = File(cacheRoot, "remote-avatars/$safeNodeDir")
        val assistantAssetsCache = File(cacheRoot, "remote-assistant-assets/$safeNodeDir")
        val remoteMedia = RemoteMediaRepository(client, stream, mediaCache)
        val providers = RemoteProviderRepository(client, stream)
        val models = RemoteModelRepository(client, stream)
        val assistants = RemoteAssistantRepository(client, stream, assistantAssetsCache)
        val sessions = RemoteSessionRepository(client, stream)
        val config = RemoteConfigRepository(client, stream)
        val selection = RemoteSelectionStore(client, stream)
        val workEnvs = RemoteWorkEnvRepository(client, stream)
        val knowledgeBases = RemoteKnowledgeBaseRepository(client, stream)
        val presets = RemotePresetRepository(client, stream)
        val worldBooks = RemoteWorldBookRepository(client, stream)
        val regexes = RemoteRegexRepository(client, stream)
        val regexGroups = RemoteRegexGroupRepository(client, stream)
        val mcpServers = RemoteMcpServerRepository(client, stream)
        val flows = RemoteFlowRepository(client, stream)
        val automations = RemoteAutomationRepository(client, stream)
        val linuxEnv = RemoteLinuxEnvRepository(client, stream, scope)
        val toolSettings = RemoteToolSettingsRepository(client, stream)
        val toolDescriptions = RemoteToolDescriptionRepository(client, stream)
        val webSearchSettings = RemoteWebSearchSettingsRepository(client, stream)
        val voiceProfiles = RemoteVoiceProfilesRepository(client, stream)
        val advancedImageProfiles = RemoteAdvancedImageProfileRepository(client, stream)
        val videoProfiles = RemoteVideoProfileRepository(client, stream)
        val comfyImageJobs = RemoteComfyImageJobs(client, stream)
        val usageStats = RemoteUsageStatsRepository(client, stream)
        val backgroundJobs = RemoteBackgroundJobCenter(client, stream, scope)
        val agentPresentation = RemoteAgentPresentation(client, stream, sessionHub, scope)
        val toolCatalog = RemoteToolCatalog(client, stream, scope)
        val mcpToolRegistry = RemoteMcpToolRegistry(client, stream, scope)
        val mcpOAuth = RemoteMcpOAuthCoordinator(client, stream, scope)
        val userProfile = RemoteUserProfileRepository(client, stream, avatarCache)
        val videoGeneration = RemoteVideoGenerationService(client, stream, videoCache)
        if (prewarmNow) {
            // 后台异步预热高频列表与全局配置：用户随后进页直接 0ms 命中热缓存，消除网络延迟闪烁
            listOf(
                providers.providers,
                models.models,
                assistants.assistants,
                sessions.observeMainSessions(),
                config.observeGlobal(),
                presets.presets,
                worldBooks.globalWorldBooks,
                regexGroups.groupsWithCount,
                workEnvs.workEnvs,
                knowledgeBases.knowledgeBases,
                flows.flows,
                automations.tasks,
                mcpServers.servers,
                linuxEnv.snapshotFlow,
                toolSettings.snapshotFlow,
                toolDescriptions.overrides,
                webSearchSettings.settings,
                voiceProfiles.profilesFlow,
                advancedImageProfiles.profilesFlow,
                videoProfiles.profilesFlow,
                comfyImageJobs.jobsFlow,
                videoGeneration.tasksFlow,
                usageStats.statsFlow,
                backgroundJobs.jobsFlow,
                agentPresentation.activeAutomationRunsFlow,
                userProfile.profileFlow,
                toolCatalog.toolsFlow,
                mcpToolRegistry.snapshotFlow,
                mcpOAuth.stateFlow,
            ).filterIsInstance<RemoteCachedFlow<*>>().forEach { it.prewarm() }
        }
        return BackendHandle(
            nodeId = profile.id,
            isRemote = true,
            providers = providers,
            models = models,
            assistants = assistants,
            sessions = sessions,
            messages = RemoteMessageRepository(client),
            config = config,
            selection = selection,
            sessionFork = RemoteSessionForkRepository(client),
            sessionSend = RemoteSessionSendCommands(client, remoteMedia),
            sessionLifecycle = RemoteSessionLifecycleCommands(client),
            agentCommands = RemoteAgentCommands(client, scope, sessionHub, remoteMedia),
            agentQueries = RemoteAgentQueries(client),
            agentInteractions = RemoteAgentInteractions(client, sessionHub),
            agentPresentation = agentPresentation,
            timelineUpdates = RemoteRuntimeTimelineUpdates(stream, sessionHub),
            sessionPermissions = RemoteSessionPermissions(client, scope, sessionHub),
            todos = RemoteSessionTodoSource(sessionHub),
            workEnvs = workEnvs,
            workEnvFiles = RemoteWorkEnvFileRepository(client, workEnvFilesCache),
            knowledgeBases = knowledgeBases,
            knowledgeIndex = RemoteKnowledgeIndexRepository(client, stream),
            memory = RemoteMemoryRepository(client, stream),
            presets = presets,
            worldBooks = worldBooks,
            regexes = regexes,
            regexGroups = regexGroups,
            skills = RemoteSkillRepository(client),
            mcpServers = mcpServers,
            flows = flows,
            flowExecutions = RemoteFlowExecutionRepository(client, stream),
            automations = automations,
            manualAutomation = RemoteManualAutomation(client),
            automationResultNotices = RemoteAutomationResultNotices(stream),
            media = remoteMedia,
            usageStats = usageStats,
            storageStats = RemoteStorageStatsRepository(client, stream),
            remoteModels = RemoteRemoteModelRepository(client),
            chatStream = RemoteChatStreamRepository(client),
            linuxEnv = linuxEnv,
            dataBackup = RemoteDataBackupRepository(client, scope),
            storageCleaner = RemoteStorageCleanerRepository(client),
            attachments = RemoteAttachmentRepository(client),
            nodeFiles = RemoteNodeFileRepository(profile.id, client, nodeFilesCache),
            toolSettings = toolSettings,
            toolDescriptions = toolDescriptions,
            webSearchSettings = webSearchSettings,
            webSearch = RemoteWebSearchRepository(client),
            networkLogs = RemoteNetworkLogRepository(client, stream, scope),
            sessionLogs = RemoteSessionLogSource(client, stream),
            plugins = RemotePluginStore(client, stream, pluginUiCache, scope),
            pluginRuntimeStatus = RemotePluginRuntimeStatusProvider(client, stream, scope),
            voiceProfiles = voiceProfiles,
            asr = RemoteAsrRepository(client),
            tts = RemoteTtsRepository(client),
            geminiVoices = RemoteGeminiVoicesRepository(client),
            advancedImageProfiles = advancedImageProfiles,
            videoProfiles = videoProfiles,
            imageGeneration = RemoteImageGenerationRepository(client),
            advancedImageGeneration = RemoteAdvancedImageGenerationRepository(client),
            comfyDefinitions = RemoteComfyDefinitions(client),
            comfyProfileTest = RemoteComfyProfileTest(client),
            comfyImageJobs = comfyImageJobs,
            videoGeneration = videoGeneration,
            backgroundJobs = backgroundJobs,
            userProfile = userProfile,
            toolCatalog = toolCatalog,
            vercelGateway = RemoteVercelGateway(client),
            mcpToolRegistry = mcpToolRegistry,
            mcpOAuth = mcpOAuth,
            permissionEnvironments = RemotePermissionEnvironmentSource(client, stream),
            workspaceSources = RemoteWorkspaceSourcesInspector(client),
            onClose = {
                stream.close()
                scope.cancel()
            },
        )
    }
}
