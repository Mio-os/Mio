package com.mine.mio.core.remote

import com.mine.mio.core.domain.remote.NodeStorageLayout
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.Workspace
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient

/**
 * 远端 HTTP/JSON + SSE 插销构建器（从 `BackendRouter` 抽离，保持路由状态机精简）。
 */
internal object RemoteMioClientFactory {

    suspend fun createAndPrewarm(
        profile: ServerNodeProfile,
        cacheRoot: File,
        httpClient: OkHttpClient,
        onCapabilitiesChanged: (suspend () -> Unit)? = null,
    ): MioClient {
        val client = build(
            profile = profile,
            cacheRoot = cacheRoot,
            httpClient = httpClient,
            prewarmNow = true,
            onCapabilitiesChanged = onCapabilitiesChanged,
        )
        try {
            prewarmBlockingCore(client)
        } catch (err: Throwable) {
            try {
                client.close()
            } catch (closeErr: Throwable) {
                MineLog.w(TAG, "预热失败后关闭远端客户端失败 (nodeId=${profile.id})", closeErr)
            }
            throw err
        }
        return client
    }

    suspend fun prewarmBlockingCore(client: MioClient) = coroutineScope {
        launch { (client.chat.models as? RemoteModelRepository)?.prewarm() }
        launch { (client.chat.assistants as? RemoteAssistantRepository)?.prewarm() }
        launch { (client.chat.selection as? RemoteSelectionStore)?.prewarm() }
    }

    fun triggerBackgroundPrewarm(
        client: MioClient,
        capabilities: Set<String>? = null,
    ) {
        val prewarmLinuxContainer =
            capabilities == null || ServerCapabilities.LINUX_CONTAINER in capabilities
        listOfNotNull(
            client.chat.providers.providers,
            client.chat.models.models,
            client.chat.assistants.assistants,
            client.chat.sessions.observeMainSessions(),
            client.chat.config.observeGlobal(),
            client.assets.presets.presets,
            client.assets.regexGroups.groupsWithCount,
            if (prewarmLinuxContainer) client.assets.containers.containers else null,
            client.assets.workspaces.workspaces,
            client.assets.knowledgeBases.knowledgeBases,
            client.automation.automations.tasks,
            client.tools.mcpServers.servers,
            if (prewarmLinuxContainer) (client.assets.containerRuntime as? RemoteContainerRuntimeRepository)?.snapshotFlow else null,
            (client.tools.toolSettings as? RemoteToolSettingsRepository)?.snapshotFlow,
            client.tools.toolDescriptions.overrides,
            client.tools.webSearchSettings.settings,
            (client.media.voiceProfiles as? RemoteVoiceProfilesRepository)?.profilesFlow,
            (client.media.advancedImageProfiles as? RemoteAdvancedImageProfileRepository)?.profilesFlow,
            (client.media.videoProfiles as? RemoteVideoProfileRepository)?.profilesFlow,
            (client.media.comfyImageJobs as? RemoteComfyImageJobs)?.jobsFlow,
            (client.media.videoGeneration as? RemoteVideoGenerationService)?.tasksFlow,
            (client.system.usageStats as? RemoteUsageStatsRepository)?.statsFlow,
            (client.agent.backgroundJobs as? RemoteBackgroundJobCenter)?.jobsFlow,
            (client.agent.presentation as? RemoteAgentPresentation)?.activeAutomationRunsFlow,
            (client.system.userProfile as? RemoteUserProfileRepository)?.profileFlow,
            (client.system.nodeBackground as? RemoteNodeBackgroundRepository)?.backgroundFlow,
            (client.tools.toolCatalog as? RemoteToolCatalog)?.toolsFlow,
            (client.tools.mcpToolRegistry as? RemoteMcpToolRegistry)?.snapshotFlow,
            (client.tools.mcpOAuth as? RemoteMcpOAuthCoordinator)?.stateFlow,
        ).filterIsInstance<RemoteCachedFlow<*>>().forEach { it.prewarm() }
    }

