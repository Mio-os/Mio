package com.mine.minechat.core.domain.prompt.preset

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 开发预设结构单测：条目面 / 盒子只三 / 宏站位 / 内置守卫（systemPrompt 全真 = 不可卸载删除）
class DevPresetsTest {

    @Test
    fun `zcode preset structure`() {
        val p = DevPresets.createZcode()
        assertEquals("ZCode 开发预设", p.name)
        assertEquals(
            listOf(
                "main", "worldInfoBefore", "personaDescription", "charDescription",
                "zcodeBehavior", "zcodeTools", "zcodeContext", "worldInfoAfter",
                "workenvEnvironment", "workenvInstructions", "workenvSkills", "chatHistory",
            ),
            p.entries.map { it.identifier },
        )
        // 盒子只三：世界书两槽 + 聊天历史
        assertEquals(
            listOf("worldInfoBefore", "worldInfoAfter", "chatHistory"),
            p.entries.filter { it.marker }.map { it.identifier },
        )
        assertTrue(p.entries.all { it.enabled && it.systemPrompt && it.role == "system" })
        assertTrue(p.entries.first { it.identifier == "main" }.content.contains("interactive agent"))
        assertTrue(p.entries.first { it.identifier == "zcodeBehavior" }.content.contains("surrounding code"))
    }

    // 工具纪律每条能力指引都必须过 {{hasTool}} 门禁（查证式声明：工具不在本步工具表里就不说这一句）
    @Test
    fun `zcode tool discipline is fully gated`() {
        val tools = DevPresets.createZcode().entries.first { it.identifier == "zcodeTools" }.content
        listOf("workenv_read_file", "workenv_glob", "workenv_bg_run", "todo_write", "search_tools")
            .forEach { name -> assertTrue(tools.contains("{{hasTool::$name}}"), "门禁缺失：$name") }
        // 指名工具的行必须带门禁（否则工具改名 / 组被关时会静默过期成假声明）
        val ungated = tools.lines()
            .filter { line -> TOOL_NAME_MARKERS.any { line.contains(it) } }
            .filterNot { it.contains("{{hasTool::") }
        assertTrue(ungated.isEmpty(), "存在未过门禁的工具指名：$ungated")
    }

    private val TOOL_NAME_MARKERS = listOf("workenv_", "todo_", "search_tools")
}
