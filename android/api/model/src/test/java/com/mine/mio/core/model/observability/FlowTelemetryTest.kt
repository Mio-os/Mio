package com.mine.mio.core.model.observability

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class FlowTelemetryTest {

    @Test
    fun `正反例：修复 5 项工具遥测误分类并保持与 Rust classify_tool_sub_target 逐字一致`() {
        // 1. device_adb_shell / mobile_shell / android_shell 绝不被 workenv.shell 劫持
        assertEquals("device.desktop", classifyToolSubTarget("device_adb_shell"))
        assertNotEquals("workenv.shell", classifyToolSubTarget("device_adb_shell"))
        assertEquals("device.mobile", classifyToolSubTarget("mobile_shell"))
        assertEquals("device.mobile", classifyToolSubTarget("android_shell"))

        // 2. google_images 绝不被 creation 劫持
        assertEquals("web_search", classifyToolSubTarget("google_images"))
        assertNotEquals("creation", classifyToolSubTarget("google_images"))
        assertEquals("web_search", classifyToolSubTarget("google_search"))

        // 3. search_knowledge 归类 knowledge
        assertEquals("knowledge", classifyToolSubTarget("search_knowledge"))

        // 4. agent_* 与 code_exec 归类 subagent
        listOf("agent_run", "agent_list", "agent_send", "agent_interrupt", "code_exec").forEach { name ->
            assertEquals("subagent", classifyToolSubTarget(name), "expected subagent for $name")
        }

        // 5. url_content 归类 web_search
        assertEquals("web_search", classifyToolSubTarget("url_content"))

        // 标准主干工具与边界空串
        assertEquals("workenv.shell", classifyToolSubTarget("workenv_shell"))
        assertEquals("workenv.file", classifyToolSubTarget("workenv_read_file"))
        assertEquals("browser.cdp", classifyToolSubTarget("browser_open"))
        assertEquals("memory", classifyToolSubTarget("memory_write"))
        assertEquals("creation", classifyToolSubTarget("generate_image"))
        assertEquals("creation", classifyToolSubTarget("generate_video"))
        assertEquals("mcp.github", classifyToolSubTarget("mcp__github__list_issues"))
        assertEquals("plugin.weather", classifyToolSubTarget("plugin_weather_ping"))
        assertEquals("tool.todo_write", classifyToolSubTarget("todo_write"))
        assertEquals("tool.unknown", classifyToolSubTarget("   "))
    }
}
