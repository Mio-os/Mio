package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.assistant.AssistantCardImport
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.tool.ToolCatalog

// 配置类工具的依赖包（appconfig 组）：全部是 domain 仓库口 / domain 用例——工具不碰 UI、不碰 ViewModel、不落中间文件。
class AppConfigDeps(
    val assistants: AssistantRepository,
    val sessions: SessionRepository,
    val presets: PresetRepository,
    val regexes: RegexRepository,
    val regexGroups: RegexGroupRepository,
    val models: ModelRepository,
    // 全局层默认配置
    val config: ConfigRepository,
    // 删助手级联用例（会话/记忆/定时/待办 + 选中回落）：以能力端口形态注入
    val deleteAssistant: suspend (String) -> Unit,
    // 角色卡导入用例（卡字段 + 内嵌显示正则）：与 UI「导入角色卡」同一个类
    val cardImport: AssistantCardImport,
    // 当前选中态：仅作会话行缺失时的兜底（会话行是助手归属的权威）；null = 无选中态（测试/无头）
    val selection: ChatSelection? = null,
    // 扩展配置域依赖（可选注入：缺省为 null 时对应域优雅降级或跳过，方便测试按需构造）
    val providers: ProviderRepository? = null,
    val knowledgeBases: KnowledgeBaseRepository? = null,
    val workEnvs: WorkEnvRepository? = null,
    val mcpServers: McpServerRepository? = null,
    val webSearchSettings: WebSearchSettingsRepository? = null,
    val voiceProfiles: VoiceProfilesRepository? = null,
    val advancedImageProfiles: AdvancedImageProfileRepository? = null,
    val videoProfiles: VideoProfileRepository? = null,
    val userProfile: UserProfileRepository? = null,
    val toolDescriptions: ToolDescriptionRepository? = null,
    val toolSettings: ToolSettingsRepository? = null,
    val automations: AutomationRepository? = null,
    val pipelineRegistry: () -> TurnPipelineRegistry? = { null },
    val toolCatalog: () -> ToolCatalog? = { null },
) {
    // 调用方助手：会话行 > 当前选中 > 空。子代理/记忆会话也按各自行的归属解析。
    suspend fun assistantIdOf(sessionId: String): String =
        sessions.getById(sessionId)?.assistantId?.takeIf { it.isNotBlank() }
            ?: selection?.currentAssistantId?.value.orEmpty()
}
