package com.mine.mio.core.model.observability

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class FlowTelemetryTest {

    @Test
    fun `正反例：2A 新工具名遥测分类与 Rust classify_tool_sub_target 一致且已退役旧名不命中`() {
        // 1. 新短名文件与终端工具（workspace 组）
        assertEquals("workspace.shell", classifyToolSubTarget("shell"))
        listOf(
            "list_files", "read_file", "write_file", "edit_file",
            "glob", "grep", "delete_file", "move_file", "apply_patch",
        ).forEach { name ->
            assertEquals("workspace.file", classifyToolSubTarget(name), "expected workspace.file for $name")
        }

        // 2. google_images 绝不被 creation 劫持
        assertEquals("web_search", classifyToolSubTarget("google_images"))
        assertNotEquals("creation", classifyToolSubTarget("google_images"))
        assertEquals("web_search", classifyToolSubTarget("google_search"))
        assertEquals("web_search", classifyToolSubTarget("web_fetch"))

        // 3. knowledge_search 归类 knowledge
        assertEquals("knowledge", classifyToolSubTarget("knowledge_search"))

        // 4. agent_* 与 code_exec 归类 subagent
        listOf("agent_run", "agent_list", "agent_send", "agent_interrupt", "code_exec").forEach { name ->
            assertEquals("subagent", classifyToolSubTarget(name), "expected subagent for $name")
        }

        // 5. media_* 归类 creation
        listOf("media_generate_image", "media_generate_image_advanced", "media_generate_video").forEach { name ->
            assertEquals("creation", classifyToolSubTarget(name), "expected creation for $name")
        }

        // 6. device_* / mobile_* / android_* / browser_* / memory_* / mcp / plugin / 其他工具
        listOf(
            "device_observe", "device_screenshot", "device_act",
            "device_touch", "device_wait", "device_apps", "device_clipboard",
        ).forEach { name ->
            assertEquals("device.desktop", classifyToolSubTarget(name), "expected device.desktop for $name")
        }
        assertEquals("device.mobile", classifyToolSubTarget("mobile_shell"))
        assertEquals("device.mobile", classifyToolSubTarget("android_shell"))
        assertEquals("browser.cdp", classifyToolSubTarget("browser_open"))
        assertEquals("memory", classifyToolSubTarget("memory_write"))
        assertEquals("mcp.github", classifyToolSubTarget("mcp__github__list_issues"))
        assertEquals("plugin.weather", classifyToolSubTarget("plugin_weather_ping"))
        assertEquals("tool.todo_write", classifyToolSubTarget("todo_write"))
        assertEquals("tool.job_input", classifyToolSubTarget("job_input"))
        assertEquals("tool.unknown", classifyToolSubTarget("   "))

        // 负向：已退役旧名不再被硬编码映射表命中
        assertEquals("tool.legacy_read_file", classifyToolSubTarget("legacy_read_file"))
        assertEquals("tool.search_knowledge", classifyToolSubTarget("search_knowledge"))
        assertEquals("tool.url_content", classifyToolSubTarget("url_content"))
        assertEquals("tool.moegirl_search", classifyToolSubTarget("moegirl_search"))
        assertEquals("tool.hanime_search", classifyToolSubTarget("hanime_search"))
        assertEquals("tool.vercel_deepseek_search", classifyToolSubTarget("vercel_deepseek_search"))
    }
}
