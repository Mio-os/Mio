package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.domain.prompt.worldbook.DepthGroup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 预设展开行为测试：槽位双条件回退、同位深度组保序、内置默认预设开箱即用验收。
class PresetExpanderBehaviorTest {

    @Test
    fun `slot lookup needs marker and key both present`() {
        // marker=false 的槽位标识符 → 用自有 content（Python `p.get('marker') and i in SLOT`）
        val plain = pe(0, "charDescription", content = "自有描述")
        assertEquals("自有描述", PresetExpander.expand(listOf(plain),
            mapOf("charDescription" to "槽位描述"), emptyList()).msgs.single().content)
        // marker=true 但槽位缺键（jailbreak 未被卡覆盖时）→ 回落预设自带词
        val jb = pe(1, "jailbreak", content = "预设越狱词", marker = true)
        assertEquals("预设越狱词",
            PresetExpander.expand(listOf(jb), emptyMap(), emptyList()).msgs.single().content)
        assertEquals("卡覆盖越狱词", PresetExpander.expand(listOf(jb),
            mapOf("jailbreak" to "卡覆盖越狱词"), emptyList()).msgs.single().content)
    }

    @Test
    fun `depth groups at same position keep incoming order`() {
        val g1 = DepthGroup(depth = 5, role = 0, entries = emptyList(), content = "组一")
        val g2 = DepthGroup(depth = 5, role = 2, entries = emptyList(), content = "组二")
        val r = PresetExpander.expand(listOf(pe(0, "chatHistory", marker = true)),
            emptyMap(), listOf(PresetExpander.ChatHistoryLine("user", "历史")),
            listOf(g1, g2))
        // depth5 > 历史 1 条 → 全钳到 pos0，按传入顺序连发后再跟历史
        assertEquals(listOf("WIDepth·d5", "WIDepth·d5", "chatHistory·user"),
            r.msgs.map { it.slot })
        assertEquals(listOf("system", "assistant", "user"), r.msgs.map { it.role })
    }

    @Test
    fun `default preset is usable out of the box`() {
        val preset = DefaultPresetFactory.create()
        assertEquals(DefaultPresetFactory.DEFAULT_PRESET_ID, preset.id)
        assertEquals(DefaultPresetFactory.DEFAULT_ORDER,
            preset.entries.map { it.identifier })
        // genUi（Gen-UI）同 enhanceDefinitions 默认关（2026-11-12 A2UI 迁入，方案档案 D5）
        assertEquals(listOf("enhanceDefinitions", "genUi"),
            preset.entries.filter { !it.enabled }.map { it.identifier })
        val slots = mapOf(
            "worldInfoBefore" to "世界书前置", "worldInfoAfter" to "",
            "main" to "应被忽略")
        val r = PresetExpander.expand(preset.entries, slots,
            listOf(PresetExpander.ChatHistoryLine("user", "你好")))
        // main/jailbreak 默认内容已空（2026-11-11 卡字段指令宏站位退役）→ SKIP_EMPTY 不占位；
        // worldInfoAfter 槽位空；enhanceDefinitions 停用；nsfw 空内容
        assertEquals(listOf("worldInfoBefore", "personaDescription",
            "charDescription", "charPersonality", "scenario", "dialogueExamples",
            "chatHistory·user"),
            r.msgs.map { it.slot })
        assertEquals("世界书前置", r.msgs.first().content)
        assertEquals("{{description}}", r.msgs.first { it.slot == "charDescription" }.content)
        fun resOf(id: String) = r.trace.first { it.identifier == id }.result
        assertEquals(PresetExpander.SKIP_EMPTY, resOf("main"))
        assertEquals("OK role=system 11字符", resOf("personaDescription"))
        assertEquals("OK role=system 15字符", resOf("charDescription"))
        assertEquals("OK role=system 15字符", resOf("charPersonality"))
        assertEquals("OK role=system 12字符", resOf("scenario"))
        assertEquals("OK role=system 18字符", resOf("dialogueExamples"))
        assertEquals(PresetExpander.SKIP_EMPTY, resOf("jailbreak"))
        assertEquals(PresetExpander.SKIP_SLOT_EMPTY, resOf("worldInfoAfter"))
        assertEquals(PresetExpander.SKIP_DISABLED, resOf("enhanceDefinitions"))
        assertEquals(PresetExpander.SKIP_EMPTY, resOf("nsfw"))
        assertEquals("展开·user 2字符", resOf("chatHistory"))
    }
}