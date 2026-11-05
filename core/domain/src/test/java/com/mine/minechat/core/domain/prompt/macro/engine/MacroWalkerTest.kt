package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals

// Walker 机制单测：scoped 配对、参数求值、未匹配闭合保留原文、不完整宏展平，均经完整 evaluate 管线驱动。
class MacroWalkerTest {

    private fun evaluate(input: String, registry: MacroRegistry): Pair<String, CollectingMacroLog> {
        val log = CollectingMacroLog()
        val env = MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = input))
        return MacroEngine(registry).evaluate(input, env, log = log) to log
    }

    // wrap = 恰 1 参（可接 scoped 内容）；up = 1 参大写。
    private fun registry(
        wrapHandler: MacroHandler = { it.unnamedArgs[0] },
    ): MacroRegistry = MacroRegistry().apply {
        registerMacro("wrap", MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(1), handler = wrapHandler))
        registerMacro("up", MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(1), handler = { it.unnamedArgs[0].uppercase() }))
    }

    // 参数求值

    @Test
    fun nestedArgsEvaluateInsideOut() {
        val (out, log) = evaluate("{{wrap::{{up::ab}}}}", registry())
        assertEquals("AB", out) // 内层先求值，结果作为外层参数
        assertEquals(emptyList(), log.entries)
    }

    @Test
    fun multipleNestedArgsIndependent() {
        assertEquals("[AB|CD]", evaluate("{{join::{{up::ab}}::{{up::cd}}}}", MacroRegistry().apply {
            registerMacro("join", MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(2), handler = { "[${it.unnamedArgs[0]}|${it.unnamedArgs[1]}]" }))
            registerMacro("up", MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(1), handler = { it.unnamedArgs[0].uppercase() }))
        }).first)
    }

    @Test
    fun delayedArgsStayRaw() {
        val registry = MacroRegistry().apply {
            registerMacro("d", MacroDefinitionOptions(
                unnamedArgs = UnnamedArgsCount(1),
                delayArgResolution = true,
                handler = { it.args[0] }, // ST delayArgResolution：args 即原文（嵌套宏未求值）
            ))
            registerMacro("up", MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(1), handler = { it.unnamedArgs[0].uppercase() }))
        }
        assertEquals("{{up::ab}}", evaluate("{{d::{{up::ab}}}}", registry).first)
    }

    // scoped 配对

    @Test
    fun scopedContentAutoTrimmed() {
        assertEquals("hello", evaluate("{{wrap}}  hello  {{/wrap}}", registry()).first)
    }

    @Test
    fun scopedContentDedented() {
        assertEquals("a\n  b", evaluate("{{wrap}}\n    a\n      b\n{{/wrap}}", registry()).first)
    }

    @Test
    fun preserveWhitespaceFlagSkipsTrim() {
        // # 标志（ST MacroFlags PRESERVE_WHITESPACE）→ scoped 内容不经 trimScopedContent
        assertEquals("\n  x\n", evaluate("{{#wrap}}\n  x\n{{/wrap}}", registry()).first)
    }

    @Test
    fun scopedContentEvaluatesMacros() {
        assertEquals("aBc", evaluate("{{wrap}}a{{up::b}}c{{/wrap}}", registry()).first)
    }

    @Test
    fun nestedScopesPairByDepth() {
        assertEquals("inner", evaluate("{{wrap}}{{wrap}}inner{{/wrap}}{{/wrap}}", registry()).first)
    }

    @Test
    fun scopedHandlerSeesIsScoped() {
        val registry = registry(wrapHandler = { "${it.isScoped}:${it.unnamedArgs[0]}" })
        assertEquals("true:x", evaluate("{{wrap}}x{{/wrap}}", registry).first)
        assertEquals("false:y", evaluate("{{wrap::y}}", registry).first) // 普通参数调用非 scoped
    }

    @Test
    fun unmatchedClosingKeptRaw() {
        assertEquals("{{/unknown}}", evaluate("{{/unknown}}", registry()).first)
        assertEquals("{{/wrap}}", evaluate("{{/wrap}}", registry()).first)
        assertEquals("x{{/wrap}}y", evaluate("x{{/wrap}}y", registry()).first)
    }

    @Test
    fun macroNotAcceptingScopedContentDoesNotPair() {
        val registry = MacroRegistry().apply {
            registerMacro("zero", MacroDefinitionOptions(handler = { "Z" }))
        }
        // zero 不接 scoped 内容 → 开闭两侧均 keepRaw（不求值不配对）
        assertEquals("{{zero}}{{/zero}}", evaluate("{{zero}}{{/zero}}", registry).first)
        // 对照：无同名闭合时 zero 正常求值
        assertEquals("Z", evaluate("{{zero}}", registry).first)
    }

    // 不完整宏展平

    @Test
    fun incompleteMacroFlattensButNestedStillEvaluates() {
        // 外层缺闭合 → 降纯文本；嵌套完整宏仍求值
        assertEquals("{{wrap::AB", evaluate("{{wrap::{{up::ab}}", registry()).first)
    }

    @Test
    fun danglingMacroStartIsPlainText() {
        // 未终结宏按纯文本处理
        assertEquals("Test {{ hehe", evaluate("Test {{ hehe", MacroRegistry()).first)
        assertEquals("Before {{ hehe After", evaluate("Before {{ hehe After", MacroRegistry()).first)
    }
}
