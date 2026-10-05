package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 引擎门面单测（方案 §6 阶段 3）：evaluate 管线 / 前后处理器（ST core-macros 的
 * legacy-time-syntax、legacy-markers、unescape-braces、legacy-trim、cleanup-else-marker）/
 * resolveMacro 各出口 / normalizeMacroResult / trimScopedContent / 动态宏三形态 /
 * MacroExecutionContext 的 resolve、warn、postProcess、contextOffset 传递。
 * 逐字节 golden 对拍见 MacroEngineGoldenTest；此文件覆盖 harness 打不到的门面分支。
 */
class MacroEngineTest {

    private fun evaluate(
        input: String,
        registry: MacroRegistry = MacroRegistry(),
        rawEnv: MacroEnvRawContext = MacroEnvRawContext(content = input),
        contextOffset: Int = 0,
    ): Pair<String, CollectingMacroLog> {
        val log = CollectingMacroLog()
        val env = MacroEnvBuilder.buildFromRawEnv(rawEnv)
        return MacroEngine(registry).evaluate(input, env, contextOffset, log) to log
    }

    private fun options(handler: MacroHandler) = MacroDefinitionOptions(handler = handler)

    // ---- evaluate 管线 ----

    @Test
    fun emptyInputShortCircuits() {
        val (out, log) = evaluate("")
        assertEquals("", out)
        assertEquals(emptyList(), log.entries)
    }

    @Test
    fun plaintextPassesThrough() {
        assertEquals("Hello world, no macros here.", evaluate("Hello world, no macros here.").first)
    }

    // ---- 前处理器（ST core-macros p10/p20；定义未移植 → 转换结果以未注册原文形态可观测）----

    @Test
    fun legacyTimeSyntaxRewritten() {
        // {{time_UTC+2}} → {{time::UTC+2}}；time 定义属阶段 4 → 未注册保原文即证明改写发生
        assertEquals("Time: {{time::UTC+2}}", evaluate("Time: {{time_UTC+2}}").first)
        assertEquals("{{time::utc-10}}", evaluate("{{time_utc-10}}").first) // IGNORE_CASE，捕获组原样
    }

    @Test
    fun legacyMarkersRewritten() {
        val (out, _) = evaluate("Hello <USER>! <bot> <CHAR> <Group> <charifnotgroup>")
        assertEquals("Hello {{user}}! {{char}} {{char}} {{group}} {{charIfNotGroup}}", out)
    }

    // ---- 后处理器（ST p10/p20/p30）----

    @Test
    fun escapedBracesUnescaped() {
        assertEquals("a {b} c", evaluate("a \\{b\\} c").first)
    }

    @Test
    fun legacyTrimEatsSurroundingNewlines() {
        // 两例借自 golden 'Legacy compatibility'（收割值，零手推；{{trim}} 未注册 → 原文交由后处理消费）
        assertEquals("foobar", evaluate("foo\n\n{{trim}}\n\nbar").first)
        assertEquals("ABC", evaluate("A\n\n{{trim}}\n\nB\n\n{{trim}}\n\nC").first)
    }

    @Test
    fun elseMarkerStripped() {
        assertEquals("ab", evaluate("a${MacroEngine.ELSE_MARKER}b").first)
    }

    // ---- SOE 回归（阶段 6 Gate B 移植修复：java.util.regex 量词组按迭代递归 → 手写迭代等价）----

    @Test
    fun hugePlaintextRunDoesNotOverflowStack() {
        // 旧实现 Plaintext `(?:[^{]|\{(?!\{))+`：每消费一字符加深一层栈帧（Loop/Branch 递归），
        // 20 万字符纯文本连 -Xss64m 都溢；手写扫描后 O(1) 栈深
        val input = "a".repeat(200_000) + "{{nope}}"
        assertEquals(input, evaluate(input).first) // 纯文本原样 + 未注册宏保 raw
    }

