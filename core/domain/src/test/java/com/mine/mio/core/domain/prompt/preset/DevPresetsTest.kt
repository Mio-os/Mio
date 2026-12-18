package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.model.BUILTIN_PRESET_IDS
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.MEMORY_PRESET_ID
import com.mine.mio.core.model.TavernPreset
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
    fun `default preset enables explicit visual entries and puts pluginDev below genUi disabled`() {
        val p = DefaultPresetFactory.createMinimal()
        assertEquals(13, p.entries.size)
        val byId = p.entries.associateBy { it.identifier }
        listOf(
            "main", "personaDescription", "charDescription",
            "charPersonality", "scenario",
            DefaultPresetFactory.ENTRY_USER_PROFILE,
            DefaultPresetFactory.ENTRY_LONG_TERM_MEMORY,
            DefaultPresetFactory.ENTRY_RUNTIME_CONTEXT,
            "dialogueExamples", "chatHistory", "jailbreak",
        ).forEach { id ->
            assertTrue(byId.getValue(id).enabled, "默认预设显式条目应默认打开：$id")
        }
        listOf("genUi", "pluginDev").forEach { id ->
            assertFalse(byId.getValue(id).enabled, "扩展开关应默认关闭：$id")
        }
        val ids = p.entries.map { it.identifier }
        assertEquals(ids.indexOf("genUi") + 1, ids.indexOf("pluginDev"))
        assertEquals("插件开发", byId.getValue("pluginDev").name)
        val pluginDevText = byId.getValue("pluginDev").content
        assertTrue(pluginDevText.startsWith("## Mio Plugin Development Guide (Agent Plugins 1.0.0)"))
        assertTrue(pluginDevText.contains("\"${'$'}schema\": \"https://agent-plugins.org/schemas/1.0.0/plugin.schema.json\""))
        assertTrue(pluginDevText.contains("com.mine.mio/extension.json"))
        assertTrue(pluginDevText.contains("mio.config.get/all"))
        assertTrue(pluginDevText.contains("media.read/write"))
        val ctx = byId.getValue(DefaultPresetFactory.ENTRY_RUNTIME_CONTEXT).content
        assertTrue(ctx.contains("{{executionEnvironment}}"))
        assertTrue(ctx.contains("{{project_instructions}}"))
        assertTrue(ctx.contains("{{skill}}"))
    }

    @Test
    fun `code preset retains standard entries and adds independent instructions`() {
        val p = DevPresets.createZcode()
        assertEquals("Code", p.name)
        assertEquals(15, p.entries.size)
        assertStandardEntries(p, setOf("charPersonality", "scenario", "dialogueExamples"))
        val ids = p.entries.map { it.identifier }
        val byId = p.entries.associateBy { it.identifier }
        assertEquals(ids.indexOf("main") + 1, ids.indexOf("codeMain"))
        assertEquals(
            ids.indexOf(DefaultPresetFactory.ENTRY_RUNTIME_CONTEXT) - 1,
            ids.indexOf("codeDiscipline"),
        )
        assertEquals(
            listOf("codeMain", "codeDiscipline"),
            ids.filterNot { it in DefaultPresetFactory.DEFAULT_ORDER },
        )
        assertEquals("", byId.getValue("main").content)
        assertTrue(byId.getValue("codeMain").content.startsWith("You are an interactive coding agent"))
        assertFalse("personaAndChar" in byId)
        val ctx = p.entries.first { it.identifier == DefaultPresetFactory.ENTRY_RUNTIME_CONTEXT }.content
        assertTrue(ctx.contains("{{executionEnvironment}}"))
        assertTrue(ctx.contains("{{project_instructions}}"))
        assertTrue(ctx.contains("{{skill}}"))
    }

    @Test
    fun `code tool discipline is fully gated`() {
        val tools = DevPresets.createZcode().entries.first { it.identifier == "codeDiscipline" }.content
        listOf("workenv_read_file", "workenv_glob", "workenv_process", "todo_write", "search_tools", "skill", "memory_read")
            .forEach { name -> assertTrue(tools.contains("{{hasTool::$name}}"), "门禁缺失：$name") }
        val ungated = tools.lines()
            .filter { line -> TOOL_NAME_MARKERS.any { line.contains(it) } }
            .filterNot { it.contains("{{hasTool::") }
        assertTrue(ungated.isEmpty(), "存在未过门禁的工具指名：$ungated")
    }

    @Test
    fun `memory preset defines two-tier scope rules`() {
        val p = MemoryPresets.createConversation()
        assertEquals("整理记忆", p.name)
        assertEquals(14, p.entries.size)
        assertStandardEntries(
            p,
            DefaultPresetFactory.CARD_FIELD_MACRO.keys + setOf(
                DefaultPresetFactory.ENTRY_USER_PROFILE,
                DefaultPresetFactory.ENTRY_LONG_TERM_MEMORY,
                DefaultPresetFactory.ENTRY_RUNTIME_CONTEXT,
            ),
        )
        val ids = p.entries.map { it.identifier }
        assertEquals(ids.indexOf("main") + 1, ids.indexOf("memoryDiscipline"))
        assertEquals(listOf("memoryDiscipline"), ids.filterNot { it in DefaultPresetFactory.DEFAULT_ORDER })
        assertEquals("", p.entries.first { it.identifier == "main" }.content)
        val body = p.entries.first { it.identifier == "memoryDiscipline" }.content
        assertTrue(body.contains("scope=\"workspace\""))
        assertTrue(body.contains("scope=\"global\""))
        assertTrue(body.contains("category=\"profile\""))
        assertTrue(body.contains("category=\"comprehensive\""))
    }

    private fun assertStandardEntries(preset: TavernPreset, disabled: Set<String>) {
        val standard = DefaultPresetFactory.create().entries
        val byId = preset.entries.associateBy { it.identifier }
        assertEquals(preset.entries.size, byId.size, "条目标识必须唯一")
        assertEquals(preset.entries.indices.toList(), preset.entries.map { it.entryIndex })
        assertEquals(
            DefaultPresetFactory.DEFAULT_ORDER,
            preset.entries.filter { it.identifier in DefaultPresetFactory.DEFAULT_ORDER }.map { it.identifier },
        )
        standard.forEach { expected ->
            val actual = byId.getValue(expected.identifier)
            assertEquals(
                expected.copy(entryIndex = actual.entryIndex, enabled = expected.enabled && expected.identifier !in disabled),
                actual,
                "标准条目的宏、角色、marker、挂载和内容必须完整保留：${expected.identifier}",
            )
        }
        assertEquals(DefaultPresetFactory.STRUCTURAL_MARKERS, preset.entries.filter { it.marker }.map { it.identifier }.toSet())
        preset.entries.filterNot { it.identifier in DefaultPresetFactory.DEFAULT_ORDER }.forEach { entry ->
            assertTrue(entry.enabled && entry.mounted && entry.systemPrompt && entry.role == "system" && !entry.marker)
        }
    }

    private val TOOL_NAME_MARKERS = listOf("workenv_", "todo_", "search_tools", "memory_read")
}
