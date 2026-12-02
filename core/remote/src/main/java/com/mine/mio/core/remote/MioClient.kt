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

/**
 * 单总插座契约：本机单进程直连插销（Embedded）与远端 HTTP/JSON+SSE 插销（Remote）实现同一契约，
 * 全部 71 个节点归属端口按 7 个高内聚领域子面暴露；消费面只认 [MioClient]，不感知底层传输。
 */
interface MioClient : AutoCloseable {
    val nodeId: String
    val isRemote: Boolean
    val chat: MioChatPorts
    val agent: MioAgentPorts
    val assets: MioAssetPorts
    val automation: MioAutomationPorts
    val tools: MioToolPorts
    val media: MioMediaPorts
    val system: MioSystemPorts

    override fun close() = Unit
}

data class MioChatPorts(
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
)

data class MioAgentPorts(
    val commands: AgentCommands,
    val queries: AgentQueries,
    val interactions: AgentInteractions,
    val presentation: AgentPresentation,
    val timelineUpdates: RuntimeTimelineUpdates,
    val permissions: SessionPermissions,
    val todos: SessionTodoSource,
    val sessionLogs: SessionLogSource,
    val backgroundJobs: BackgroundJobCenter,
)

data class MioAssetPorts(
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
    val attachments: AttachmentRepository,
    val nodeFiles: NodeFileRepository,
)

data class MioAutomationPorts(
    val flows: FlowRepository,
    val flowExecutions: FlowExecutionRepository,
    val automations: AutomationRepository,
    val manualAutomation: ManualAutomation,
    val resultNotices: AutomationResultNotices,
)

data class MioToolPorts(
    val mcpServers: McpServerRepository,
    val toolSettings: ToolSettingsRepository,
    val toolDescriptions: ToolDescriptionRepository,
    val webSearchSettings: WebSearchSettingsRepository,
    val webSearch: WebSearchRepository,
    val toolCatalog: ToolCatalog,
    val vercelGateway: VercelGateway,
    val mcpToolRegistry: McpToolRegistry,
    val mcpOAuth: McpOAuthCoordinator,
    val permissionEnvironments: PermissionEnvironmentSource,
    val workspaceSources: WorkspaceSourcesInspector,
    val plugins: PluginStore,
    val pluginRuntimeStatus: PluginRuntimeStatusProvider,
    val linuxEnv: LinuxEnvRepository,
)

data class MioMediaPorts(
    val library: MediaRepository,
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
)

data class MioSystemPorts(
    val userProfile: UserProfileRepository,
    val usageStats: UsageStatsRepository,
    val storageStats: StorageStatsRepository,
    val remoteModels: RemoteModelRepository,
    val chatStream: ChatStreamRepository,
    val dataBackup: DataBackupRepository,
    val storageCleaner: StorageCleanerRepository,
    val networkLogs: NetworkLogRepository,
)

/**
 * 静态插销实现：用于本机直连节点（`isRemote = false`）或远端 HTTP/SSE 节点（`isRemote = true`）。
 */
data class DirectMioClient(
    override val nodeId: String,
    override val isRemote: Boolean,
    override val chat: MioChatPorts,
    override val agent: MioAgentPorts,
    override val assets: MioAssetPorts,
    override val automation: MioAutomationPorts,
    override val tools: MioToolPorts,
    override val media: MioMediaPorts,
    override val system: MioSystemPorts,
    private val onClose: () -> Unit = {},
) : MioClient {
    override fun close() = onClose()
}
