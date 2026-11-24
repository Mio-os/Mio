package com.mine.mio.core.skill

import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.skill.tool.SkillListTool
import com.mine.mio.core.skill.tool.SkillTool
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real files in an isolated temporary application directory; no real user resources are touched. */
class SkillResourceContractAuditTest {
    @TempDir
    lateinit var appDir: File

    @Test
    fun `every listed flat skill can be loaded by the agent skill tool`() = runTest {
        val skillsDir = File(appDir, "skills").also { it.mkdirs() }
        File(skillsDir, "report.md").writeText("---\nname: report\ndescription: Generate a report\n---\nReport instructions.")
        val repository = SkillRepositoryImpl(skillsDir)
        val list = SkillListTool(repository)
        val empty = buildJsonObject { }
        val listed = list.invoke(empty, ToolCallContext(list, "skill_list", empty, "session"))
        assertTrue("report" in listed.text)

        val load = SkillTool(repository)
        val args = buildJsonObject { put("name", "report") }
        val result = load.invoke(args, ToolCallContext(load, "skill", args, "session"))
        assertFalse(result.isError, "The advertised skill must load: ${result.text}")
        assertTrue("Report instructions." in result.text)
    }

    @Test
    fun `skill reads resolve their name inside the skill resource root`() = runTest {
        val skillsDir = File(appDir, "skills").also { it.mkdirs() }
        val workspace = File(appDir, "workenv").also { it.mkdirs() }
        File(workspace, "SKILL.md").writeText("workspace-only document")
        val repository = SkillRepositoryImpl(skillsDir)

        assertNull(repository.readText("../workenv", "SKILL.md"),
            "A skill name must not select the sibling workspace resource")
    }

    @Test
    fun `deleting a skill cannot delete the sibling workspace resource`() = runTest {
        val skillsDir = File(appDir, "skills").also { it.mkdirs() }
        val workspace = File(appDir, "workenv").also { it.mkdirs() }
        val project = File(workspace, "project.txt").also { it.writeText("keep this project") }
        val repository = SkillRepositoryImpl(skillsDir)

        val deleted = repository.delete("../workenv")
        assertTrue(project.exists(), "skills.delete must not resolve its name to the workspace directory")
        assertFalse(deleted)
    }
}
