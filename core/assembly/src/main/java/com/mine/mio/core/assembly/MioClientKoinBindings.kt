package com.mine.mio.core.assembly

import com.mine.mio.core.domain.api.MioAgentPorts
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.api.MioAssetPorts
import com.mine.mio.core.domain.api.MioAutomationPorts
import com.mine.mio.core.domain.api.MioChatPorts
import com.mine.mio.core.domain.api.MioDomainToolPorts
import com.mine.mio.core.domain.api.MioMediaPorts
import com.mine.mio.core.domain.api.MioSystemPorts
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
import com.mine.mio.core.domain.repository.WorkspaceRepository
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
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.domain.workspace.WorkspaceSourcesInspector
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.MioClient
import com.mine.mio.core.remote.SwitchableWorkspaceRebinder
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.named
import org.koin.dsl.module

/**
 * 将 `BackendRouter.socket` 单总插座投影为全部窄领域接口的 Koin 绑定：
 * - 新消费面可直接注入唯一 [MioClient]；
 * - 现有 27 个 feature 模块的 ViewModel 零改动继续按窄接口注入，全部自动汇入同一单总插座。
 */
fun mioClientPortBindingsModule(
    localQualifier: Qualifier = named("local_backend"),
): Module = module {
    // 最高级对外总出口与 7 大领域子门面（所有 feature/* 新消费入口统一走 MioApi）
    single<MioClient> { get<BackendRouter>().socket }
    single<MioApi> { get<BackendRouter>().socket }
    single<MioChatPorts> { get<BackendRouter>().socket.chat }
    single<MioAgentPorts> { get<BackendRouter>().socket.agent }
    single<MioAssetPorts> { get<BackendRouter>().socket.assets }
    single<MioAutomationPorts> { get<BackendRouter>().socket.automation }
    single<MioDomainToolPorts> { get<BackendRouter>().socket.tools }
    single<MioMediaPorts> { get<BackendRouter>().socket.media }
    single<MioSystemPorts> { get<BackendRouter>().socket.system }

    // chat
    single<ProviderRepository> { get<BackendRouter>().socket.chat.providers }
    single<ModelRepository> { get<BackendRouter>().socket.chat.models }
    single<AssistantRepository> { get<BackendRouter>().socket.chat.assistants }
    single<SessionRepository> { get<BackendRouter>().socket.chat.sessions }
    single<MessageRepository> { get<BackendRouter>().socket.chat.messages }
    single<ConfigRepository> { get<BackendRouter>().socket.chat.config }
    single<SelectionStore> { get<BackendRouter>().socket.chat.selection }
    single<SessionForkRepository> { get<BackendRouter>().socket.chat.sessionFork }
    single<SessionSendCommands> { get<BackendRouter>().socket.chat.sessionSend }
    single<SessionLifecycleCommands> { get<BackendRouter>().socket.chat.sessionLifecycle }

    // agent
    single<AgentCommands> { get<BackendRouter>().socket.agent.commands }
    single<AgentQueries> { get<BackendRouter>().socket.agent.queries }
    single<AgentInteractions> { get<BackendRouter>().socket.agent.interactions }
    single<AgentPresentation> { get<BackendRouter>().socket.agent.presentation }
    single<RuntimeTimelineUpdates> { get<BackendRouter>().socket.agent.timelineUpdates }
    single<SessionPermissions> { get<BackendRouter>().socket.agent.permissions }
    single<SessionTodoSource> { get<BackendRouter>().socket.agent.todos }
    single<SessionLogSource> { get<BackendRouter>().socket.agent.sessionLogs }
    single<BackgroundJobCenter> { get<BackendRouter>().socket.agent.backgroundJobs }

    // assets
    single<WorkEnvRepository> { get<BackendRouter>().socket.assets.workEnvs }
    single<WorkspaceRepository> { get<BackendRouter>().socket.assets.workspaces }
    single<WorkEnvFileRepository> { get<BackendRouter>().socket.assets.workEnvFiles }
    single<WorkspaceRebinder> { SwitchableWorkspaceRebinder(get(), get(localQualifier)) }
    single<KnowledgeBaseRepository> { get<BackendRouter>().socket.assets.knowledgeBases }
    single<KnowledgeIndexRepository> { get<BackendRouter>().socket.assets.knowledgeIndex }
    single<MemoryRepository> { get<BackendRouter>().socket.assets.memory }
    single<PresetRepository> { get<BackendRouter>().socket.assets.presets }
    single<RegexRepository> { get<BackendRouter>().socket.assets.regexes }
    single<RegexGroupRepository> { get<BackendRouter>().socket.assets.regexGroups }
    single<SkillRepository> { get<BackendRouter>().socket.assets.skills }
    single<AttachmentRepository> { get<BackendRouter>().socket.assets.attachments }
    single<NodeFileRepository> { get<BackendRouter>().socket.assets.nodeFiles }

    // automation
    single<AutomationRepository> { get<BackendRouter>().socket.automation.automations }
    single<ManualAutomation> { get<BackendRouter>().socket.automation.manualAutomation }
    single<AutomationResultNotices> { get<BackendRouter>().socket.automation.resultNotices }

    // tools
    single<McpServerRepository> { get<BackendRouter>().socket.tools.mcpServers }
    single<ToolSettingsRepository> { get<BackendRouter>().socket.tools.toolSettings }
    single<ToolDescriptionRepository> { get<BackendRouter>().socket.tools.toolDescriptions }
    single<WebSearchSettingsRepository> { get<BackendRouter>().socket.tools.webSearchSettings }
    single<WebSearchRepository> { get<BackendRouter>().socket.tools.webSearch }
    single<ToolCatalog> { get<BackendRouter>().socket.tools.toolCatalog }
    single<VercelGateway> { get<BackendRouter>().socket.tools.vercelGateway }
    single<McpToolRegistry> { get<BackendRouter>().socket.tools.mcpToolRegistry }
    single<McpOAuthCoordinator> { get<BackendRouter>().socket.tools.mcpOAuth }
    single<PermissionEnvironmentSource> { get<BackendRouter>().socket.tools.permissionEnvironments }
    single<WorkspaceSourcesInspector> { get<BackendRouter>().socket.tools.workspaceSources }
    single<PluginStore> { get<BackendRouter>().socket.tools.plugins }
    single<PluginRuntimeStatusProvider> { get<BackendRouter>().socket.tools.pluginRuntimeStatus }
    single<LinuxEnvRepository> { get<BackendRouter>().socket.tools.linuxEnv }

    // media
    single<MediaRepository> { get<BackendRouter>().socket.media.library }
    single<VoiceProfilesRepository> { get<BackendRouter>().socket.media.voiceProfiles }
    single<AsrRepository> { get<BackendRouter>().socket.media.asr }
    single<TtsRepository> { get<BackendRouter>().socket.media.tts }
    single<GeminiVoicesRepository> { get<BackendRouter>().socket.media.geminiVoices }
    single<AdvancedImageProfileRepository> { get<BackendRouter>().socket.media.advancedImageProfiles }
    single<VideoProfileRepository> { get<BackendRouter>().socket.media.videoProfiles }
    single<ImageGenerationRepository> { get<BackendRouter>().socket.media.imageGeneration }
    single<AdvancedImageGenerationRepository> { get<BackendRouter>().socket.media.advancedImageGeneration }
    single<ComfyDefinitions> { get<BackendRouter>().socket.media.comfyDefinitions }
    single<ComfyProfileTest> { get<BackendRouter>().socket.media.comfyProfileTest }
    single<ComfyImageJobs> { get<BackendRouter>().socket.media.comfyImageJobs }
    single<VideoGenerationService> { get<BackendRouter>().socket.media.videoGeneration }

    // system
    single<UserProfileRepository> { get<BackendRouter>().socket.system.userProfile }
    single<UsageStatsRepository> { get<BackendRouter>().socket.system.usageStats }
    single<StorageStatsRepository> { get<BackendRouter>().socket.system.storageStats }
    single<RemoteModelRepository> { get<BackendRouter>().socket.system.remoteModels }
    single<ChatStreamRepository> { get<BackendRouter>().socket.system.chatStream }
    single<DataBackupRepository> { get<BackendRouter>().socket.system.dataBackup }
    single<StorageCleanerRepository> { get<BackendRouter>().socket.system.storageCleaner }
    single<NetworkLogRepository> { get<BackendRouter>().socket.system.networkLogs }
}