    @Test
    fun hugeNewlineRunDoesNotOverflowStack() {
        // 旧实现 LEGACY_TRIM `(?:\r?\n)*`：每行加深一层，贪婪组先吞整段游程——无 {{trim}} 也溢
        val bare = "\n".repeat(200_000)
        assertEquals(bare, evaluate(bare).first)
        assertEquals("", evaluate("\n".repeat(100_000) + "{{trim}}").first) // 后向游程整段吞尽
    }

    @Test
    fun legacyTrimCrlfAndBareCrSemantics() {
        assertEquals("ab", evaluate("a\r\n\r\n{{trim}}\r\nb").first) // 两侧完整 \r\n 游程
        assertEquals("\r\r", evaluate("\r{{trim}}\r").first) // 裸 \r（后无 \n）不属游程
        assertEquals("\r", evaluate("{{trim}}\n\r{{trim}}").first) // 前向游程吞 \n 止于裸 \r；游程以匹配结束位为界
        assertEquals("xy", evaluate("x\n{{TRIM}}\ny").first) // IGNORE_CASE
    }

    // ---- resolveMacro 出口 ----

    @Test
    fun unregisteredMacroKeepsRawWithNestedEvaluated() {
        val registry = MacroRegistry()
        registry.registerMacro("ex", MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(1), handler = { "[${it.unnamedArgs[0]}]" }))
        // golden 'Unknown macros' 两例的机制（原例用 {{newline}}，属阶段 4 → 以注册宏同构复刻）
        assertEquals("Test: {{unknown::[x]}}", evaluate("Test: {{unknown::{{ex::x}}}}", registry).first)
        assertEquals("Test: {{unknown::my [x] example}}", evaluate("Test: {{unknown::my {{ex::x}} example}}", registry).first)
        assertEquals("{{a:}}", evaluate("{{a:}}", registry).first) // 空名宏 → raw（阶段 2 已验 args=[]）
    }

    @Test
    fun dynamicMacrosResolveThreeShapes() {
        val raw = MacroEnvRawContext(
            content = "",
            dynamicMacros = mapOf(
                "S" to DynamicMacroStringValue("v"), // 键 lowercase 化（builder），查找亦 lowercase
                "h" to DynamicMacroHandlerValue { "H" },
                "calc" to DynamicMacroOptionsValue(
                    MacroDefinitionOptions(
                        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "value", type = listOf(MacroValueType.INTEGER)))),
                        handler = { "#${it.unnamedArgs[0]}#" },
                    ),
                ),
            ),
        )
        assertEquals("v", evaluate("{{s}}", rawEnv = raw).first)
        assertEquals("v", evaluate("{{S}}", rawEnv = raw).first)
        assertEquals("H", evaluate("{{h}}", rawEnv = raw).first)
        assertEquals("#5#", evaluate("{{calc::5}}", rawEnv = raw).first) // golden 失败路径的 happy path 对照
    }

    @Test
    fun handlerErrorsKeepRawWithDistinctLogKinds() {
        val registry = MacroRegistry()
        registry.registerMacro("boom", options { throw RuntimeException("kaboom") })
        val (out1, log1) = evaluate("{{boom}}", registry)
        assertEquals("{{boom}}", out1)
        assertEquals(MacroLogKind.InternalError, log1.entries.single().kind)
        assertEquals("Macro \"boom\" internal execution error.", log1.entries.single().message)

        registry.registerMacro("soft", options { throw MacroRuntimeError("custom complaint") })
        val (out2, log2) = evaluate("{{soft}}", registry)
        assertEquals("{{soft}}", out2)
        assertEquals(MacroLogKind.RuntimeWarning, log2.entries.single().kind)
        assertEquals("custom complaint", log2.entries.single().message) // MacroRuntimeError.message 原样上日志
    }

    @Test
    fun postProcessAppliedPerMacroResultAndFailureContained() {
        val registry = MacroRegistry()
        registry.registerMacro("echo", MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(1), handler = { it.unnamedArgs[0] }))
        val upper = MacroEnvRawContext(content = "", postProcessFn = { it.uppercase() })
        assertEquals("ab pre CD", evaluate("ab pre {{echo::cd}}", registry, upper).first) // postProcess 只作用于宏结果

        val failing = MacroEnvRawContext(content = "", postProcessFn = { error("post fail") })
        val (out, log) = evaluate("{{echo::ab}}", registry, failing)
        assertEquals("ab", out) // 失败 → 用原结果（ST resolveMacro postProcess try/catch）
        assertEquals(MacroLogKind.InternalError, log.entries.single().kind)
        assertEquals("Macro \"echo\" postProcess function failed.", log.entries.single().message)
    }

    // ---- MacroExecutionContext 面 ----

    @Test
    fun contextResolveWarnAndGlobalOffset() {
        val registry = MacroRegistry()
        registry.registerMacro("up", MacroDefinitionOptions(unnamedArgs = UnnamedArgsCount(1), handler = { it.unnamedArgs[0].uppercase() }))
        registry.registerMacro("r", options { it.resolve("{{up::z}}") }) // 同 env 嵌套求值
        registry.registerMacro("w", options { it.warn("watch out"); "ok" })
        registry.registerMacro("off", options { it.globalOffset })

        assertEquals("Z", evaluate("{{r}}", registry).first)
        val (out, log) = evaluate("{{w}}", registry)
        assertEquals("ok", out)
        assertEquals("watch out", log.warnings.single().message)
        // globalOffset = contextOffset + call.startOffset：'xxxxx' 后宏起点 5，外部基准 2 → 7（前缀纯文本原样保留）
        assertEquals("xxxxx7", evaluate("xxxxx{{off}}", registry, contextOffset = 2).first)
        assertEquals("xx3", evaluate("xx{{off}}", registry, contextOffset = 1).first)
    }

    @Test
    fun originalIsOneShotClosure() {
        // ST MacroEnvBuilder：original 首调返回原文，之后恒 ''（rawEnv.original 接线）
        val env = MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = "c", original = "ORIG"))
        assertEquals("ORIG", env.functions.original?.invoke())
        assertEquals("", env.functions.original?.invoke())
        val none = MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = "c"))
        assertEquals(null, none.functions.original)
    }

    // ---- normalizeMacroResult / trimScopedContent（companion 直测）----

    @Test
    fun normalizeCoversValueDomain() {
        assertEquals("", MacroEngine.normalizeMacroResult(null))
        assertEquals("s", MacroEngine.normalizeMacroResult("s"))
        assertEquals("5", MacroEngine.normalizeMacroResult(5.0))
        assertEquals("true", MacroEngine.normalizeMacroResult(true))
        assertEquals("[\"a\",1]", MacroEngine.normalizeMacroResult(listOf("a", 1.0)))
        assertEquals("{\"k\":2}", MacroEngine.normalizeMacroResult(mapOf("k" to 2.0)))
    }

    @Test
    fun trimScopedContentDedentsByFirstNonEmptyLine() {
        assertEquals("", MacroEngine.trimScopedContent(""))
        assertEquals("x", MacroEngine.trimScopedContent("  x  ", trimIndent = false)) // false → 纯 jsTrim
        assertEquals("x  y", MacroEngine.trimScopedContent("  x  y  ")) // 单行：基准 2 → 扣减后 jsTrim
        assertEquals("a\n  b", MacroEngine.trimScopedContent("    a\n      b")) // 基准 4，逐行扣减
        assertEquals("a\nb", MacroEngine.trimScopedContent("  a\n b")) // 缩进不足行 → trimStart
        assertEquals("x\n  y", MacroEngine.trimScopedContent("\n   x\n     y\n")) // 前导空行跳过定基准
        assertEquals("a\n\tb", MacroEngine.trimScopedContent("\ta\n\t\tb")) // tab 计入基准缩进（1），次行剩 1 tab
        assertEquals("", MacroEngine.trimScopedContent("  ")) // 全空白 → 基准 0 → 纯 trim
    }
}
