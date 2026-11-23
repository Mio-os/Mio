package com.mine.mio.core.skill

import com.mine.mio.core.domain.prompt.skill.SkillCatalogBuilder
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.skill.tool.SkillListTool
import com.mine.mio.core.skill.tool.SkillTool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// 随包技能契约：不混入全局编辑列表 list()，自动进入 {{skill}} 目录、skill_list 与 skill(name)，停用即下架。
class BundledSkillTest {

    @TempDir
    lateinit var root: File

    @Test
    fun `插件随包技能编目加载与停用下架`() = runBlocking {
        val globalDir = File(root, "skills").apply { mkdirs() }
        val pluginSkillsDir = File(root, "plugins/tg/skills/tg_style").apply { mkdirs() }
        File(pluginSkillsDir, "SKILL.md").writeText("---\nname: tg_style\ndescription: Telegram 风格\n---\n回复尽量简短")

        var enabled = true
        val repo = SkillRepositoryImpl(
            skillsDir = globalDir,
            bundledRoots = {
                if (enabled) listOf(BundledSkillRoot("plugin:tg", "插件「Telegram」", File(root, "plugins/tg/skills")))
                else emptyList()
            },
        )

        assertTrue(repo.list().summaries.isEmpty(), "随包技能不混入用户全局编辑列表")
        val catalog = SkillCatalogBuilder.build(repo)
        assertTrue(catalog.contains("tg_style [plugin:tg/tg_style]：Telegram 风格"))

        val listTool = SkillListTool(repo)
        val listRes = listTool.invoke(JsonObject(emptyMap()), ToolCallContext(listTool, "skill_list", JsonObject(emptyMap()), "s1"))
        assertTrue(listRes.text.contains("plugin:tg/tg_style"))

        val skillTool = SkillTool(repo)
        val byBare = skillTool.invoke(
            buildJsonObject { put("name", "tg_style") },
            ToolCallContext(skillTool, "skill", buildJsonObject { put("name", "tg_style") }, "s1"),
        )
        assertFalse(byBare.isError)
        assertTrue(byBare.text.contains("回复尽量简短"))
        assertTrue(byBare.text.contains("插件「Telegram」"))

        val byId = skillTool.invoke(
            buildJsonObject { put("name", "plugin:tg/tg_style") },
            ToolCallContext(skillTool, "skill", buildJsonObject { put("name", "plugin:tg/tg_style") }, "s1"),
        )
        assertFalse(byId.isError)
        assertEquals(byBare.text, byId.text)

        // 停用插件后立即消失
        enabled = false
        assertTrue(repo.listBundled().isEmpty())
        val afterDisable = skillTool.invoke(
            buildJsonObject { put("name", "tg_style") },
            ToolCallContext(skillTool, "skill", buildJsonObject { put("name", "tg_style") }, "s1"),
        )
        assertTrue(afterDisable.isError)
    }
}
