package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.domain.prompt.worldbook.DepthGroup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 预设展开的行为测试：marker ∧ 槽位双条件的槽位回退、同位深度组保序、
 * 内置默认预设「开箱即用」验收。golden 已覆盖的展开矩阵这里不重复。
 */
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
        assertEquals(listOf("enhanceDefinitions"),
            preset.entries.filter { !it.enabled }.map { it.identifier })
        val slots = mapOf(
            "worldInfoBefore" to "世界书前置", "worldInfoAfter" to "",
            "charDescription" to "卡描述", "charPersonality" to "卡性格",
            "scenario" to "", "personaDescription" to "",
            "dialogueExamples" to "示例", "main" to "应被忽略")
        val r = PresetExpander.expand(preset.entries, slots,
            listOf(PresetExpander.ChatHistoryLine("user", "你好")))
        // main marker=false → 自有引导词（槽位 main 键被无视）；jailbreak/nsfw 空内容；
        // personaDescription/scenario/worldInfoAfter 槽位空；enhanceDefinitions 停用
        assertEquals(listOf("main", "worldInfoBefore", "charDescription",
            "charPersonality", "dialogueExamples", "chatHistory·user"),
            r.msgs.map { it.slot })
        assertTrue(r.msgs.first().content.startsWith("Write "))
        fun resOf(id: String) = r.trace.first { it.identifier == id }.result
        assertEquals("OK role=system 3字符", resOf("charDescription"))
        assertEquals(PresetExpander.SKIP_SLOT_EMPTY, resOf("personaDescription"))
        assertEquals(PresetExpander.SKIP_SLOT_EMPTY, resOf("scenario"))
        assertEquals(PresetExpander.SKIP_SLOT_EMPTY, resOf("worldInfoAfter"))
        assertEquals(PresetExpander.SKIP_DISABLED, resOf("enhanceDefinitions"))
        assertEquals(PresetExpander.SKIP_EMPTY, resOf("nsfw"))
        assertEquals(PresetExpander.SKIP_EMPTY, resOf("jailbreak"))
        assertEquals("展开·user 2字符", resOf("chatHistory"))
    }
}