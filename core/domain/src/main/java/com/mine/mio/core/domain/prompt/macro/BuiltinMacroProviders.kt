package com.mine.mio.core.domain.prompt.macro

import com.mine.mio.core.domain.prompt.memory.MemoryPoolBuilder
import com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext
import com.mine.mio.core.domain.prompt.skill.SkillCatalogBuilder
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SkillRepository

// 内置记忆与画像宏提供者：向 MacroProviderRegistry 注册两路三层记忆 6 宏（支持按需懒查库）。
class MemoryMacroProvider(
    private val memoryRepo: MemoryRepository,
    private val sessionRepo: SessionRepository? = null,
) : MacroProvider {
    override val id: String = ID
    override val priority: Int = 50
    override val macroNames: Set<String> = MACRO_NAMES

    override suspend fun resolve(context: PromptContributionContext): Map<String, String> {
        val builder = MemoryPoolBuilder(memoryRepo)
        val pools = if (sessionRepo != null && !context.sessionId.isNullOrBlank()) {
            builder.buildForSession(sessionRepo, context.sessionId)
        } else {
            builder.build(context.sessionId, context.config.workenvId.takeIf { it.isNotBlank() })
        }
        return linkedMapOf(
            "memory_session" to pools.session,
            "memory_workspace" to pools.workspace,
            "memory_assistant" to pools.workspace,
            "memory_global" to pools.global,
            "profile_session" to pools.profileSession,
            "profile_workspace" to pools.profileWorkspace,
            "profile_assistant" to pools.profileWorkspace,
            "profile_global" to pools.profileGlobal,
        )
    }

    companion object {
        const val ID = "builtin.macro.memory"
        val MACRO_NAMES = setOf(
            "memory_session", "memorysession",
            "memory_workspace", "memoryworkspace",
            "memory_assistant", "memoryassistant",
            "memory_global", "memoryglobal",
            "profile_session", "profilesession",
            "profile_workspace", "profileworkspace",
            "profile_assistant", "profileassistant",
            "profile_global", "profileglobal",
        )
    }
}

// 内置技能目录宏提供者：向 MacroProviderRegistry 注册 {{skill}} 目录宏（按需懒查库）。
class SkillMacroProvider(
    private val skillRepo: SkillRepository,
) : MacroProvider {
    override val id: String = ID
    override val priority: Int = 60
    override val macroNames: Set<String> = MACRO_NAMES

    override suspend fun resolve(context: PromptContributionContext): Map<String, String> =
        mapOf("skill" to SkillCatalogBuilder.build(skillRepo))

    companion object {
        const val ID = "builtin.macro.skill"
        val MACRO_NAMES = setOf("skill")
    }
}
