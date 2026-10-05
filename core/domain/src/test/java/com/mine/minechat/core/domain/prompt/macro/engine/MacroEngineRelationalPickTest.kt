package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 关系型移植：Deterministic pick macro 7 例（ST e2e :635-875；语料 md :44-112）。
 * 共用装具与 46 例总账 / 9 N/A 裁决见 [RelationalHarness] 头注。
 *
 * 断言分两层（均源自 ST 原断言 + 收割证据，零手推）：
 * - seed 串精确对拍证据（md 记录的活体输出）—— 验证 cyrb53 contentHash 移植与
 *   globalOffset 三路透传（scoped 配对 :744 / 参数重解析 :774 / resolve() 延迟分支 :823）；
 * - pick 值按 R-12 性质断言（seedrandom ARC4 不可复刻；ST 亦仅断言 ∈ 选项 + 双跑一致）。
 */
class MacroEngineRelationalPickTest {

    private val optionsABC = setOf("A", "B", "C")

    private fun pickRegistry(): MacroRegistry =
        RelationalHarness.builtinRegistry().also { it.registerMacro("testablePick", RelationalHarness.testablePick()) }

    @Test
    fun stableResultsForSameChatAndContent() {
        val input = "Choices: {{pick::red::green::blue}}, {{pick::red::green::blue}}."
        val output1 = RelationalHarness.evaluateWithEngine(input).first
        val output2 = RelationalHarness.evaluateWithEngine(input).first
        assertEquals(output1, output2)
        val match = requireNotNull(Regex("Choices: ([^,]+), ([^.]+)\\.").find(output1))
        val options = setOf("red", "green", "blue")
        assertTrue(match.groupValues[1].trim() in options)
        assertTrue(match.groupValues[2].trim() in options)
    }

    @Test
    fun differentSeedsForIdenticalPicksAtDifferentPositions() {
        val input = "{{testablePick::A::B::C}}###{{testablePick::A::B::C}}"
        val output = RelationalHarness.evaluateBare(input, MacroEnvRawContext(content = input), pickRegistry()).first
        val parts = output.split("###")
        assertEquals(2, parts.size)
        val seed1 = RelationalHarness.seedOf(parts[0])
        val seed2 = RelationalHarness.seedOf(parts[1])
        // 收割证据（md :58）：globalOffset 0 / 28
        assertEquals("123456-5821745875992366-0", seed1)
        assertEquals("123456-5821745875992366-28", seed2)
        assertNotEquals(seed1, seed2)
        assertTrue(RelationalHarness.pickOf(parts[0]) in optionsABC)
        assertTrue(RelationalHarness.pickOf(parts[1]) in optionsABC)
    }

    @Test
    fun differentSeedsForIdenticalPicksInDifferentScopedMacrosAtSameOffset() {
        val input = "{{setvar::first}}{{testablePick::A::B::C}}{{/setvar}}" +
            "{{setvar::second}}{{testablePick::A::B::C}}{{/setvar}}{{.first}}###{{.second}}"
        val output = RelationalHarness.evaluateBare(input, MacroEnvRawContext(content = input), pickRegistry()).first
        val parts = output.split("###")
        assertEquals(2, parts.size)
        val seed1 = RelationalHarness.seedOf(parts[0])
        val seed2 = RelationalHarness.seedOf(parts[1])
        // 收割证据（md :68）：scoped 配对按全局偏移 17 / 71（修复前均为参数相对 0）
        assertEquals("123456-6285333933184955-17", seed1)
        assertEquals("123456-6285333933184955-71", seed2)
        assertNotEquals(seed1, seed2)
    }

    @Test
    fun differentSeedsForIdenticalPicksInInlineArguments() {
        val input = "{{setvar::first::{{testablePick::A::B::C}}}}" +
            "{{setvar::second::{{testablePick::A::B::C}}}}{{.first}}###{{.second}}"
        val output = RelationalHarness.evaluateBare(input, MacroEnvRawContext(content = input), pickRegistry()).first
        val parts = output.split("###")
        assertEquals(2, parts.size)
        val seed1 = RelationalHarness.seedOf(parts[0])
        val seed2 = RelationalHarness.seedOf(parts[1])
        // 收割证据（md :78）：参数原文重解析携带全局偏移 17 / 62
        assertEquals("123456-6369276385346782-17", seed1)
        assertEquals("123456-6369276385346782-62", seed2)
        assertNotEquals(seed1, seed2)
    }

    @Test
    fun stabilityAcrossEvaluationsForPicksInScopedContent() {
        val input = "{{setvar::val}}{{pick::X::Y::Z}}{{/setvar}}{{.val}}"
        val engine = MacroEngine(RelationalHarness.builtinRegistry())
        val result1 = engine.evaluate(input, MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = input)))
        val result2 = engine.evaluate(input, MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = input)))
        assertEquals(result1, result2)
        assertTrue(result1 in setOf("X", "Y", "Z")) // 证据（md :88）ST 为 'X'；R-12 下取性质断言
    }

    @Test
    fun differentSeedsForIdenticalPicksInsideDifferentIfBlocks() {
        val input = "{{if true}}{{testablePick::A::B::C}}{{/if}}###{{if true}}{{testablePick::A::B::C}}{{/if}}"
        val output = RelationalHarness.evaluateBare(input, MacroEnvRawContext(content = input), pickRegistry()).first
        val parts = output.split("###")
        assertEquals(2, parts.size)
        val seed1 = RelationalHarness.seedOf(parts[0])
        val seed2 = RelationalHarness.seedOf(parts[1])
        // 收割证据（md :98）：delayArgResolution 的 resolve() 透传调用方 globalOffset 0 / 46
        assertEquals("123456-5594841081697265-0", seed1)
        assertEquals("123456-5594841081697265-46", seed2)
        assertNotEquals(seed1, seed2)
        assertTrue(RelationalHarness.pickOf(parts[0]) in optionsABC)
        assertTrue(RelationalHarness.pickOf(parts[1]) in optionsABC)
    }

    @Test
    fun stabilityForPicksInsideIfBlocksAcrossEvaluations() {
        val input = "{{if true}}{{pick::X::Y::Z}}{{/if}}"
        val engine = MacroEngine(RelationalHarness.builtinRegistry())
        val result1 = engine.evaluate(input, MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = input)))
        val result2 = engine.evaluate(input, MacroEnvBuilder.buildFromRawEnv(MacroEnvRawContext(content = input)))
        assertEquals(result1, result2)
        assertTrue(result1 in setOf("X", "Y", "Z")) // 证据（md :108）ST 为 'X'；R-12 下取性质断言
    }
}
