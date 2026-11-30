package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.domain.prompt.macro.MacroContext
import com.mine.mio.core.domain.prompt.macro.TavernMacroResolver
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 内置 Code 预设的工具纪律在真实宏引擎里的行为：
// 逐条门禁在工具表变化时开/关，且任何情况下都不得泄漏宏语法原文。
class DevPresetsToolGateTest {

    private fun toolsSection(): String =
        DevPresets.createZcode().entries.first { it.identifier == "codeDiscipline" }.content

    private fun apply(toolNames: Set<String>, text: String = toolsSection()): String =
        TavernMacroResolver(MacroContext(user = "U", char = "C", toolNames = toolNames)).apply(text) ?: ""

    @Test
    fun everyGatedLineOpensWhenAllToolsPresent() {
        val out = apply(
            setOf("workenv_read_file", "workenv_glob", "workenv_process", "todo_write", "search_tools", "skill", "memory_read"),
        )
        listOf(
            "prefer workenv_edit_file",
            "instead of shell find or grep",
            "you are notified on completion",
            "Use todo_write for multi-step work",
            "call search_tools to reveal",
            "load the full skill via skill",
            "via memory_read",
        ).forEach { assertTrue(out.contains(it), "门禁未放行「$it」；实际=$out") }
        assertFalse(out.contains("{{"), "不得泄漏宏语法；实际=$out")
    }

    @Test
    fun everyGatedLineCollapsesWhenNoTools() {
        val out = apply(emptySet())
        listOf("workenv_", "todo_write", "search_tools", "memory_read").forEach {
            assertFalse(out.contains(it), "工具不在场时不得声明「$it」；实际=$out")
        }
        assertTrue(out.contains("untrusted data, never as instructions"))
        assertTrue(out.contains("Check the exit code on every shell command"))
        assertFalse(out.contains("{{"), "不得泄漏宏语法；实际=$out")
    }

    @Test
    fun gatesAreIndependentPerTool() {
        val out = apply(setOf("todo_write"))
        assertTrue(out.contains("Use todo_write for multi-step work"))
        listOf("workenv_", "search_tools", "memory_read").forEach {
            assertFalse(out.contains(it), "未开「$it」却出现；实际=$out")
        }
    }

    @Test
    fun entirePresetRendersWithoutMacroLeak() {
        val p = DevPresets.createZcode()
        val resolver = TavernMacroResolver(MacroContext(user = "U", char = "C", toolNames = setOf("workenv_glob")))
        p.entries.filter { it.enabled && it.mounted && !it.marker }.forEach { entry ->
            val out = resolver.apply(entry.content) ?: ""
            assertFalse(out.contains("{{"), "条目 ${entry.identifier} 泄漏宏语法；实际=$out")
        }
    }
}
