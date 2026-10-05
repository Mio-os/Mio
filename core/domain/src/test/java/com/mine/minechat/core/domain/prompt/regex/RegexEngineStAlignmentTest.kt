package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexScript
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * ST 活体对齐单测 —— 期望值全部来自 mining/probe-regex{,2}.mjs @ 活体 ST（127.0.0.1:8000，
 * Playwright 重放 runRegexScript，双跑一致自校验，零手推；用例名与探针 id 一一对应）。
 *
 * 覆盖面 = Python 参照编不过/失真、不进 [RegexEngineGoldenTest] golden 的分支：
 * JS 原生命名组 trim/未参与、{{match}}→$0 与大小写、$10 整体解析、$& 与组值 $ 字面、
 * 越界 args（offset/输入全文/groups 对象）JS 弱类型怪癖、utils.js:1391-1399 解析
 * （多行截断/畸变、旗标白名单字面回退、x/d 旗标、u 旗标）、engine.js:393 守卫
 * （空文本/空 findRegex）、macroEval 钩子契约（:444 每 match / null=字面）。
 * 宏求值 golden 见 [RegexEngineMacroGoldenTest]。
 */
class RegexEngineStAlignmentTest {

    private val engine = RegexEngine()

    private fun run1(
        input: String, find: String, replace: String = "", trim: List<String> = emptyList(),
        macroEval: ((String) -> String)? = null,
    ) = engine.run(
        input,
        listOf(RegexScript(id = "s", name = "s", findRegex = find, replaceString = replace, trimStrings = trim)),
        macroEval = macroEval,
    )

    // ── A) 替换回调语义（engine.js:419-444；probe1 extra + probe2 C 组）──

    @Test
    fun trimOnNamedAndMatchJs() {
        // 命名组/$0({{match}}) 一律过 filterString :438（Python「只 trim 数字组」= 失真）
        assertEquals("hi|hi", run1("  hi  ", "(?<g>.+)", "$<g>|{{match}}", trim = listOf(" ")).text)
    }

    @Test
    fun namedUnparticipatedJs() {
        // 未参与命名组 → ''（:433 falsy）
        assertEquals("|b", run1("b", "(?<x>a)|(?<y>b)", "$<x>|$<y>").text)
    }

    @Test
    fun namedParticipatedJs() {
        // 对照组：无 g 只换第一个匹配
        assertEquals("a|b", run1("ab", "(?<x>a)|(?<y>b)", "$<x>|$<y>").text)
    }

    @Test
    fun namedGroupTrimmedSt() {
        assertEquals("[hi]", run1("  hi  ", "(?<g>.+)", "[$<g>]", trim = listOf(" ")).text)
    }

    @Test
    fun matchPlaceholderUppercase() {
        // :421 {{match}}→'$0' 为 gi 大小写不敏感
        assertEquals("a<b>c", run1("abc", "b", "<{{MATCH}}>").text)
    }

    @Test
    fun matchZeroGetsTrimmed() {
        // {{match}}→$0 的值同过 filterString（trim 作用于整段匹配）
        assertEquals("a[]c", run1("abc", "b", "[{{match}}]", trim = listOf("b")).text)
    }

    @Test
    fun dollarZeroNumeric() {
        // '$0' 在 JS 替换串中为字面文本，由 :422 拾取为 args[0] = 整段匹配
        assertEquals("ab!c", run1("abc", "(b)", "$0!").text)
    }

    @Test
    fun dollarTenWithTenGroups() {
        // :422 `\$(\d+)` 贪婪 → $10 整体解析 = 组 10（十组场景；不足十组 → '' 见 golden dollar10_quirk）
        assertEquals("jkl", run1("abcdefghijkl", "(a)(b)(c)(d)(e)(f)(g)(h)(i)(j)", "$10").text)
    }

    @Test
    fun dollarAmpersandStaysLiteral() {
        // $& 不在 GROUP_REF → 字面（回调替换不走 JS 替换串特殊语义）
        assertEquals("$&", run1("x", "x", "$&").text)
    }

    @Test
    fun groupValueWithDollarLiteral() {
        // 组值中的 $ 字面插入（手工拼接，无 Java 替换串语义）
        assertEquals("<a\$b>", run1("a\$b", "(a\\\$b)", "<$1>").text)
    }

    // ── B) 越界 args JS 弱类型怪癖（engine.js:420/:425-429；probe2 B 组）──

    @Test
    fun offsetQuirk() {
        // $2 越界命中 offset=1（数字 >0 且 trims 空 → 字面插入）
        assertEquals("a1c", run1("abc", "/(b)/", "$2").text)
    }

    @Test
    fun zeroOffsetQuirk() {
        // offset=0 falsy → ''（:433）
        assertEquals("bc", run1("abc", "/(a)/", "$2").text)
    }

    @Test
    fun stringQuirk() {
        // $3 越界命中输入全文（:438 filterString 作用于整段输入）
        assertEquals("aabcc", run1("abc", "/(b)/", "$3").text)
    }

    @Test
    fun groupsObjectQuirkThrowsCaughtAsNoop() {
        // $4 命中 groups 对象（null 原型）→ ST TypeError 崩整条渲染链（:375 上游无 catch）；
        // 本文档化偏差 = run() 捕获 → 脚本 no-op + why 记活体实证消息原文
        val r = run1("abc", "/(?<n>b)/", "$4")
        assertEquals("abc", r.text)
        val a = r.applied.single()
        assertFalse(a.ok)
        assertEquals("Cannot convert object to primitive value", a.why)
    }

