package com.mine.mio.core.skill

import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Exercises the repository calls used by PluginWorkspaceApiImpl.writeSkill. */
class FlatSkillEditAuditTest {
    @TempDir
    lateinit var skillsDir: File

    @Test
    fun `an existing flat skill can be updated through the public skill write path`() = runTest {
        val old = "---\nname: report\ndescription: Generate reports\n---\nOld instructions."
        val updated = old.replace("Old instructions.", "Updated instructions.")
        File(skillsDir, "report.md").writeText(old)
        val repo = SkillRepositoryImpl(skillsDir)
        assertEquals("report", repo.list().summaries.single().name)
        assertEquals(old, repo.readText("report", "SKILL.md"))

        // Same public repository sequence as mio.skills.write(name, content, path).
        if (repo.tree("report", "") == null) repo.create("report")
        val written = repo.writeText("report", "SKILL.md", updated)

        assertTrue(written, "A listed, readable user skill must remain writable: ${repo.errorMessage}")
        assertEquals(updated, repo.readText("report", "SKILL.md"))
        assertEquals(1, repo.list().summaries.count { it.name == "report" })
    }
}
