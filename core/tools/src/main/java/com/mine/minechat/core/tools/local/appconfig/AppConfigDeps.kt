package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository

// 配置类工具的依赖包（appconfig 组）：全部是 domain 仓库口——工具不碰 UI、不碰 ViewModel、不落中间文件。
class AppConfigDeps(
    val assistants: AssistantRepository,
    val sessions: SessionRepository,
    val presets: PresetRepository,
    val worldBooks: WorldBookRepository,
    val regexes: RegexRepository,
    val regexGroups: RegexGroupRepository,
    val models: ModelRepository,
    // 当前选中态：仅作会话行缺失时的兜底（会话行是助手归属的权威）；null = 无选中态（测试/无头）
    val selection: ChatSelection? = null,
) {
    // 调用方助手：会话行 > 当前选中 > 空。子代理/记忆会话也按各自行的归属解析。
    suspend fun assistantIdOf(sessionId: String): String =
        sessions.getById(sessionId)?.assistantId?.takeIf { it.isNotBlank() }
            ?: selection?.currentAssistantId?.value.orEmpty()
}