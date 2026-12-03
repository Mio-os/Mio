package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.workspace.PROJECT_SKILL_RESULT_PREFIX
import com.mine.mio.core.model.PromptMessage

// 内置项目 Skill 历史结果净化贡献者：历史轮里展开的项目 Skill 正文只服务激活它的那次运行，
// 后续轮次收敛为短占位，避免无关项目指令长期滞留上下文。
// 注：记忆/技能/工作区等业务上下文已全部回归「显式预设 + MacroProviderRegistry 注册宏」可视化模式，不再做暗箱隐式注入。
class ProjectSkillHistoryContributor : PromptContributor {
    override val id: String = ID
    override val priority: Int = 900

    override suspend fun transformMessages(
        context: PromptContributionContext,
        messages: List<PromptMessage>,
    ): List<PromptMessage> = messages.map { message ->
        if (message.toolName == "skill" && message.texts.any { it.startsWith(PROJECT_SKILL_RESULT_PREFIX) }) {
            message.copy(texts = listOf("项目 Skill 正文只用于激活它的运行。"))
        } else {
            message
        }
    }

    companion object {
        const val ID = "builtin.prompt.project_skill_sanitizer"
    }
}
