package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.model.PresetEntry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 预设展开行为测试：槽位双条件回退、自定义条目深度注入保序、内置默认预设开箱即用验收。
class PresetExpanderBehaviorTest {

    @Test
    fun `plain and marker entries expand directly from entry content`() {
        val plain = pe(0, "charDescription", content = "自有描述")
        assertEquals("自有描述", PresetExpander.expand(listOf(plain), emptyList()).msgs.single().content)
        val jb = pe(1, "jailbreak", content = "预设尾注")
        assertEquals("预设尾注", PresetExpander.expand(listOf(jb), emptyList()).msgs.single().content)
    }

    @Test
    fun `depth injected preset entries clamp and keep order`() {
        val d1 = PresetEntry(
            entryIndex = 1, identifier = "d1", role = "system", content = "组一",
            injectionPosition = 1, injectionDepth = 5,
        )
        val d2 = PresetEntry(
            entryIndex = 2, identifier = "d2", role = "assistant", content = "组二",
            injectionPosition = 1, injectionDepth = 5,
        )
        val r = PresetExpander.expand(
            listOf(pe(0, "chatHistory", marker = true), d1, d2),
            listOf(PresetExpander.ChatHistoryLine("user", "历史")),
        )
        assertEquals(listOf("d1·d5", "d2·d5", "chatHistory·user"), r.msgs.map { it.slot })
        assertEquals(listOf("system", "assistant", "user"), r.msgs.map { it.role })
    }

    @Test
    fun `default preset is usable out of the box`() {
        val preset = DefaultPresetFactory.create()
        assertEquals(DefaultPresetFactory.DEFAULT_PRESET_ID, preset.id)
        assertEquals(DefaultPresetFactory.DEFAULT_ORDER, preset.entries.map { it.identifier })
        assertEquals(
            listOf("genUi", "pluginDev"),
            preset.entries.filter { !it.enabled }.map { it.identifier },
        )
        val r = PresetExpander.expand(
            preset.entries,
            listOf(PresetExpander.ChatHistoryLine("user", "你好")),
        )
        assertEquals(
            listOf(
                "personaDescription",
                "charDescription",
                "charPersonality",
                "scenario",
                DefaultPresetFactory.ENTRY_USER_PROFILE,
                DefaultPresetFactory.ENTRY_LONG_TERM_MEMORY,
                DefaultPresetFactory.ENTRY_RUNTIME_CONTEXT,
                "dialogueExamples",
                "chatHistory·user",
            ),
            r.msgs.map { it.slot },
        )
        assertEquals("{{description}}", r.msgs.first { it.slot == "charDescription" }.content)
        fun resOf(id: String) = r.trace.first { it.identifier == id }.result
        assertEquals(PresetExpander.SKIP_EMPTY, resOf("main"))
        assertEquals("OK role=system 11字符", resOf("personaDescription"))
        assertEquals("OK role=system 15字符", resOf("charDescription"))
        assertEquals("OK role=system 15字符", resOf("charPersonality"))
        assertEquals("OK role=system 12字符", resOf("scenario"))
        assertEquals("OK role=system 18字符", resOf("dialogueExamples"))
        assertEquals(PresetExpander.SKIP_EMPTY, resOf("jailbreak"))
        assertEquals(PresetExpander.SKIP_DISABLED, resOf("genUi"))
        assertEquals(PresetExpander.SKIP_DISABLED, resOf("pluginDev"))
        assertEquals("展开·user 2字符", resOf("chatHistory"))
    }
}