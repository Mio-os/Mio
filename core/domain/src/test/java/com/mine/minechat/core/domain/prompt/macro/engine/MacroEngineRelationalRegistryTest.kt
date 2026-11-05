package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// 关系型移植：list 边界 / Type validation / Macro flags / Scoped macros 共 11 例（期望输出与 warning 条数均为收割证据）。
// 每测在新鲜 builtinRegistry 上 registerMacro，替代 ST 全局注册表上的临时宏。
class MacroEngineRelationalRegistryTest {

    private fun emptyContentEnv() = MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = ""))

    // Arity errors：list 边界

    @Test
    fun listBoundedMacroOutsideBoundsStaysRawWithTwoWarnings() {
        val registry = RelationalHarness.builtinRegistry()
        registry.registerMacro("test-list-bounds", MacroDefinitionOptions(
            unnamedArgs = UnnamedArgsCount(1),
            list = MacroListSpec(min = 1, max = 2),
            handler = { ctx -> (ctx.unnamedArgs + ctx.list.orEmpty()).joinToString("|") },
        ))
        // 第一处 list 不足（仅必需参数）、第二处 list 超限（必需 + 3 个 list 项）
        val input = "A {{test-list-bounds::base}} B {{test-list-bounds::base::x::y::z}}"
        val log = CollectingMacroLog()
        val output = RelationalHarness.evaluateWithEngine(input, registry, log).first
        assertEquals(input, output)
        assertEquals(
            2,
            RelationalHarness.warningsContaining(log, "Macro \"test-list-bounds\"", "unnamed arguments").size,
        )
    }

    // Type validation

    private fun intMacroDef(strictArgs: Boolean) = MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "value", type = listOf(MacroValueType.INTEGER)))),
        strictArgs = strictArgs,
        handler = { "#${it.unnamedArgs[0]}#" },
    )

    @Test
    fun strictTypedMacroWithInvalidArgStaysRawWithWarning() {
        val registry = RelationalHarness.builtinRegistry()
        registry.registerMacro("test-int-strict", intMacroDef(strictArgs = true))
        val input = "Value: {{test-int-strict::abc}}"
        val log = CollectingMacroLog()
        val output = RelationalHarness.evaluateWithEngine(input, registry, log).first
        assertEquals(input, output)
        assertTrue(
            RelationalHarness.warningsContaining(log, "Macro \"test-int-strict\"", "expected type integer").isNotEmpty(),
        )
    }

    @Test
    fun nonStrictTypedMacroWithInvalidArgResolvesWithWarning() {
        val registry = RelationalHarness.builtinRegistry()
        registry.registerMacro("test-int-nonstrict", intMacroDef(strictArgs = false))
        val input = "Value: {{test-int-nonstrict::abc}}"
        val log = CollectingMacroLog()
        val output = RelationalHarness.evaluateWithEngine(input, registry, log).first
        assertEquals("Value: #abc#", output)
        assertTrue(
            RelationalHarness.warningsContaining(log, "Macro \"test-int-nonstrict\"", "expected type integer").isNotEmpty(),
        )
    }

    // Macro flags（{{/x}} 独立闭合保持原文的行为由 golden「Macro flags」套件覆盖）

    @Test
    fun flagsPassedToHandlerAsRawSymbols() {
        val registry = RelationalHarness.builtinRegistry()
        registry.registerMacro("test-flags", MacroDefinitionOptions(
            handler = { ctx -> "[${ctx.flags.raw.joinToString(",").ifEmpty { "none" }}]" }, // join(',') || 'none'
        ))
        val output = MacroEngine(registry).evaluate("{{test-flags}} / {{!test-flags}} / {{!?test-flags}}", emptyContentEnv())
        assertEquals("[none] / [!] / [!,?]", output)
    }

    @Test
    fun individualFlagsIdentifiedInHandler() {
        val registry = RelationalHarness.builtinRegistry()
        registry.registerMacro("test-flag-check", MacroDefinitionOptions(handler = { ctx ->
            buildList {
                if (ctx.flags.immediate) add("immediate")
                if (ctx.flags.delayed) add("delayed")
                if (ctx.flags.filter) add("filter")
                if (ctx.flags.closingBlock) add("closingBlock")
                if (ctx.flags.preserveWhitespace) add("preserveWhitespace")
            }.joinToString("+").ifEmpty { "noflags" }
        }))
        val engine = MacroEngine(registry)
        val env = emptyContentEnv()
        val results = listOf(
            "{{test-flag-check}}", "{{!test-flag-check}}", "{{?test-flag-check}}",
            "{{>test-flag-check}}", "{{#test-flag-check}}", "{{!?>test-flag-check}}",
        ).map { engine.evaluate(it, env) }
        assertEquals(
            "noflags | immediate | delayed | filter | preserveWhitespace | immediate+delayed+filter",
            results.joinToString(" | "),
        )
    }

    @Test
    fun multipleFlagsWithWhitespaceCountedInRaw() {
        val registry = RelationalHarness.builtinRegistry()
        registry.registerMacro("test-flags-ws", MacroDefinitionOptions(handler = { it.flags.raw.size.toString() }))
        val output = MacroEngine(registry).evaluate("{{ ! ? > test-flags-ws }}", emptyContentEnv())
        assertEquals("3", output)
    }

    // Scoped macros

    @Test
    fun scopedSyntaxEquivalentToInlineArguments() {
        val input1 = "{{setvar::myvar::test value}}{{getvar::myvar}}"
        val input2 = "{{setvar::myvar}}test value{{/setvar}}{{getvar::myvar}}"
        val output1 = RelationalHarness.evaluateWithEngine(input1).first
        val output2 = RelationalHarness.evaluateWithEngine(input2).first
        assertEquals(output1, output2)
        assertEquals("test value", output1) // 收割证据（md :278）：两形态均得 'test value'
    }

    private fun isScopedDef() = MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "content", type = listOf(MacroValueType.STRING)))),
        handler = { "isScoped:${it.isScoped}" },
    )

    @Test
    fun isScopedTrueForScopedInvocation() {
        val registry = RelationalHarness.builtinRegistry()
        registry.registerMacro("test-isscoped", isScopedDef())
        val output = MacroEngine(registry).evaluate("{{test-isscoped}}content{{/test-isscoped}}", emptyContentEnv())
        assertEquals("isScoped:true", output)
    }

    @Test
    fun isScopedFalseForInlineArgumentSyntax() {
        val registry = RelationalHarness.builtinRegistry()
        registry.registerMacro("test-isscoped", isScopedDef())
        val output = MacroEngine(registry).evaluate("{{test-isscoped::content}}", emptyContentEnv())
        assertEquals("isScoped:false", output)
    }

    @Test
    fun scopedMacroBelowMinimumArgsStaysRaw() {
        val registry = RelationalHarness.builtinRegistry()
        registry.registerMacro("test-3args", MacroDefinitionOptions(
            unnamedArgs = UnnamedArgsDefs(listOf(
                MacroUnnamedArgDef(name = "a"), MacroUnnamedArgDef(name = "b"), MacroUnnamedArgDef(name = "c"),
            )),
            handler = { ctx -> ctx.unnamedArgs.joinToString("-") }, // `${a}-${b}-${c}`；参数不足时不可达
        ))
        // 仅 2 个参数（1 内联 + 1 scoped），需要 3 → 保持原文
        val input = "{{test-3args::first}}second{{/test-3args}}"
        val output = MacroEngine(registry).evaluate(input, emptyContentEnv())
        assertEquals(input, output)
    }

    @Test
    fun innerMacrosEvaluatedBeforeOuterInScopedContent() {
        val registry = RelationalHarness.builtinRegistry()
        val evalOrder = mutableListOf<String>()
        registry.registerMacro("test-outer", MacroDefinitionOptions(
            unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "content", type = listOf(MacroValueType.STRING)))),
            handler = { ctx -> evalOrder += "outer"; "[outer:${ctx.unnamedArgs[0]}]" },
        ))
        registry.registerMacro("test-inner", MacroDefinitionOptions(handler = { evalOrder += "inner"; "INNER" }))
        val result = MacroEngine(registry).evaluate("{{test-outer}}before {{test-inner}} after{{/test-outer}}", emptyContentEnv())
        assertEquals("[outer:before INNER after]", result)
        assertEquals("inner,outer", evalOrder.joinToString(","))
    }
}
