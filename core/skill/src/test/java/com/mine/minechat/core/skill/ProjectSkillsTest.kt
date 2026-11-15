package com.mine.minechat.core.skill

import com.mine.minechat.core.domain.workspace.WorkspaceFiles
import com.mine.minechat.core.domain.workspace.WorkspaceRun
import com.mine.minechat.core.domain.workspace.WorkspaceText
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class ProjectSkillsTest {
    @Test
    fun `nearest project skills use YAML descriptions and retain the root variant`() = runTest {
        val root = ".agents/skills/publish-root"
        val nested = "module/.claude/skills/publish-nested"
        val singleton = ".gemini/skills"
        val manifests = mapOf(
            "$root/SKILL.md" to "---\nname: publish\ndescription: 'Root: publish'\n---\nroot",
            "$nested/SKILL.md" to "---\nname: publish\ndescription: >\n  Publish from\n  the module\n---\nnested",
            "$singleton/SKILL.md" to "---\nname: inspect\ndescription: Inspect files\n---\ncontents",
        )
        val files = object : WorkspaceFiles {
            override suspend fun isCurrent() = true
            override suspend fun directories(path: String, limit: Int) = when (path) {
                ".agents/skills" -> listOf("publish-root")
                "module/.claude/skills" -> listOf("publish-nested")
                else -> emptyList()
            }
            override suspend fun directoryFor(path: String) = "module"
            override suspend fun environment(tools: Set<String>) = ""
            override suspend fun read(path: String, limit: Int) = manifests[path]?.let { WorkspaceText(path, it) }
        }
        val run = WorkspaceRun(SessionConfig(workspaceContext = true), "/workspace", files)
        val catalog = ProjectSkills()
        assertEquals(listOf("project:$root", "project:$singleton"), catalog.list(run).map { it.id })
        run.touch(listOf("module/file"), false)
        assertEquals(listOf("project:$nested", "project:$root", "project:$singleton"), catalog.list(run).map { it.id })
        assertEquals("Publish from the module", catalog.list(run).first().description)
    }
}