    fun build(
        profile: ServerNodeProfile,
        cacheRoot: File,
        httpClient: OkHttpClient,
        prewarmNow: Boolean,
        autoStartStream: Boolean = true,
        awaitReadyProfile: (suspend () -> ServerNodeProfile)? = null,
        onCapabilitiesChanged: (suspend () -> Unit)? = null,
    ): MioClient {
        val http = RemoteHttpClient(profile, httpClient, awaitReadyProfile = awaitReadyProfile)
        val stream = ServerEventStream(http, autoStart = autoStartStream)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        if (onCapabilitiesChanged != null) {
            scope.launch {
                stream.events
                    .filter { env ->
                        val ev = env.event
                        ev is ServerEvent.Invalidate && ev.scope == InvalidateScopes.CONTAINERS
                    }
                    .collect {
                        try {
                            onCapabilitiesChanged()
                        } catch (c: CancellationException) {
                            throw c
                        } catch (err: Throwable) {
                            MineLog.w(TAG, "刷新远端节点能力回调失败 (nodeId=${profile.id})", err)
                        }
                    }
            }
        }
        val flowRegistry = RemoteFlowRegistry(stream)
        val sessionHub = RemoteSessionHub(http, stream)
        val storageLayout = NodeStorageLayout(cacheRoot, cacheRoot)
        val snapshotStore = if (!profile.isLocal) {
            RemoteNodeSnapshotStore(storageLayout.swrDir(profile.id))
        } else {
            null
        }
        val mediaCache = storageLayout.blobsDir(profile.id, "media")
        val nodeFilesCache = storageLayout.blobsDir(profile.id, "files")
        val containerFilesCache = storageLayout.blobsDir(profile.id, "containers")
        val pluginUiCache = storageLayout.blobsDir(profile.id, "plugin-ui")
        val videoCache = storageLayout.blobsDir(profile.id, "videos")
        val avatarCache = storageLayout.blobsDir(profile.id, "avatars")
        val backgroundsCache = storageLayout.blobsDir(profile.id, "backgrounds")
        val assistantAssetsCache = storageLayout.blobsDir(profile.id, "assistant-assets")

        val remoteMedia = RemoteMediaRepository(http, stream, mediaCache, scope)
        val providers = RemoteProviderRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("providers", ListSerializer(Provider.serializer())),
        )
        val models = RemoteModelRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("models", ListSerializer(ModelInfo.serializer())),
        )
        val assistants = RemoteAssistantRepository(
            http, stream, assistantAssetsCache,
            diskSlot = snapshotStore?.metadataSlot("assistants", ListSerializer(Assistant.serializer())),
        )
        val sessions = RemoteSessionRepository(
            http, stream, flowRegistry,
            mainSessionsDiskSlot = snapshotStore?.metadataSlot("sessions_main", ListSerializer(ChatSession.serializer())),
            snapshotStore = snapshotStore,
        )
        val config = RemoteConfigRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("config_global", SessionConfig.serializer()),
        )
        val selection = RemoteSelectionStore(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("selection", StartupSnapshot.serializer()),
        )
        val containers = RemoteContainerRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("containers", ListSerializer(Container.serializer())),
        )
        val workspaces = RemoteWorkspaceRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("workspaces", ListSerializer(Workspace.serializer())),
        )
        val knowledgeBases = RemoteKnowledgeBaseRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("knowledge_bases", ListSerializer(KnowledgeBase.serializer())),
        )
        val presets = RemotePresetRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("presets", ListSerializer(TavernPreset.serializer())),
        )
        val regexes = RemoteRegexRepository(http, stream, flowRegistry)
        val regexGroups = RemoteRegexGroupRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("regex_groups", ListSerializer(RegexGroup.serializer())),
        )
        val mcpServers = RemoteMcpServerRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("mcp_servers", ListSerializer(McpServer.serializer())),
        )
        val automations = RemoteAutomationRepository(
            http, stream, flowRegistry,
            tasksDiskSlot = snapshotStore?.metadataSlot("automations", ListSerializer(AutomationTask.serializer())),
        )
        val containerRuntime = RemoteContainerRuntimeRepository(http, stream, scope)
        val toolSettings = RemoteToolSettingsRepository(http, stream)
        val toolDescriptions = RemoteToolDescriptionRepository(http, stream)
        val webSearchSettings = RemoteWebSearchSettingsRepository(http, stream)
        val voiceProfiles = RemoteVoiceProfilesRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("voice_profiles", ListSerializer(VoiceProfile.serializer())),
        )
        val advancedImageProfiles = RemoteAdvancedImageProfileRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("image_profiles", ListSerializer(AdvancedImageProfile.serializer())),
        )
        val videoProfiles = RemoteVideoProfileRepository(
            http, stream,
            diskSlot = snapshotStore?.metadataSlot("video_profiles", ListSerializer(VideoProfile.serializer())),
        )
        val comfyImageJobs = RemoteComfyImageJobs(http, stream)
        val usageStats = RemoteUsageStatsRepository(http, stream)
        val backgroundJobs = RemoteBackgroundJobCenter(http, stream, scope)
        val agentPresentation = RemoteAgentPresentation(http, stream, sessionHub, scope)
        val toolCatalog = RemoteToolCatalog(http, stream, scope)
        val mcpToolRegistry = RemoteMcpToolRegistry(http, stream, scope)
        val mcpOAuth = RemoteMcpOAuthCoordinator(http, stream, scope)
        val userProfile = RemoteUserProfileRepository(
            http, stream, avatarCache,
            diskSlot = snapshotStore?.userProfileSlot(),
        )
        val nodeBackground = RemoteNodeBackgroundRepository(
            http, stream, backgroundsCache,
            diskSlot = snapshotStore?.nodeBackgroundSlot(),
        )
        val nodeAuth = RemoteNodeAuthRepository(http)
        val videoGeneration = RemoteVideoGenerationService(http, stream, videoCache)

        val built = DirectMioClient(
            nodeId = profile.id,
            isRemote = true,
            chat = MioChatPorts(
                providers = providers,
                models = models,
                assistants = assistants,
                sessions = sessions,
                messages = RemoteMessageRepository(http, snapshotStore),
                config = config,
                selection = selection,
                sessionFork = RemoteSessionForkRepository(http),
                sessionSend = RemoteSessionSendCommands(http, remoteMedia),
                sessionLifecycle = RemoteSessionLifecycleCommands(http),
            ),
            agent = MioAgentPorts(
                commands = RemoteAgentCommands(http, scope, sessionHub, remoteMedia),
                queries = RemoteAgentQueries(http),
                interactions = RemoteAgentInteractions(http, sessionHub),
                presentation = agentPresentation,
                timelineUpdates = RemoteRuntimeTimelineUpdates(stream, sessionHub, snapshotStore),
                permissions = RemoteSessionPermissions(http, scope, sessionHub),
                todos = RemoteSessionTodoSource(sessionHub),
                sessionLogs = RemoteSessionLogSource(http, stream, flowRegistry),
                backgroundJobs = backgroundJobs,
            ),
            assets = MioAssetPorts(
                containers = containers,
                workspaces = workspaces,
                containerFiles = RemoteContainerFileRepository(http, containerFilesCache),
                hostFs = RemoteHostFsRepository(http),
                containerRuntime = containerRuntime,
                knowledgeBases = knowledgeBases,
                knowledgeIndex = RemoteKnowledgeIndexRepository(http, stream, flowRegistry),
                memory = RemoteMemoryRepository(http, stream, flowRegistry),
                presets = presets,
                regexes = regexes,
                regexGroups = regexGroups,
                skills = RemoteSkillRepository(http),
                attachments = RemoteAttachmentRepository(http),
                nodeFiles = RemoteNodeFileRepository(profile.id, http, nodeFilesCache),
            ),
            automation = MioAutomationPorts(
                automations = automations,
                manualAutomation = RemoteManualAutomation(http),
                resultNotices = RemoteAutomationResultNotices(stream),
            ),
            tools = MioToolPorts(
                mcpServers = mcpServers,
                toolSettings = toolSettings,
                toolDescriptions = toolDescriptions,
                webSearchSettings = webSearchSettings,
                webSearch = RemoteWebSearchRepository(http),
                toolCatalog = toolCatalog,
                mcpToolRegistry = mcpToolRegistry,
                mcpOAuth = mcpOAuth,
                permissionEnvironments = RemotePermissionEnvironmentSource(http, stream, flowRegistry),
                workspaceSources = RemoteWorkspaceSourcesInspector(http),
                plugins = RemotePluginStore(http, stream, pluginUiCache, scope),
                pluginRuntimeStatus = RemotePluginRuntimeStatusProvider(http, stream, scope),
            ),
            media = MioMediaPorts(
                library = remoteMedia,
                voiceProfiles = voiceProfiles,
                asr = RemoteAsrRepository(http),
                tts = RemoteTtsRepository(http),
                geminiVoices = RemoteGeminiVoicesRepository(http),
                advancedImageProfiles = advancedImageProfiles,
                videoProfiles = videoProfiles,
                imageGeneration = RemoteImageGenerationRepository(http),
                advancedImageGeneration = RemoteAdvancedImageGenerationRepository(http),
                comfyDefinitions = RemoteComfyDefinitions(http),
                comfyProfileTest = RemoteComfyProfileTest(http),
                comfyImageJobs = comfyImageJobs,
                videoGeneration = videoGeneration,
            ),
            system = MioSystemPorts(
                userProfile = userProfile,
                nodeBackground = nodeBackground,
                nodeAuth = nodeAuth,
                usageStats = usageStats,
                storageStats = RemoteStorageStatsRepository(http, stream),
                remoteModels = RemoteRemoteModelRepository(http),
                chatStream = RemoteChatStreamRepository(http),
                dataBackup = RemoteDataBackupRepository(http, scope),
                storageCleaner = RemoteStorageCleanerRepository(http),
                networkLogs = RemoteNetworkLogRepository(http, stream, scope),
                flowTelemetry = RemoteFlowTelemetrySource(http),
            ),
            onClose = {
                nodeAuth.clearAdminSession()
                flowRegistry.clear()
                snapshotStore?.close()
                stream.close()
                scope.cancel()
            },
        )
        if (prewarmNow) {
            triggerBackgroundPrewarm(built, profile.lastCapabilities.takeIf { it.isNotEmpty() })
        }
        return built
    }

    private const val TAG = "RemoteMioClientFactory"
}
