package com.mine.minechat.core.skill.tool

import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.skill.SkillRepositoryImpl
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 工具面契约：skill_list 编目 / skill 全文回传 / 失败态可读文本
class SkillToolsTest {

    private val repo = SkillRepositoryImpl(Files.createTempDirectory("skills").toFile())

    private fun call(tool: com.mine.minechat.core.domain.tool.Tool) =
        ToolCallContext(tool = tool, name = tool.definition.name, arguments = buildJsonObject { }, sessionId = "")

    @Test
    fun listEmptyReadable() = runTest {
        val tools = skillTools(repo)
        val listTool = tools.first { it.definition.name == "skill_list" }
        val result = listTool.invoke(buildJsonObject { }, call(listTool))
        assertTrue(result.text.contains("没有可用的技能"))
        assertFalse(result.isError)
    }

    @Test
    fun listAndLoadSkill() = runTest {
        assertTrue(repo.create("excel"))
        // SKILL.md 用户自建（模板预填）——缺它不进编目
        val beforeList = repo.list().summaries.single()
        assertTrue(!beforeList.hasSkillMd)
        val tools = skillTools(repo)
        val listTool = tools.first { it.definition.name == "skill_list" }
        val emptyResult = listTool.invoke(buildJsonObject { }, call(listTool))
        assertTrue(emptyResult.text.contains("没有可用的技能"))

        assertTrue(repo.writeText("excel", "SKILL.md", repo.skillMdTemplate("excel")))
        val listResult = listTool.invoke(buildJsonObject { }, call(listTool))
        assertTrue(listResult.text.contains("excel"))

        val skillTool = tools.first { it.definition.name == "skill" }
        val loadResult = skillTool.invoke(
            buildJsonObject { put("name", "excel") },
            call(skillTool),
        )
        assertTrue(loadResult.text.contains("name: excel"))
        assertTrue(loadResult.text.contains("workenv"))
        assertFalse(loadResult.isError)
    }

    @Test
    fun loadMissingSkillIsError() = runTest {
        val tools = skillTools(repo)
        val skillTool = tools.first { it.definition.name == "skill" }
        val result = skillTool.invoke(
            buildJsonObject { put("name", "不存在") },
            call(skillTool),
        )
        assertTrue(result.isError)
        assertTrue(result.text.contains("不存在"))
    }

    @Test
    fun loadWithoutNameIsError() = runTest {
        val tools = skillTools(repo)
        val skillTool = tools.first { it.definition.name == "skill" }
        val result = skillTool.invoke(buildJsonObject { }, call(skillTool))
        assertTrue(result.isError)
        assertEquals(2, tools.size)
        assertTrue(tools.all { it.definition.group == "skill" })
    }
}
