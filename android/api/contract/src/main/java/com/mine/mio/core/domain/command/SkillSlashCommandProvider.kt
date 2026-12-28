package com.mine.mio.core.domain.command

import com.mine.mio.core.domain.repository.BundledSkill
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.model.SkillSummary

// 技能斜杠命令动态提供者：
// 直接按 SkillRepository（全局技能目录 + 已启用插件随包技能）实时解析 `/<skill_name> [参数]`，
// 命中后读取 SKILL.md 全文并通过 ExpandPrompt 注入本轮前置提示词，无需重启即可生效。
class SkillSlashCommandProvider(
    private val skillRepo: SkillRepository,
) : DynamicSlashCommandProvider {

    override suspend fun listCommands(): List<SlashCommand> {
        val result = linkedMapOf<String, SlashCommand>()
        skillRepo.list().summaries.forEach { summary ->
            val normalized = SlashCommandRegistry.normalizeName(summary.name) ?: return@forEach
            result.putIfAbsent(normalized, buildUserSkillCommand(normalized, summary))
        }
        skillRepo.listBundled().forEach { bundled ->
            val normalized = SlashCommandRegistry.normalizeName(bundled.name) ?: return@forEach
            result.putIfAbsent(normalized, buildBundledSkillCommand(normalized, bundled))
        }
        return result.values.toList()
    }

    override suspend fun findCommand(name: String): SlashCommand? {
        val normalized = SlashCommandRegistry.normalizeName(name) ?: return null
        val userHit = skillRepo.list().summaries.firstOrNull {
            SlashCommandRegistry.normalizeName(it.name) == normalized
        }
        if (userHit != null) return buildUserSkillCommand(normalized, userHit)
        val bundledHit = skillRepo.listBundled().firstOrNull {
            SlashCommandRegistry.normalizeName(it.name) == normalized
        }
        return bundledHit?.let { buildBundledSkillCommand(normalized, it) }
    }

    private fun buildUserSkillCommand(normalized: String, summary: SkillSummary): SlashCommand =
        SlashCommand(
            name = normalized,
            description = summary.description.ifBlank { "执行技能「${summary.name}」" },
            usage = "/$normalized [补充说明]",
            source = SlashCommandSource.SKILL,
            ownerId = "skill:$normalized",
            execute = { ctx ->
                val content = skillRepo.readText(summary.name, SKILL_MD)?.trim()
                expandSkill(summary.name, content, ctx.args)
            },
        )

    private fun buildBundledSkillCommand(normalized: String, bundled: BundledSkill): SlashCommand =
        SlashCommand(
            name = normalized,
            description = bundled.description.ifBlank { "执行随包技能「${bundled.name}」" },
            usage = "/$normalized [补充说明]",
            source = SlashCommandSource.SKILL,
            ownerId = "bundled:${bundled.id}",
            execute = { ctx ->
                val content = skillRepo.readBundled(bundled.id)?.trim()
                expandSkill(bundled.name, content, ctx.args)
            },
        )

    private fun expandSkill(skillName: String, content: String?, args: String): SlashCommandResult {
        if (content.isNullOrBlank()) {
            return SlashCommandResult.Reply("未能读取技能「$skillName」的 SKILL.md 内容。")
        }
        val addition = "<skill_command name=\"$skillName\">\n$content\n</skill_command>"
        val inputText = args.ifBlank { "请按照技能「$skillName」的指引执行。" }
        return SlashCommandResult.ExpandPrompt(
            inputText = inputText,
            promptAdditions = listOf(addition),
        )
    }

    private companion object {
        const val SKILL_MD = "SKILL.md"
    }
}
