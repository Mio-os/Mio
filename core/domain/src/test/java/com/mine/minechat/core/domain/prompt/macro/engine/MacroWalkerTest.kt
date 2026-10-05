package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Walker 机制单测（方案 §6 阶段 3 / §10.5①）：scoped 配对与内容求值、# 保留空白、
 * 嵌套深度配对、未匹配闭合保原文、不完整宏展平（嵌套完整宏仍求值）、参数由内向外求值、
 * delayArgResolution 原文参数。均经完整 evaluate 管线以注册宏驱动（同构复刻 ST e2e 意图；
 * 借用的 4 例期望值为 golden 收割原文，见各断言注释，零手推）。
 */
class MacroWalkerTest {

    private fun evaluate(input: String, registry: MacroRegistry): Pair<String, CollectingMacroLog> {
        val log = CollectingMacroLog()
        val env = MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = input))
        return MacroEngine(registry).evaluate(input, env, log = log) to log
    }

    /** wrap = 恰 1 参（可接 scoped 内容）；up = 1 参大写。 */
    private fun registry(
        wrapHandler: MacroHandler = { it.unnamedArgs[0] },
    ): MacroRegistry = MacroRegistry().apply {
        registerMacro("wrap", MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(1), handler = wrapHandler))
        registerMacro("up", MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(1), handler = { it.unnamedArgs[0].uppercase() }))
    }

    // ---- 参数求值 ----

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

    // ---- scoped 配对 ----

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
        // 借自 golden 'Macro flags'：'should keep unmatched closing block macro as raw text'（{{/unknown}} 收割值）
        assertEquals("{{/unknown}}", evaluate("{{/unknown}}", registry()).first)
        // 借自同套件 'for existing macro'（原例 {{/user}} → 此处已注册 wrap 同构）
        assertEquals("{{/wrap}}", evaluate("{{/wrap}}", registry()).first)
        assertEquals("x{{/wrap}}y", evaluate("x{{/wrap}}y", registry()).first)
    }

    @Test
    fun macroNotAcceptingScopedContentDoesNotPair() {
        val registry = MacroRegistry().apply {
            registerMacro("zero", MacroDefinitionOptions(handler = { "Z" }))
        }
        // zero 不能接 scoped 内容（0+1 > maxArgs=0）→ ST :1181-1189 开闭**两侧均 keepRaw**（不求值不配对）
        assertEquals("{{zero}}{{/zero}}", evaluate("{{zero}}{{/zero}}", registry).first)
        // 对照：无同名闭合时 zero 正常求值
        assertEquals("Z", evaluate("{{zero}}", registry).first)
    }

    // ---- 不完整宏展平（阶段 2 parser 降级 + 阶段 3 flattenIncompleteMacro）----

    @Test
    fun incompleteMacroFlattensButNestedStillEvaluates() {
        // 外层缺闭合 → 降纯文本；嵌套完整宏仍求值（§10.5① 展平语义；golden 'Unknown macros' 原则的不完整形态）
        assertEquals("{{wrap::AB", evaluate("{{wrap::{{up::ab}}", registry()).first)
    }

    @Test
    fun danglingMacroStartIsPlainText() {
        // 两例借自 golden 'Bracket handling around macros'（零宏依赖收割值，零手推）：
        // 'should treat unterminated macro with identifier at end of input as plain text'
        assertEquals("Test {{ hehe", evaluate("Test {{ hehe", MacroRegistry()).first)
        // 'should treat unterminated macro in the middle of the string as plain text'
        assertEquals("Before {{ hehe After", evaluate("Before {{ hehe After", MacroRegistry()).first)
    }
}
