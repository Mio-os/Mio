package com.mine.minechat.core.domain.prompt.macro

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 行为单测（不走 golden）—— 阶段 6 新门面契约（单次 evaluate，R-1）：
 * null/空串、大小写不敏感、未知宏原样、注释、legacy 标记、状态共享、嵌套、
 * 单次求值副作用（R-4 返回新值）、R-6 trim（POST legacy-trim 只吞换行/无折叠/doTrim 退役）、
 * original one-shot（R-11）、lexer WS 吸收（R-25）、种子随机性质（R-12/R-13/R-14——
 * 跨语言随机序列不同，具体值不进 golden，只断性质）。
 * golden 逐字节对照见 [TavernMacroResolverGoldenTest]（ST 新引擎裁决基线）。
 */
class TavernMacroResolverTest {

    private fun resolver(random: Random = Random.Default) = TavernMacroResolver(
        context = MacroContext(user = "U", char = "C", original = "ORIG"),
        random = random,
    )

    @Test
    fun nullAndEmptyPassThrough() {
        assertNull(resolver().apply(null))
        assertEquals("", resolver().apply(""))
    }

    @Test
    fun macroNameCaseInsensitive() {
        assertEquals("U", resolver().apply("{{USER}}"))
        assertEquals("C", resolver().apply("{{cHaR}}"))
    }

    @Test
    fun unknownMacroKeptVerbatim() {
        assertEquals("x{{nope}}y", resolver().apply("x{{nope}}y"))
        assertEquals(listOf("nope"), resolver().findUnresolved("x{{nope}}y"))
        // find_unresolved 扫原始文本、不判断宏是否已知（契约不变，golden '{{getvar::x}}'→['getvar'] 佐证）
        assertEquals(listOf("user"), resolver().findUnresolved("{{user}}"))
        assertEquals(emptyList(), resolver().findUnresolved(null))
        assertEquals(emptyList(), resolver().findUnresolved(""))
    }

    @Test
    fun commentMacroBecomesEmpty() {
        assertEquals("", resolver().apply("{{// anything}}"))
        assertEquals("ab", resolver().apply("a{{// 注释}}b"))
    }

    @Test
    fun legacyTagsReplacedCaseInsensitive() {
        // PRE p20 core:legacy-markers（R-3 五标记 /gi；<GROUP>/<CHARIFNOTGROUP> 见 golden）
        assertEquals("U", resolver().apply("<user>"))
        assertEquals("C", resolver().apply("<BoT>"))
        assertEquals("C", resolver().apply("<CHAR>"))
    }

    @Test
    fun seededRandomIsDeterministicAndInRange() {
        val a = resolver(Random(42)).apply("{{random::红,绿,蓝}}")!!
        val b = resolver(Random(42)).apply("{{random::红,绿,蓝}}")!!
        assertEquals(a, b)
        assertTrue(a in setOf("红", "绿", "蓝"))
        // R-13：\, 转义占位 → 单选项 "a,b"（无随机性）
        assertEquals("a,b", resolver(Random(1)).apply("{{random::a\\,b}}"))
        // R-14：droll 语法 NdM；validate 失败 → warning + ''
        val roll = resolver(Random(7)).apply("{{roll::3d6}}")!!.toInt()
        assertTrue(roll in 3..18)
        assertEquals("1", resolver().apply("{{roll::1d1}}"))
        assertEquals("", resolver().apply("{{roll::abc}}"))
    }

    @Test
    fun pickIsDeterministicWithoutSeed() {
        // R-12：contentHash+globalOffset 确定种子——同位置跨次求值稳定、值 ∈ 选项（不断言具体值）
        val a = resolver().apply("{{pick::x,y,z}}")!!
        val b = resolver().apply("{{pick::x,y,z}}")!!
        assertEquals(a, b)
        assertTrue(a in setOf("x", "y", "z"))
    }

    @Test
    fun stateSharedAcrossApplies() {
        val r = resolver()
        r.apply("{{setvar::k::v}}")
        assertEquals("v", r.apply("{{getvar::k}}"))
        r.feedChat(listOf(MacroChatMessage("user", "hi")))
        assertEquals("hi", r.apply("{{lastUserMessage}}"))
        r.feedChat(null)
        assertEquals("", r.apply("{{lastUserMessage}}"))
        r.outlets["world_info"] = "WI"
        assertEquals("WI", r.apply("{{outlet::world_info}}"))
    }

    @Test
    fun nestedMacroResolvedOnceAtSetTime() {
        assertEquals("C", resolver().apply("{{setvar::k::{{char}}}}{{getvar::k}}"))
    }

    @Test
    fun sideEffectsRunOncePerOccurrenceSingleEvaluate() {
        // R-1 单次求值（6 遍循环退役）+ R-4 incvar 返回新值：左→右 "1"+"2"+"2"
        assertEquals("122", resolver().apply("{{incvar::c}}{{incvar::c}}{{getvar::c}}"))
    }

    @Test
    fun trimFollowsPostLegacyTrimSemantics() {
        // R-6：POST p20 `(?:\r?\n)*{{trim}}(?:\r?\n)*` → ''——只吞紧邻换行
        assertEquals("AB", resolver().apply("A\n{{trim}}\nB"))
        // 空格不吞（旧『周围空白清理』退役）
        assertEquals("A  B", resolver().apply("A {{trim}} B"))
        // 无 \n{3,} 折叠：标记就地移除，尾部 3 换行原样保留（旧 TRIPLE_NEWLINE 退役）
        assertEquals("A\n\nXY\n\n\nB", resolver().apply("A\n\nX{{trim}}Y\n\n\nB"))
        // doTrim 已退役（仅保签名兼容）：false 与 true 同行为
        assertEquals("AB", resolver().apply("A\n\n{{trim}}\n\nB", doTrim = false))
        assertEquals("AB", resolver().apply("A\n\n{{trim}}\n\nB"))
    }

    @Test
    fun originalIsOneShot() {
        // R-11：env.functions.original one-shot 闭包——首调后 ''（旧引擎可重复读退役）
        assertEquals("ORIG|", resolver().apply("{{original}}|{{original}}"))
    }

    @Test
    fun inlineArgWhitespaceAbsorbedByLexer() {
        // R-25：内联参数首尾空白 lexer 层吸收、内部保留；R-5 set 逐字存储吸收后的值
        assertEquals("v", resolver().apply("{{setvar::k:: v }}{{getvar::k}}"))
        assertEquals("v +", resolver().apply("{{setvar::k2:: v + }}{{getvar::k2}}"))
    }
}
