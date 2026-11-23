package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.model.BUILTIN_PRESET_IDS
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.MEMORY_PRESET_ID
import com.mine.mio.core.model.ZCODE_PRESET_ID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 三枚内置预设结构单测（默认预设 / Code / 整理记忆）。
class DevPresetsTest {

    @Test
    fun `builtin preset registry keeps only three presets`() {
        assertEquals(setOf(BUILTIN_PRESET_ID, ZCODE_PRESET_ID, MEMORY_PRESET_ID), BUILTIN_PRESET_IDS)
    }

    @Test
    fun `default preset enables common built-in switches and puts pluginDev below genUi disabled`() {
        val p = DefaultPresetFactory.createMinimal()
        val byId = p.entries.associateBy { it.identifier }
        listOf(
            "main", "worldInfoBefore", "personaDescription", "charDescription",
            "charPersonality", "scenario", "nsfw", "worldInfoAfter",
            "dialogueExamples", "chatHistory", "jailbreak",
        ).forEach { id ->
            assertTrue(byId.getValue(id).enabled, "默认预设常用开关应默认打开：$id")
        }
        listOf("enhanceDefinitions", "genUi", "pluginDev").forEach { id ->
            assertFalse(byId.getValue(id).enabled, "扩展开关应默认关闭：$id")
        }
        val ids = p.entries.map { it.identifier }
        assertEquals(ids.indexOf("genUi") + 1, ids.indexOf("pluginDev"))
        assertEquals("插件开发", byId.getValue("pluginDev").name)
        assertTrue(byId.getValue("pluginDev").content.contains("mio.http.request"))
        assertTrue(byId.getValue("pluginDev").content.contains("mio.media"))
    }

    @Test
    fun `code preset structure consolidates dynamic context into one entry`() {
        val p = DevPresets.createZcode()
        assertEquals("Code", p.name)
        assertEquals(
            listOf(
                "main", "worldInfoBefore", "personaAndChar", "codeDiscipline",
                "runtimeContext", "worldInfoAfter", "chatHistory",
            ),
            p.entries.map { it.identifier },
        )
        assertEquals(
            listOf("worldInfoBefore", "worldInfoAfter", "chatHistory"),
            p.entries.filter { it.marker }.map { it.identifier },
        )
        assertTrue(p.entries.all { it.enabled && it.systemPrompt && it.role == "system" })
        val ctx = p.entries.first { it.identifier == "runtimeContext" }.content
        assertTrue(ctx.contains("{{executionEnvironment}}"))
        assertTrue(ctx.contains("{{project_instructions}}"))
        assertTrue(ctx.contains("{{skill}}"))
    }

    @Test
    fun `code tool discipline is fully gated`() {
        val tools = DevPresets.createZcode().entries.first { it.identifier == "codeDiscipline" }.content
        listOf("workenv_read_file", "workenv_glob", "workenv_bg_run", "todo_write", "search_tools", "skill", "memory_read")
            .forEach { name -> assertTrue(tools.contains("{{hasTool::$name}}"), "门禁缺失：$name") }
        val ungated = tools.lines()
            .filter { line -> TOOL_NAME_MARKERS.any { line.contains(it) } }
            .filterNot { it.contains("{{hasTool::") }
        assertTrue(ungated.isEmpty(), "存在未过门禁的工具指名：$ungated")
    }

    @Test
    fun `memory preset defines three-tier scope rules`() {
        val p = MemoryPresets.createConversation()
        assertEquals("整理记忆", p.name)
        val body = p.entries.first { it.identifier == "main" }.content
        assertTrue(body.contains("scope=\"session\""))
        assertTrue(body.contains("scope=\"assistant\""))
        assertTrue(body.contains("scope=\"global\""))
        assertTrue(body.contains("category=\"profile\""))
        assertTrue(body.contains("category=\"comprehensive\""))
    }

    private val TOOL_NAME_MARKERS = listOf("workenv_", "todo_", "search_tools", "memory_read")
}
