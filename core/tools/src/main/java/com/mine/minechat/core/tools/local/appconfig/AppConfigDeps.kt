package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.assistant.AssistantCardImport
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository

// 配置类工具的依赖包（appconfig 组）：全部是 domain 仓库口 / domain 用例——工具不碰 UI、不碰 ViewModel、不落中间文件。
class AppConfigDeps(
    val assistants: AssistantRepository,
    val sessions: SessionRepository,
    val presets: PresetRepository,
    val worldBooks: WorldBookRepository,
    val regexes: RegexRepository,
    val regexGroups: RegexGroupRepository,
    val models: ModelRepository,
    // 全局层种子（新建助手的出厂配置）
    val config: ConfigRepository,
    // 删助手级联用例（会话/记忆/定时/待办 + 选中回落）：以「能力端口」形态注入，
    // 装配点传 { id -> AssistantDeletion.delete(id) }——工具只需要这个动作，不需要整个用例对象。
    val deleteAssistant: suspend (String) -> Unit,
    // 角色卡导入用例（卡字段 + 内嵌书 + 内嵌正则）：与 UI「导入角色卡」同一个类
    val cardImport: AssistantCardImport,
    // 当前选中态：仅作会话行缺失时的兜底（会话行是助手归属的权威）；null = 无选中态（测试/无头）
    val selection: ChatSelection? = null,
) {
    // 调用方助手：会话行 > 当前选中 > 空。子代理/记忆会话也按各自行的归属解析。
    suspend fun assistantIdOf(sessionId: String): String =
        sessions.getById(sessionId)?.assistantId?.takeIf { it.isNotBlank() }
            ?: selection?.currentAssistantId?.value.orEmpty()
}