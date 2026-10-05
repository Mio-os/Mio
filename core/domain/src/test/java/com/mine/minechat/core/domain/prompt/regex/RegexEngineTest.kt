package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 行为单测（不走 golden）：JS 原生命名组（Python 3.13 re 编不过、真实 ST 前端即此语法，
 * 刻意偏差见 [RegexEngine] KDoc）、ephemerality/深度/substituteRegex 均为元数据不影响执行、
 * 空过滤列表 = 不过滤、坏脚本不阻断后续、引擎无状态。golden 对照见 [RegexEngineGoldenTest]。
 */
class RegexEngineTest {

    private val engine = RegexEngine()

    private fun script(
        name: String = "s",
        find: String,
        replace: String = "",
        trim: List<String> = emptyList(),
        placement: List<RegexPlacement> = emptyList(),
        disabled: Boolean = false,
    ) = RegexScript(
        id = name, name = name, findRegex = find, replaceString = replace,
        trimStrings = trim, placement = placement, disabled = disabled,
    )

    @Test
    fun jsNativeNamedGroupSupported() {
        // Python 参照对 (?<who>…) 记 '正则编译失败'；Kotlin/Java 原生支持（对齐真实 ST 的 JS 语法）
        val r = engine.run("tom!", listOf(script(find = "(?<who>\\w+)!", replace = "[$<who>]")))
        assertEquals("[tom]", r.text)
        assertTrue(r.applied.single().ok)
    }

    @Test
    fun ephemeralityAndDepthMetadataDoNotAffectRun() {
        // markdownOnly/promptOnly 四象限与 minDepth/maxDepth 由组装层判定（阶段 F），引擎照常执行
        val plain = script(find = "b", replace = "B")
        val meta = plain.copy(
            markdownOnly = true, promptOnly = true, minDepth = 2, maxDepth = 5,
            scope = RegexScope.PRESET, ownerAssistantId = "a1", presetId = "p1",
        )
        assertEquals(engine.run("abc", listOf(plain)).text, engine.run("abc", listOf(meta)).text)
        assertEquals("aBc", engine.run("abc", listOf(meta)).text)
    }

    @Test
    fun substituteRegexNotImplementedReplacementStaysLiteral() {
        // Python run() 读到 substituteRegex 但未使用 → 替换串永远是纯文本，不当正则二次解析
        val s = script(find = "a", replace = "\\d+").copy(substituteRegex = true)
        assertEquals("\\d+x", engine.run("ax", listOf(s)).text)
    }

    @Test
    fun emptyFilterListsMeanNoFilter() {
        // Python `if placements and …`：空列表 falsy = 不过滤（null 同）
        val s = script(find = "a", replace = "X", placement = listOf(RegexPlacement.USER_INPUT))
        assertEquals("Xbc", engine.run("abc", listOf(s), placements = emptyList()).text)
        assertEquals("Xbc", engine.run("abc", listOf(s), onlyNames = emptyList()).text)
        // 过滤命中交集才跑
        assertEquals("abc", engine.run("abc", listOf(s), placements = listOf(RegexPlacement.WORLD_INFO)).text)
        assertEquals("Xbc", engine.run("abc", listOf(s), placements = listOf(RegexPlacement.WORLD_INFO, RegexPlacement.USER_INPUT)).text)
    }

    @Test
    fun brokenScriptDoesNotBlockFollowing() {
        val broken = script(name = "bad", find = "[unclosed")
        val good = script(name = "good", find = "b", replace = "B")
        val r = engine.run("abc", listOf(broken, good))
        assertEquals("aBc", r.text)
        assertEquals(2, r.applied.size)
        assertEquals(RegexEngine.WHY_COMPILE_FAIL, r.applied[0].why)
        assertNull(r.applied[0].scope)
        assertTrue(r.applied[0].placements.isEmpty())
        assertTrue(r.applied[1].ok)
        assertEquals(RegexScope.GLOBAL, r.applied[1].scope)
    }

    @Test
    fun engineIsStatelessAcrossRuns() {
        val s = script(find = "a", replace = "1")
        assertEquals("1bc", engine.run("abc", listOf(s)).text)
        assertEquals("abc", engine.run("abc", listOf(s.copy(disabled = true))).text)
        assertEquals("1bc", engine.run("abc", listOf(s)).text)
    }

    // ── g 旗标全替换（JS 语义；Python 参照 count=1 为失真，实证见 [RegexEngine] KDoc） ──

    @Test
    fun globalFlagReplacesAllMatchesFirstOnlyWithoutIt() {
        val g = script(find = "/a/g", replace = "X")
        assertEquals("bXnXnX", engine.run("banana", listOf(g)).text)
        val slashNoG = script(find = "/a/", replace = "X")
        assertEquals("bXnana", engine.run("banana", listOf(slashNoG)).text)
        // 裸 pattern 无旗标位 → 恒首个
        val bare = script(find = "a", replace = "X")
        assertEquals("bXnana", engine.run("banana", listOf(bare)).text)
    }

    @Test
    fun globalFlagRebuildsReplacementPerMatch() {
        val g = script(find = "/(o+)/g", replace = "[$1]")
        assertEquals("b[oo]k [oo]ze", engine.run("book ooze", listOf(g)).text)
    }

    @Test
    fun globalEmptyMatchAdvancesLikeJsLastIndex() {
        // JS："abc".replace(/x*/g, "-") === "-a-b-c-"（findAll 空匹配自动前进 1，与 lastIndex++ 一致）
        val g = script(find = "/x*/g", replace = "-")
        assertEquals("-a-b-c-", engine.run("abc", listOf(g)).text)
    }

    @Test
    fun globalNoMatchStillRecordsNoMatch() {
        val g = script(find = "/z/g", replace = "-")
        val r = engine.run("abc", listOf(g))
        assertEquals("abc", r.text)
        assertEquals(RegexEngine.WHY_NO_MATCH, r.applied.single().why)
    }
}
