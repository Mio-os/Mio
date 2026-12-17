package com.mine.mio.core.skill.tool

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolOfferPolicy
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.skill.SkillRepositoryImpl
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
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

    private fun call(tool: com.mine.mio.core.domain.tool.Tool) =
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
        assertTrue(loadResult.text.contains("skills/excel/"))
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

    @Test
    fun loadSkillRevealsMatchingEligibleAllowedToolsOnly() = runTest {
        assertTrue(repo.create("coder"))
        assertTrue(
            repo.writeText(
                "coder",
                "SKILL.md",
                """
                ---
                name: coder
                description: 读写代码并执行检查
                allowed-tools: workenv_read workenv_shell(git:*) blocked_tool UnknownExternal
                ---
                请按步骤检查代码。
                """.trimIndent(),
            ),
        )
        val fakeCatalog = object : ToolCatalog {
            private val items = listOf(
                fakeTool("workenv_read", "workenv"),
                fakeTool("workenv_shell", "workenv"),
                fakeTool("blocked_tool", "danger"),
            )
            override fun all() = items
            override fun findByName(name: String) = items.firstOrNull { it.definition.name == name }
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        val admissions = object : ToolOfferPolicy {
            override suspend fun filterOffers(identity: TurnIdentity, tools: List<ToolDefinition>) =
                tools.filterNot { it.name == "blocked_tool" }
        }
        val registry = ToolRevealRegistry()
        val tools = skillTools(
            repo = repo,
            catalog = lazyOf(fakeCatalog),
            revealRegistry = registry,
            admissions = admissions,
        )
        val skillTool = tools.first { it.definition.name == "skill" }
        val result = skillTool.invoke(
            buildJsonObject { put("name", "coder") },
            ToolCallContext(tool = skillTool, name = "skill", arguments = buildJsonObject { }, sessionId = "s-1"),
        )
        assertFalse(result.isError)
        assertEquals(setOf("workenv_read", "workenv_shell"), registry.revealed("s-1"))
        assertTrue(result.text.contains("已为本会话揭示：workenv_read, workenv_shell"))
        assertFalse(result.text.contains("已为本会话揭示：blocked_tool"))
    }

    @Test
    fun skillToolIsExclusiveWhileSkillListRemainsParallelRead() {
        val tools = skillTools(repo)
        val skillTool = tools.first { it.definition.name == "skill" }
        val skillListTool = tools.first { it.definition.name == "skill_list" }

        assertEquals(ToolAccess.READ, skillTool.definition.access)
        assertEquals(ToolExecutionMode.EXCLUSIVE, skillTool.definition.executionMode)
        assertEquals(ToolExecutionMode.EXCLUSIVE, skillTool.definition.effectiveExecutionMode())

        assertEquals(ToolAccess.READ, skillListTool.definition.access)
        assertEquals(ToolExecutionMode.AUTO, skillListTool.definition.executionMode)
        assertEquals(ToolExecutionMode.PARALLEL, skillListTool.definition.effectiveExecutionMode())
    }

    private fun fakeTool(name: String, group: String): Tool = object : Tool {
        override val definition = ToolDefinition(name, "desc", buildJsonObject { }, ToolSource.LOCAL, group)
        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("ok")
    }
}
