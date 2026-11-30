package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.prompt.memory.MemoryPoolBuilder
import com.mine.mio.core.domain.prompt.skill.SkillCatalogBuilder
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.workspace.PROJECT_SKILL_RESULT_PREFIX
import com.mine.mio.core.model.PromptMessage

// 内置项目 Skill 历史结果净化贡献者：历史轮里展开的项目 Skill 正文只服务激活它的那次运行，
// 后续轮次收敛为短占位，避免无关项目指令长期滞留上下文。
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

// 纯 Agent 无预设模式下的内置记忆贡献者：
// 有预设时让位给 ST 预设内的 {{memory_*}}/{{profile_*}} 宏（绝不重复注入）；无预设时自动拼入静态前缀。
class PresetlessMemoryContributor(
    private val memoryRepo: MemoryRepository,
    private val sessionRepo: SessionRepository? = null,
) : PromptContributor {
    override val id: String = ID
    override val priority: Int = 200

    override fun appliesTo(context: PromptContributionContext): Boolean = !context.usingPreset

    override suspend fun contribute(context: PromptContributionContext): List<PromptSection> {
        val builder = MemoryPoolBuilder(memoryRepo)
        val pools = if (sessionRepo != null && !context.sessionId.isNullOrBlank()) {
            builder.buildForSession(sessionRepo, context.sessionId)
        } else {
            builder.build(context.sessionId, context.assistant.id)
        }
        val body = buildList {
            pools.profileSession.takeIf { it.isNotBlank() }?.let { add("## 会话画像\n$it") }
            pools.profileAssistant.takeIf { it.isNotBlank() }?.let { add("## 助手画像\n$it") }
            pools.profileGlobal.takeIf { it.isNotBlank() }?.let { add("## 全局画像\n$it") }
            pools.session.takeIf { it.isNotBlank() }?.let { add("## 会话记忆\n$it") }
            pools.assistant.takeIf { it.isNotBlank() }?.let { add("## 助手记忆\n$it") }
            pools.global.takeIf { it.isNotBlank() }?.let { add("## 全局记忆\n$it") }
        }.joinToString("\n\n")
        if (body.isBlank()) return emptyList()
        return listOf(PromptSection(key = ID, content = body, slot = PromptSlot.STATIC_PREFIX))
    }

    companion object {
        const val ID = "builtin.prompt.presetless_memory"
    }
}

// 纯 Agent 无预设模式下的内置技能目录贡献者：
// 有预设时让位给 ST 预设内的 {{skill}} 宏；无预设时自动将可用技能目录拼入静态前缀。
class PresetlessSkillCatalogContributor(
    private val skillRepo: SkillRepository,
) : PromptContributor {
    override val id: String = ID
    override val priority: Int = 210

    override fun appliesTo(context: PromptContributionContext): Boolean = !context.usingPreset

    override suspend fun contribute(context: PromptContributionContext): List<PromptSection> {
        val catalog = SkillCatalogBuilder.build(skillRepo).trim()
        if (catalog.isEmpty()) return emptyList()
        return listOf(
            PromptSection(
                key = ID,
                content = "## 可用技能目录\n$catalog",
                slot = PromptSlot.STATIC_PREFIX,
            ),
        )
    }

    companion object {
        const val ID = "builtin.prompt.presetless_skill_catalog"
    }
}

// 工作目录与运行环境钩子贡献者（有预设 / 无预设统一适用）：
// 1. 预设已显式声明 {{executionEnvironment}} / {{cwd}} 时自动让位，绝不重复注入；
// 2. 否则挂入静态前缀槽：延迟渲染模式下注入占位符由 WorkspacePrompt.render 按当步真实 offeredTools 展开
//    （没开 workenv_* 工具时自动丢弃零占位），直出模式下按 context.toolNames 即时渲染。
class WorkspaceEnvironmentContributor : PromptContributor {
    override val id: String = ID
    override val priority: Int = 180

    override fun appliesTo(context: PromptContributionContext): Boolean =
        !context.hasExplicitWorkspaceEnvMacro && context.workspace != null

    override suspend fun contribute(context: PromptContributionContext): List<PromptSection> {
        val placeholder = context.deferredEnvironmentPlaceholder
        if (placeholder.isNotBlank()) {
            return listOf(PromptSection(key = ID, content = placeholder, slot = PromptSlot.STATIC_PREFIX))
        }
        val run = context.workspace ?: return emptyList()
        if (!run.files.isCurrent()) return emptyList()
        val env = run.files.environment(context.toolNames).trim()
        if (env.isEmpty()) return emptyList()
        return listOf(PromptSection(key = ID, content = env, slot = PromptSlot.STATIC_PREFIX))
    }

    companion object {
        const val ID = "builtin.prompt.workspace_environment"
    }
}
