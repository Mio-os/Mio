package com.mine.mio.core.server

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
import java.io.File

data class MioServerServices(
    val providers: ProviderRepository,
    val models: ModelRepository,
    val assistants: AssistantRepository,
    val sessions: SessionRepository,
    val messages: MessageRepository,
    val config: ConfigRepository,
    val selection: SelectionStore,
    val sessionFork: SessionForkRepository? = null,
    val agentCommands: AgentCommands? = null,
    val agentQueries: AgentQueries? = null,
    val agentInteractions: AgentInteractions? = null,
    val agentPresentation: AgentPresentation? = null,
    val runtimeTimelineUpdates: RuntimeTimelineUpdates? = null,
    val sessionPermissions: SessionPermissions? = null,
    val todos: SessionTodoSource? = null,
    val sessionSend: SessionSendCommands? = null,
    val sessionLifecycle: SessionLifecycleCommands? = null,
    val workEnvs: WorkEnvRepository? = null,
    val workEnvFiles: WorkEnvFileRepository? = null,
    val knowledgeBases: KnowledgeBaseRepository? = null,
    val knowledgeIndex: KnowledgeIndexRepository? = null,
    val memory: MemoryRepository? = null,
    val presets: PresetRepository? = null,
    val worldBooks: WorldBookRepository? = null,
    val regexes: RegexRepository? = null,
    val regexGroups: RegexGroupRepository? = null,
    val skills: SkillRepository? = null,
    val mcpServers: McpServerRepository? = null,
    val toolSettings: ToolSettingsRepository? = null,
    val toolDescriptions: ToolDescriptionRepository? = null,
    val flows: FlowRepository? = null,
    val flowExecutions: FlowExecutionRepository? = null,
    val automations: AutomationRepository? = null,
    val manualAutomation: ManualAutomation? = null,
    val automationDeliveries: AutomationResultNotices? = null,
    val media: MediaRepository? = null,
    val usageStats: UsageStatsRepository? = null,
    val storageStats: StorageStatsRepository? = null,
    // P2 全节点隔离扩展服务
    val remoteModels: RemoteModelRepository? = null,
    val chatStream: ChatStreamRepository? = null,
    val linuxEnv: LinuxEnvRepository? = null,
    val dataBackup: DataBackupRepository? = null,
    val storageCleaner: StorageCleanerRepository? = null,
    val attachments: AttachmentRepository? = null,
    val nodeFiles: NodeFileRepository? = null,
    val webSearchSettings: WebSearchSettingsRepository? = null,
    val webSearch: WebSearchRepository? = null,
    val networkLogs: NetworkLogRepository? = null,
    val sessionLogs: SessionLogSource? = null,
    val plugins: PluginStore? = null,
    val pluginRuntimeStatus: PluginRuntimeStatusProvider? = null,
    val existingToolNames: (() -> Set<String>)? = null,
    // P3 多媒体全云端闭环（语音 + 生图/视频/ComfyUI 创作库）
    val voiceProfiles: VoiceProfilesRepository? = null,
    val asr: AsrRepository? = null,
    val tts: TtsRepository? = null,
    val geminiVoices: GeminiVoicesRepository? = null,
    val advancedImageProfiles: AdvancedImageProfileRepository? = null,
    val videoProfiles: VideoProfileRepository? = null,
    val imageGeneration: ImageGenerationRepository? = null,
    val advancedImageGeneration: AdvancedImageGenerationRepository? = null,
    val comfyDefinitions: ComfyDefinitions? = null,
    val comfyProfileTest: ComfyProfileTest? = null,
    val comfyImageJobs: ComfyImageJobs? = null,
    val videoGeneration: VideoGenerationService? = null,
    // 全量节点运行时同步（后台任务 / 自动化活跃态 / 档案 / 工具目录 / Vercel / MCP 运行时与 OAuth / 工作区检查）
    val backgroundJobs: BackgroundJobCenter? = null,
    val userProfile: UserProfileRepository? = null,
    val userProfileAvatarDir: File? = null,
    val toolCatalog: ToolCatalog? = null,
    val vercelGateway: VercelGateway? = null,
    val mcpToolRegistry: McpToolRegistry? = null,
    val mcpOAuth: McpOAuthCoordinator? = null,
    val permissionEnvironments: PermissionEnvironmentSource? = null,
    val workspaceSources: WorkspaceSourcesInspector? = null,
)
