package com.mine.mio.core.remote

import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient

/**
 * 远端 HTTP/JSON + SSE 插销构建器（从 `BackendRouter` 抽离，保持路由状态机精简）。
 */
internal object RemoteMioClientFactory {

    suspend fun createAndPrewarm(
        profile: ServerNodeProfile,
        cacheRoot: File,
        httpClient: OkHttpClient,
    ): MioClient {
        val client = build(profile, cacheRoot, httpClient, prewarmNow = true)
        (client.chat.models as? RemoteModelRepository)?.prewarm()
        (client.chat.assistants as? RemoteAssistantRepository)?.prewarm()
        (client.chat.selection as? RemoteSelectionStore)?.prewarm()
        return client
    }

    fun build(
        profile: ServerNodeProfile,
        cacheRoot: File,
        httpClient: OkHttpClient,
        prewarmNow: Boolean,
    ): MioClient {
        val http = RemoteHttpClient(profile, httpClient)
        val stream = ServerEventStream(http)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sessionHub = RemoteSessionHub(http, stream)
        val safeNodeDir = profile.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val mediaCache = File(cacheRoot, "remote-media/$safeNodeDir")
        val nodeFilesCache = File(cacheRoot, "remote-files/$safeNodeDir")
        val workEnvFilesCache = File(cacheRoot, "remote-workenv/$safeNodeDir")
        val pluginUiCache = File(cacheRoot, "remote-plugin-ui/$safeNodeDir")
        val videoCache = File(cacheRoot, "remote-videos/$safeNodeDir")
        val avatarCache = File(cacheRoot, "remote-avatars/$safeNodeDir")
        val assistantAssetsCache = File(cacheRoot, "remote-assistant-assets/$safeNodeDir")

        val remoteMedia = RemoteMediaRepository(http, stream, mediaCache)
        val providers = RemoteProviderRepository(http, stream)
        val models = RemoteModelRepository(http, stream)
        val assistants = RemoteAssistantRepository(http, stream, assistantAssetsCache)
        val sessions = RemoteSessionRepository(http, stream)
        val config = RemoteConfigRepository(http, stream)
        val selection = RemoteSelectionStore(http, stream)
        val workEnvs = RemoteWorkEnvRepository(http, stream)
        val knowledgeBases = RemoteKnowledgeBaseRepository(http, stream)
        val presets = RemotePresetRepository(http, stream)
        val worldBooks = RemoteWorldBookRepository(http, stream)
        val regexes = RemoteRegexRepository(http, stream)
        val regexGroups = RemoteRegexGroupRepository(http, stream)
        val mcpServers = RemoteMcpServerRepository(http, stream)
        val flows = RemoteFlowRepository(http, stream)
        val automations = RemoteAutomationRepository(http, stream)
        val linuxEnv = RemoteLinuxEnvRepository(http, stream, scope)
        val toolSettings = RemoteToolSettingsRepository(http, stream)
        val toolDescriptions = RemoteToolDescriptionRepository(http, stream)
        val webSearchSettings = RemoteWebSearchSettingsRepository(http, stream)
        val voiceProfiles = RemoteVoiceProfilesRepository(http, stream)
        val advancedImageProfiles = RemoteAdvancedImageProfileRepository(http, stream)
        val videoProfiles = RemoteVideoProfileRepository(http, stream)
        val comfyImageJobs = RemoteComfyImageJobs(http, stream)
        val usageStats = RemoteUsageStatsRepository(http, stream)
        val backgroundJobs = RemoteBackgroundJobCenter(http, stream, scope)
        val agentPresentation = RemoteAgentPresentation(http, stream, sessionHub, scope)
        val toolCatalog = RemoteToolCatalog(http, stream, scope)
        val mcpToolRegistry = RemoteMcpToolRegistry(http, stream, scope)
        val mcpOAuth = RemoteMcpOAuthCoordinator(http, stream, scope)
        val userProfile = RemoteUserProfileRepository(http, stream, avatarCache)
        val videoGeneration = RemoteVideoGenerationService(http, stream, videoCache)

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

        return DirectMioClient(
            nodeId = profile.id,
            isRemote = true,
            chat = MioChatPorts(
                providers = providers,
                models = models,
                assistants = assistants,
                sessions = sessions,
                messages = RemoteMessageRepository(http),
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
                timelineUpdates = RemoteRuntimeTimelineUpdates(stream, sessionHub),
                permissions = RemoteSessionPermissions(http, scope, sessionHub),
                todos = RemoteSessionTodoSource(sessionHub),
                sessionLogs = RemoteSessionLogSource(http, stream),
                backgroundJobs = backgroundJobs,
            ),
            assets = MioAssetPorts(
                workEnvs = workEnvs,
                workEnvFiles = RemoteWorkEnvFileRepository(http, workEnvFilesCache),
                knowledgeBases = knowledgeBases,
                knowledgeIndex = RemoteKnowledgeIndexRepository(http, stream),
                memory = RemoteMemoryRepository(http, stream),
                presets = presets,
                worldBooks = worldBooks,
                regexes = regexes,
                regexGroups = regexGroups,
                skills = RemoteSkillRepository(http),
                attachments = RemoteAttachmentRepository(http),
                nodeFiles = RemoteNodeFileRepository(profile.id, http, nodeFilesCache),
            ),
            automation = MioAutomationPorts(
                flows = flows,
                flowExecutions = RemoteFlowExecutionRepository(http, stream),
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
                vercelGateway = RemoteVercelGateway(http),
                mcpToolRegistry = mcpToolRegistry,
                mcpOAuth = mcpOAuth,
                permissionEnvironments = RemotePermissionEnvironmentSource(http, stream),
                workspaceSources = RemoteWorkspaceSourcesInspector(http),
                plugins = RemotePluginStore(http, stream, pluginUiCache, scope),
                pluginRuntimeStatus = RemotePluginRuntimeStatusProvider(http, stream, scope),
                linuxEnv = linuxEnv,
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
                usageStats = usageStats,
                storageStats = RemoteStorageStatsRepository(http, stream),
                remoteModels = RemoteRemoteModelRepository(http),
                chatStream = RemoteChatStreamRepository(http),
                dataBackup = RemoteDataBackupRepository(http, scope),
                storageCleaner = RemoteStorageCleanerRepository(http),
                networkLogs = RemoteNetworkLogRepository(http, stream, scope),
            ),
            onClose = {
                stream.close()
                scope.cancel()
            },
        )
    }
}
