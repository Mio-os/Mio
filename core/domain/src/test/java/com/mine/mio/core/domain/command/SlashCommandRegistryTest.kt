package com.mine.mio.core.domain.command

import com.mine.mio.core.domain.repository.BundledSkill
import com.mine.mio.core.domain.repository.ListSkillResult
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.model.SkillFileEntry
import com.mine.mio.core.model.SkillSummary
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SlashCommandRegistryTest {

    @Test
    fun `parseSlashInput distinguishes valid commands from unix paths and ordinary text`() {
        assertEquals("help" to "", SlashCommandRegistry.parseSlashInput("/help"))
        assertEquals("compact" to "保留报错栈", SlashCommandRegistry.parseSlashInput("  /Compact   保留报错栈  "))
        assertEquals("code-review" to "Auth.kt", SlashCommandRegistry.parseSlashInput("/code-review Auth.kt"))

        // 绝不误杀路径或普通文本
        assertNull(SlashCommandRegistry.parseSlashInput("/usr/bin/env bash"))
        assertNull(SlashCommandRegistry.parseSlashInput("/etc/hosts"))
        assertNull(SlashCommandRegistry.parseSlashInput("请看 /help"))
        assertNull(SlashCommandRegistry.parseSlashInput("/"))
        assertNull(SlashCommandRegistry.parseSlashInput("/123"))
    }

    @Test
    fun `registry enforces BUILTIN over PLUGIN over SKILL priority and hot unregister`() = runTest {
        val registry = SlashCommandRegistry()
        val skillReg = registry.register(
            SlashCommand("status", "skill", source = SlashCommandSource.SKILL, ownerId = "s") {
                SlashCommandResult.Reply("from-skill")
            },
        )
        val pluginReg = registry.register(
            SlashCommand("status", "plugin", source = SlashCommandSource.PLUGIN, ownerId = "p1") {
                SlashCommandResult.Reply("from-plugin")
            },
        )
        val builtinReg = registry.register(
            SlashCommand("status", "builtin", source = SlashCommandSource.BUILTIN, ownerId = "builtin") {
                SlashCommandResult.Reply("from-builtin")
            },
        )

        assertEquals(SlashCommandSource.BUILTIN, registry.resolve("status")?.source)
        builtinReg.unregister()
        assertEquals(SlashCommandSource.PLUGIN, registry.resolve("status")?.source)
        pluginReg.unregister()
        assertEquals(SlashCommandSource.SKILL, registry.resolve("status")?.source)
        skillReg.unregister()
        assertNull(registry.resolve("status"))
    }

    @Test
    fun `SkillSlashCommandProvider dynamically resolves user and bundled skills`() = runTest {
        val userSkills = mutableMapOf("code-review" to "# Review Guide\nCheck null safety.")
        val bundled = listOf(BundledSkill("plugin:p1:lint", "lint", "静态检查", "插件「Linter」"))
        val fakeRepo = object : SkillRepository {
            override suspend fun list() = ListSkillResult(
                userSkills.keys.map { SkillSummary(it, "技能 $it", 1, true, 0L) },
            )
            override suspend fun create(name: String) = false
            override fun skillMdTemplate(skillName: String) = ""
            override suspend fun delete(name: String) = false
            override suspend fun tree(name: String, relPath: String): List<SkillFileEntry>? = null
            override suspend fun readText(name: String, relPath: String) =
                if (relPath == "SKILL.md") userSkills[name] else null
            override suspend fun writeText(name: String, relPath: String, content: String) = false
            override suspend fun createFolder(name: String, relPath: String) = false
            override suspend fun deleteEntry(name: String, relPath: String) = false
            override val errorMessage: String? = null
            override suspend fun listBundled() = bundled
            override suspend fun readBundled(id: String) = if (id == "plugin:p1:lint") "# Lint Rules" else null
        }

        val registry = SlashCommandRegistry()
        registry.registerProvider(SkillSlashCommandProvider(fakeRepo))

        assertEquals(listOf("code-review", "lint"), registry.listAll().map { it.name })
        val cmd = requireNotNull(registry.resolve("code-review"))
        val res = cmd.execute(SlashCommandContext(sessionId = "s-1", args = "Auth.kt", rawInput = "/code-review Auth.kt"))
        assertTrue(res is SlashCommandResult.ExpandPrompt)
        res as SlashCommandResult.ExpandPrompt
        assertEquals("Auth.kt", res.inputText)
        assertTrue(res.promptAdditions.single().contains("<skill_command name=\"code-review\">"))
        assertTrue(res.promptAdditions.single().contains("Check null safety."))

        // 新增技能无需重启立即可解析
        userSkills["refactor"] = "# Refactor Guide"
        val dynamicHit = registry.resolve("refactor")
        assertEquals("refactor", dynamicHit?.name)
    }
}
