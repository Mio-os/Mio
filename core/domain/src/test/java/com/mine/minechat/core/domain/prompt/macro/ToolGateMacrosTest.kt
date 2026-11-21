package com.mine.minechat.core.domain.prompt.macro

import com.mine.minechat.core.domain.prompt.memory.MemoryPools
import kotlin.test.Test
import kotlin.test.assertEquals

// 工具门禁宏（{{hasTool::*}}，MineChat 原生扩展 2026-11-14）单测：
// 取值只出布尔、大小写不敏感、未接线恒假、与 {{if}} 组合的整段门禁行为。
class ToolGateMacrosTest {

    private fun resolver(vararg names: String) = TavernMacroResolver(
        context = MacroContext(user = "U", char = "C", toolNames = names.toSet()),
    )

    @Test
    fun presentToolIsTruthy() {
        assertEquals("true", resolver("workenv_glob").apply("{{hasTool::workenv_glob}}"))
    }

    @Test
    fun absentToolIsEmptyString() {
        // 注册了宏 ⇒ 绝不保留 {{hasTool::…}} 原文（不泄漏宏语法），且值是假值
        assertEquals("", resolver("todo_write").apply("{{hasTool::workenv_glob}}"))
        assertEquals("A--B", resolver().apply("A-{{hasTool::workenv_glob}}-B"))
    }

    @Test
    fun nameLookupIsCaseInsensitive() {
        // 注册表查找一律 trim + lowercase，门禁同律
        val r = resolver("workenv_glob")
        assertEquals("true", r.apply("{{hasTool::WORKENV_GLOB}}"))
        assertEquals("true", r.apply("{{hasTool:: workenv_glob }}"))
        assertEquals("true", r.apply("{{HASTOOL::workenv_glob}}"))
    }

    @Test
    fun noToolsWiredMeansAllGatesClosed() {
        // 未接线（单测 / 旧调用方 / 无工具表）= 空集 ⇒ 全关：宁可不声明，也不宣称一个没有的工具
        val r = TavernMacroResolver(context = MacroContext())
        assertEquals("", r.apply("{{hasTool::search_tools}}"))
    }

    @Test
    fun gatedParagraphCollapsesWhenToolAbsent() {
        // 真实形态：{{if::{{hasTool::x}}::…}} —— 工具在场留整句，不在场整段塌成空
        val text = "{{if::{{hasTool::todo_write}}::- Use todo_write for multi-step work.}}"
        assertEquals("- Use todo_write for multi-step work.", resolver("todo_write").apply(text))
        assertEquals("", resolver("workenv_glob").apply(text))
    }

    @Test
    fun gateOnlyEmitsTruthValueNeverToolText() {
        // 红线：门禁只给真值，不镜像工具名清单/schema —— 输出量恒等于 "true" 或 ""
        val r = resolver("workenv_glob", "workenv_grep", "todo_write")
        assertEquals("true", r.apply("{{hasTool::workenv_grep}}"))
        assertEquals("", r.apply("{{hasTool::present}}"))
    }

    @Test
    fun coexistWithOtherMacros() {
        // 加入工具门禁后不得与 {{input}} / 记忆六宏 / {{skill}} 互踩
        val r = TavernMacroResolver(
            context = MacroContext(
                user = "U", char = "C",
                input = "用户输入",
                memoryPools = MemoryPools(global = "全局综合"),
                skillCatalog = "· s：描述",
                toolNames = setOf("workenv_glob"),
            ),
        )
        assertEquals(
            "用户输入/全局综合/· s：描述/true",
            r.apply("{{input}}/{{memory_global}}/{{skill}}/{{hasTool::workenv_glob}}"),
        )
    }
}
