package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeEach

/**
 * 显示通道预算锁定（[RegexRunBudget] / [RegexBudgetGate] / [SlowScriptRegistry] /
 * [RegexPatternCache]，2026-10-08 显示换肤通道 v2）：
 *
 *  - **不传预算 = 现行行为**（提示词/世界书通道语义零变化，golden 契约的前提）；
 *  - 四类检查点各自的超限动作：累计文本超长停链 / 总耗时停链 / 慢名单跳过 / 失控产物作废该条；
 *  - **合法膨胀不受拦**（D3 修订锁定：`X`→`[爱丽丝]` 这类放大替换是美化脚本正常写法）；
 *  - 慢脚本名单：首次超单条预算即记名，二次运行直接跳过（显示通道只付一次代价）；
 *  - 编译缓存：命中复用同一编译产物，编译死不入缓存。
 */
class RegexRunBudgetTest {

    private val engine = RegexEngine()

    @BeforeEach
    fun reset() {
        SlowScriptRegistry.clearForTest()
        RegexPatternCache.clearForTest()
    }

    private fun script(
        name: String = "s",
        find: String,
        replace: String = "",
        placement: List<RegexPlacement> = emptyList(),
    ) = RegexScript(
        id = name, name = name, findRegex = find, replaceString = replace, placement = placement,
    )

    /** 预算全开的宽容配置（只让被测的那一项生效）。 */
    private fun looseBudget(
        maxTotalMs: Long = 60_000,
        maxScriptMs: Long = 60_000,
        maxInputChars: Int = Int.MAX_VALUE,
        maxOutputChars: Int = Int.MAX_VALUE,
    ) = RegexRunBudget(maxTotalMs, maxScriptMs, maxInputChars, maxOutputChars)

    @Test
    fun noBudgetKeepsLegacyBehavior() {
        val scripts = listOf(script(find = "a", replace = "A"), script(find = "b", replace = "B"))
        val legacy = engine.run("ab", scripts)
        val withNullBudget = engine.run("ab", scripts, budget = null)
        assertEquals(legacy.text, withNullBudget.text)
        assertEquals(legacy.applied, withNullBudget.applied)
        assertFalse(legacy.degraded)
    }

    @Test
    fun budgetDoesNotChangeResultWhenWithinLimits() {
        val scripts = listOf(script(find = "a", replace = "A"), script(find = "b", replace = "B"))
        val legacy = engine.run("ab", scripts)
        val budgeted = engine.run("ab", scripts, budget = looseBudget())
        assertEquals(legacy.text, budgeted.text)
        assertEquals(legacy.applied, budgeted.applied)
        assertFalse(budgeted.degraded)
    }

    @Test
    fun inputTooLongStopsSkinning() {
        val r = engine.run(
            "x".repeat(50),
            listOf(script(find = "x", replace = "y")),
            budget = looseBudget(maxInputChars = 10),
        )
        assertEquals("x".repeat(50), r.text) // 整体不换肤 = 保原文
        assertTrue(r.degraded)
        assertEquals(WHY_BUDGET_INPUT, r.applied.single().why)
    }

    @Test
    fun totalBudgetStopsAfterCurrentProducts() {
        // 首条先跑出产物（全局换掉 a），第二条脚本前检查点因累计超时（maxTotalMs=0 且已耗时 ≥1ms）停止
        val big = "a".repeat(200_000)
        val scripts = listOf(
            script(name = "first", find = "/a/g", replace = "b"),
            script(name = "second", find = "/b/g", replace = "c"),
        )
        val r = engine.run(big, scripts, budget = looseBudget(maxTotalMs = 0))
        assertTrue(r.degraded)
        // 首条产物保留（已得结果不回退），第二条被拦在检查点
        assertEquals("b".repeat(200_000), r.text)
        assertEquals(WHY_BUDGET_TOTAL, r.applied.last().why)
        assertEquals("second", r.applied.last().name)
    }

    @Test
    fun legitExpansionIsNotGated() {
        // D3 修订锁定：美化脚本「放大替换」是正常写法（ST 从不因此拒绝），只拦失控产物（绝对长度）
        val r = engine.run(
            "X",
            listOf(script(find = "X", replace = "<div>" + "x".repeat(500) + "</div>")),
            budget = RegexRunBudget.Display,
        )
        assertEquals(511, r.text.length) // "<div>"(5) + 500 + "</div>"(6)
        assertFalse(r.degraded)
    }