    @Test
    fun offsetWithTrimThrowsCaughtAsNoop() {
        // offset(数字) + 非空 trims → filterString 对 Number 调 replaceAll → TypeError
        val r = run1("abc", "/(b)/", "$2", trim = listOf("z"))
        assertEquals("abc", r.text)
        assertEquals("finalString.replaceAll is not a function", r.applied.single().why)
    }

    // ── C) regexFromString 解析与守卫（utils.js:1388-1403 + engine.js:393；probe2 A 组）──

    @Test
    fun emptyTextSkipsScripts() {
        // :393 !rawString → no-op（净效果 = 文本不变；记录 '无匹配' = derive 字节兼容，见 KDoc）
        val r = run1("", "x*", "-")
        assertEquals("", r.text)
        assertEquals(RegexEngine.WHY_NO_MATCH, r.applied.single().why)
    }

    @Test
    fun emptyFindRegexSkipped() {
        // :393 !findRegex → no-op（'' 亦过不了 :1391 解析式 (.+) → 归 '正则编译失败'）
        val r = run1("abc", "", "X")
        assertEquals("abc", r.text)
        assertEquals(RegexEngine.WHY_COMPILE_FAIL, r.applied.single().why)
    }

    @Test
    fun xFlagCompileDeath() {
        // x 过 :1394 白名单但 JS 无此旗标 → :1399 throw → 编译死（非忽略旗标继续跑）
        val r = run1("a b", "/a b/x", "Y")
        assertEquals("a b", r.text)
        assertEquals(RegexEngine.WHY_COMPILE_FAIL, r.applied.single().why)
    }

    @Test
    fun pyNamedSyntaxCompileDeath() {
        // JS 无 (?P<name>)/(?P=name) → 编译死（Python 参照原生支持 = 失真）
        val r = run1("ab-ab", "(?P<w>\\w+)-(?P=w)", "<$<w>>")
        assertEquals("ab-ab", r.text)
        assertEquals(RegexEngine.WHY_COMPILE_FAIL, r.applied.single().why)
    }

    @Test
    fun multilineNoSlashTruncates() {
        // :1391 '.' 不跨 \n → 无斜杠多行模式截断为第一行片段
        assertEquals("Xb", run1("ab", "a\nb", "X").text)
    }

    @Test
    fun multilineSlashMangled() {
        // 斜杠式跨行 → g1 回溯为空、body='/a' 含壳字面 → 无匹配（非截断体）
        val r = run1("ab", "/a\nb/g", "X")
        assertEquals("ab", r.text)
        assertEquals(RegexEngine.WHY_NO_MATCH, r.applied.single().why)
    }

    @Test
    fun flagWhitelistViolationsFallBackToLiteral() {
        // :1394 白名单 [gmixXsuUAJ] 且无重复；违规 → :1395 整串作字面模式（含斜杠、无旗标）
        assertEquals("x X y", run1("x /b/iz y", "/b/iz", "X").text) // z 白名单外
        assertEquals("x X y", run1("x /b/gg y", "/b/gg", "X").text) // g 重复
        assertEquals("x X y", run1("x /b/I y", "/b/I", "X").text) // 大写 I（白名单大小写敏感）
        assertEquals("x X y", run1("x /b/v y", "/b/v", "X").text) // v 白名单外
    }

    @Test
    fun uFlagCompilesNormally() {
        // u 为 JS 合法旗标（Java 无等价，按 body 原样编译；偏差见引擎 KDoc）
        assertEquals("aXc", run1("abc", "/b/u", "X").text)
    }

    @Test
    fun dFlagNotWhitelistedFallsBackToLiteral() {
        // 'd' 不在白名单 → 恒字面回退 → hasIndices（末位 indices）语义在 ST 不可达，不建模
        val numeric = run1("abc", "/(b)/d", "[$1]")
        assertEquals("abc", numeric.text)
        assertEquals(RegexEngine.WHY_NO_MATCH, numeric.applied.single().why)
        val named = run1("abc", "/(?<n>b)/d", "<$<n>>")
        assertEquals("abc", named.text)
        assertEquals(RegexEngine.WHY_NO_MATCH, named.applied.single().why)
    }

    @Test
    fun namedWithoutDFlagWorks() {
        // 对照组：无 d 旗标 → 命名组引用正常（args 末位 = groups 对象）
        assertEquals("a<b>c", run1("abc", "/(?<n>b)/", "<$<n>>").text)
    }

    // ── D) macroEval 钩子契约（:444/:460 substituteParams 承载面）──

    @Test
    fun macroEvalHookInvokedPerMatch() {
        // :444 每 match 的拼装产物整体求值（g 旗标 2 匹配 = 2 次调用）
        var count = 0
        val r = run1("aa", "/a/g", "<{{n}}>", macroEval = { count++; it.replace("{{n}}", "N") })
        assertEquals("<N><N>", r.text)
        assertEquals(2, count)
    }

    @Test
    fun macroEvalNullKeepsTemplateLiteral() {
        // null = 字面（golden 回放契约：regex_golden/derive 素材零宏命中已扫描实证）
        assertEquals("a{{newline}}b", run1("x", "x", "a{{newline}}b").text)
    }
}
