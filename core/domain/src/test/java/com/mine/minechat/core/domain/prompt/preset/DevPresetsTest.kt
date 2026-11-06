package com.mine.minechat.core.domain.prompt.preset

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 开发预设结构单测：条目面 / 盒子只三 / 宏站位 / 内置守卫（systemPrompt 全真 = 不可卸载删除）
class DevPresetsTest {

    @Test
    fun `dsh preset structure`() {
        val p = DevPresets.createDsh()
        assertEquals("DSH 开发预设", p.name)
        assertEquals(
            listOf(
                "main", "worldInfoBefore", "personaDescription", "charDescription",
                "dshTools", "dshPlan", "dshContext", "worldInfoAfter", "chatHistory",
            ),
            p.entries.map { it.identifier },
        )
        // 盒子只三：世界书两槽 + 聊天历史
        assertEquals(
            listOf("worldInfoBefore", "worldInfoAfter", "chatHistory"),
            p.entries.filter { it.marker }.map { it.identifier },
        )
        assertEquals("{{persona}}", p.entries.first { it.identifier == "personaDescription" }.content)
        assertEquals("{{description}}", p.entries.first { it.identifier == "charDescription" }.content)
        assertTrue(p.entries.all { it.enabled && it.systemPrompt && it.role == "system" })
        assertTrue(p.entries.first { it.identifier == "main" }.content.contains("DSH discipline"))
        assertTrue(p.entries.first { it.identifier == "dshTools" }.content.contains("workenv_bg_run"))
    }

    @Test
    fun `zcode preset structure`() {
        val p = DevPresets.createZcode()
        assertEquals("ZCode 开发预设", p.name)
        assertEquals(
            listOf(
                "main", "worldInfoBefore", "personaDescription", "charDescription",
                "zcodeBehavior", "zcodeContext", "worldInfoAfter", "chatHistory",
            ),
            p.entries.map { it.identifier },
        )
        assertEquals(
            listOf("worldInfoBefore", "worldInfoAfter", "chatHistory"),
            p.entries.filter { it.marker }.map { it.identifier },
        )
        assertTrue(p.entries.all { it.enabled && it.systemPrompt && it.role == "system" })
        assertTrue(p.entries.first { it.identifier == "main" }.content.contains("interactive agent"))
        assertTrue(p.entries.first { it.identifier == "zcodeBehavior" }.content.contains("surrounding code"))
    }
}