    @Test
    fun oversizedProductIsVoidedAndChainContinues() {
        val scripts = listOf(
            script(name = "blowup", find = "h", replace = "x".repeat(500)),
            script(name = "after", find = "e", replace = "E"),
        )
        val r = engine.run("hello", scripts, budget = looseBudget(maxOutputChars = 100))
        assertTrue(r.degraded)
        // 失控产物作废（不回写）→ 后续脚本仍在**原文**上跑，净结果 = 只应用了 after
        assertEquals("hEllo", r.text)
        assertEquals(WHY_BUDGET_OUTPUT, r.applied.first().why)
        assertTrue(r.applied.last().ok)
    }

    @Test
    fun slowScriptIsMarkedThenSkipped() {
        val slow = script(name = "slow", find = "/a/g", replace = "bb") // 全局换 20 万次 ⇒ 稳定 >1ms
        val budget = looseBudget(maxScriptMs = 0) // 0ms 门 ⇒ 任何 ≥1ms 的脚本即判慢
        val first = engine.run("a".repeat(200_000), listOf(slow), budget = budget)
        assertTrue(first.degraded)
        assertEquals(1, SlowScriptRegistry.size())

        val second = engine.run("a".repeat(200_000), listOf(slow), budget = budget)
        assertEquals("a".repeat(200_000), second.text) // 名单跳过 = 不换肤
        assertEquals(WHY_BUDGET_SLOW, second.applied.single().why)
    }

    @Test
    fun slowScriptRegistryIsNotConsultedWithoutBudget() {
        SlowScriptRegistry.mark(SlowScriptRegistry.keyOf(script(name = "slow", find = "a")))
        // 不传预算（提示词/世界书通道）⇒ 名单不参与，脚本照跑
        val r = engine.run("a", listOf(script(name = "slow", find = "a", replace = "b")))
        assertEquals("b", r.text)
        assertFalse(r.degraded)
    }

    @Test
    fun slowListSurvivesProcessBoundaryViaInstalledStore() {
        // 快照层 D5：落盘钩子让名单跨进程——冷进程装配期同步载入 ⇒ 病态脚本零次执行
        val saved = mutableSetOf<String>()
        val persisted = mutableSetOf<String>()
        DisplayRegexTransformer.installSlowScriptStore(object : DisplayRegexTransformer.SlowScriptStore {
            override fun load(): Set<String> = persisted
            override fun save(keys: Set<String>) {
                saved += keys
                persisted += keys
            }
        })
        try {
            val key = SlowScriptRegistry.keyOf(script(name = "slow", find = "/a/g"))
            assertFalse(SlowScriptRegistry.isSlow(key)) // 装入的空名单
            engine.run("a".repeat(200_000), listOf(script(name = "slow", find = "/a/g", replace = "b")), budget = looseBudget(maxScriptMs = 0))
            assertTrue(SlowScriptRegistry.isSlow(key))
            assertEquals(setOf(key), saved) // 记名即回调落盘
            // 冷进程形态：clearForTest 清内存后重新 install → 旧落盘名单载入
            SlowScriptRegistry.clearForTest()
            assertFalse(SlowScriptRegistry.isSlow(key))
            DisplayRegexTransformer.installSlowScriptStore(object : DisplayRegexTransformer.SlowScriptStore {
                override fun load(): Set<String> = persisted
                override fun save(keys: Set<String>) {}
            })
            assertTrue(SlowScriptRegistry.isSlow(key)) // 名单跨进程存活
        } finally {
            SlowScriptRegistry.clearForTest() // 还原：卸掉测试钩子
        }
    }

    @Test
    fun compileCacheReusesCompiledProductAndSkipsDeadPatterns() {
        val pat = "(?<who>\\w+)!"
        engine.run("tom!", listOf(script(find = pat, replace = "[$<who>]")))
        assertNotNull(RegexPatternCache.get(pat)) // 编译成功 → 入缓存

        engine.run("(", listOf(script(find = "(", replace = "x"))) // 编译死
        assertNull(RegexPatternCache.get("(")) // 编译死不入缓存（只有成功产物进缓存）
    }
}