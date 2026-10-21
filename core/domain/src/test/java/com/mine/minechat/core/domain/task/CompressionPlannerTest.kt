package com.mine.minechat.core.domain.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * [CompressionPlanner] 契约测试 · **判定分册**：配置门禁 / 一把尺子 / 触发与保留口径 / 门禁 ③④ / 生效目标 token。
 * 共用夹具与口径说明见 [CompressionPlannerSupport]；边界对齐、分块、接回链上见 [CompressionPlannerBoundaryTest]。
 * 验收表 = `design/功能/自动压缩/方案.md` §4.1。
 */
class CompressionPlannerTest {

    // ---- 配置门禁 ----

    /** 未配置压缩模型 ⇒ 手动/自动都拦（不回落聊天模型：压缩与聊天抢同一份额度，且用户无从察觉）。 */
    @Test
    fun `未配置压缩模型时手动与自动都拦`() {
        val chain = chainOf(30)
        val none = plannerConfig(modelId = "")
        assertEquals(SkipReason.ModelNotConfigured, plannerSkip(chain, none, Trigger.Auto, 99999))
        assertEquals(SkipReason.ModelNotConfigured, plannerSkip(chain, none, Trigger.Manual, 99999))
    }

    /** **分母不可得**（聊天模型行不存在 ⇒ 解算为 0）⇒ 手动/自动都拦：保留段是「窗口 × Y%」，没有分母算不出来（方案 D1）。 */
    @Test
    fun `分母未填时手动与自动都拦`() {
        val chain = chainOf(30)
        val noWindow = plannerConfig(window = 0)
        assertEquals(SkipReason.WindowNotConfigured, plannerSkip(chain, noWindow, Trigger.Auto, 99999))
        assertEquals(SkipReason.WindowNotConfigured, plannerSkip(chain, noWindow, Trigger.Manual, 99999))
    }

    /** 自动档未开启（触发比例 0 = 默认档）⇒ 不动作。 */
    @Test
    fun `自动档关闭时不动作`() {
        val config = plannerConfig(triggerPercent = 0)
        assertEquals(SkipReason.AutoOff, plannerSkip(chainOf(100), config, Trigger.Auto, 99999))
    }

    // ---- 一把尺子 ----

    /** X%（触发）与 Y%（保留）共用 [CompressionPlanner.rulerTokens]；乘法在前，非整百窗口不截断。 */
    @Test
    fun `触发线与保留预算共用一把尺子`() {
        assertEquals(96000, CompressionPlanner.rulerTokens(128000, 75))
        assertEquals(38400, CompressionPlanner.rulerTokens(128000, 30))
        assertEquals(3000, CompressionPlanner.rulerTokens(4000, 75))
        assertEquals(0, CompressionPlanner.rulerTokens(128000, 0))
        // 先做除法（percent / 100）会把这些全算成 0 —— 乘法在前是口径的一部分
        assertEquals(96000, CompressionPlanner.rulerTokens(128001, 75))
        assertEquals(50, CompressionPlanner.rulerTokens(101, 50))
    }

    /** 越线才动作一次（滞回）；`预算 == 触发线` 归「未越」（沿用旧口径的边界语义）。 */
    @Test
    fun `自动档未越触发线时不动作_等于触发线也算未越`() {
        val chain = chainOf(100)                                          // 10_000 token
        val config = plannerConfig(triggerPercent = 75, keepPercent = 10) // 触发线 7500 / 保留预算 1000
        assertEquals(SkipReason.BelowThreshold, plannerSkip(chain, config, Trigger.Auto, 7500))
        assertIs<Decision.Compress>(CompressionPlanner.decide(chain, config, Trigger.Auto, 7501))
    }

    /** 手动档不受「自动档开关 + 触发线」约束（用户点就是要压）；其余门禁照旧全拦。 */
    @Test
    fun `手动档不受自动档开关与触发线约束`() {
        val chain = chainOf(100)
        val config = plannerConfig(triggerPercent = 0, keepPercent = 10)
        assertEquals(SkipReason.AutoOff, plannerSkip(chain, config, Trigger.Auto, 10_000))
        assertEquals(90, plannerPlan(chain, config, budget = 10_000).foldedMessages.size)
    }

    // ---- 保留段（token 累加） ----

    /** 保留段 = 自链尾累加攒够「窗口 × Y%」为止 ⇒ **条数是算出来的结果**，不再是配置项。 */
    @Test
    fun `保留段按token累加_条数是算出来的`() {
        val chain = chainOf(100)
        val p = plannerPlan(chain, plannerConfig(keepPercent = 10), budget = 10_000) // 保留 1000 token = 10 条
        assertEquals(10, p.keepMessages.size)
        assertEquals((90 until 100).map { if (it % 2 == 0) "u$it" else "a$it" }, p.keepMessages.map { it.id })
        assertEquals(90, p.foldedMessages.size)
    }

    /** 保留预算小到 0 也仍保链尾 1 条（旧 `keepCount` 下限 1 的同一条护栏，UI 另有 5% 下限拦）。 */
    @Test
    fun `保留预算为零时仍保链尾一条`() {
        val p = plannerPlan(chainOf(20), plannerConfig(keepPercent = 0), budget = 2000)
        assertEquals(listOf("a19"), p.keepMessages.map { it.id })
    }

    // ---- 门禁 ③（折叠区无真消息） ----

    /** 折叠区为空（窗口内容全在保留段里）⇒ 不压。 */
    @Test
    fun `保留段吃掉整个窗口时无可压`() {
        val config = plannerConfig(keepPercent = 40)
        assertEquals(SkipReason.NothingToFold, plannerSkip(chainOf(10), config, Trigger.Manual, 1000))
    }

    /**
     * **门禁 ③ 的新可达形态**（旧口径构造不出来，见方案 §3.3 ⚠）：token 累加可能恰好停在最新摘要行
     * **之后一位** ⇒ 折叠区 = `[上一条摘要]` ⇒ 再压就是「摘要压摘要」，每轮白烧一次调用。
     *
     * ⚠ 也是「摘要行计入累加」唯一可观测的地方：窗口内那条摘要恒在折叠缝上，而缝那条永不做边界
     * （[CompressionPlanner.keepStartIndex] 的 `i > foldStartIndex` 守卫）⇒ 它的 token 数不进任何边界结果。
     */
    @Test
    fun `折叠区只剩上一条摘要时无可压`() {
        val chain = listOf(summaryMsg("s0", "摘".repeat(200), "u-old", "a-old")) + chainOf(2, from = 1)
        val config = plannerConfig(window = 4000, keepPercent = 5)        // 预算 200 = 链尾两条真消息
        assertEquals("a1", chain[CompressionPlanner.keepStartIndex(chain, 200, 0)].id)
        assertEquals(SkipReason.NothingToFold, plannerSkip(chain, config, Trigger.Manual, 2000))
    }

    // ---- 门禁 ④（折了不值得） ----

    /** 自动档上限 = **触发线**：压后仍在线之上 ⇒ 不压（否则下一轮立刻又越线 = 每轮压的退化）。 */
    @Test
    fun `自动档压后仍超触发线时不压`() {
        val chain = chainOf(80)                                           // 8000 token（已越线 7500）
        val config = plannerConfig(triggerPercent = 75, keepPercent = 70) // 保留 7000 ⇒ 只折得动 1000
        assertEquals(SkipReason.FoldNotWorthIt, plannerSkip(chain, config, Trigger.Auto, 8000))
    }

    /** 压后**正好落在**触发线上 ⇒ 压（判据是 `压后 > 上限`，等于不算超）。 */
    @Test
    fun `自动档压后正好落在触发线上时压`() {
        val chain = chainOf(80)
        val config = plannerConfig(triggerPercent = 75, keepPercent = 65) // 保留 6500 ⇒ 折 1500
        assertEquals(15, plannerPlan(chain, config, budget = 8000, trigger = Trigger.Auto).foldedMessages.size)
    }

    /** 门禁 ④ 把**摘要目标**当加数：目标越大越容易判「不值得」（同一个窗口不该配一个比它更长的摘要）。 */
    @Test
    fun `门禁四把摘要目标算进去_目标越大越容易判不值得`() {
        val chain = chainOf(80)
        val config = plannerConfig(triggerPercent = 75, keepPercent = 65)
        assertEquals(15, plannerPlan(chain, config, budget = 8000, trigger = Trigger.Auto).foldedMessages.size)
        assertEquals(SkipReason.FoldNotWorthIt, plannerSkip(chain, config.copy(targetTokens = 3000), Trigger.Auto, 8000))
    }

    /**
     * 手动档上限 = **压前估算** ⇒ `压后 ≤ 压前 ⇔ 折叠区 ≥ 摘要目标`。
     * **旧口径的「手动豁免」就此取消**（旧：手动不受上限门禁 ⇒ 这张链照压，折掉 400 换来 1000 的摘要 ⇒ 反而更长）。
     */
    @Test
    fun `手动档折叠区比摘要目标还小时不压`() {
        val chain = chainOf(8)                                            // 800 token
        val config = plannerConfig(keepPercent = 4)                       // 保留 400 ⇒ 折叠区 400 < 摘要目标 1000
        assertEquals(4, CompressionPlanner.keepStartIndex(chain, 400, 0))
        assertEquals(SkipReason.FoldNotWorthIt, plannerSkip(chain, config, Trigger.Manual, 800))
    }

    /** 折叠区大于摘要目标 ⇒ 手动档压得动（同一把算术的另一侧）。 */
    @Test
    fun `手动档折叠区大于摘要目标时压`() {
        val p = plannerPlan(chainOf(30), plannerConfig(keepPercent = 5), budget = 3000) // 保留 500 ⇒ 折 2500
        assertEquals(25, p.foldedMessages.size)
        assertEquals(5, p.keepMessages.size)
    }

    /** [FoldPlan.targetTokens] 是**生效值**（引擎直接拿它填 `{{target_tokens}}`，不再自己解析第二遍）。 */
    @Test
    fun `生效目标token的解析口径`() {
        assertEquals(1000, CompressionPlanner.effectiveTargetTokens(0))      // 未配置 → 出厂档
        assertEquals(1000, CompressionPlanner.effectiveTargetTokens(-5))
        assertEquals(200, CompressionPlanner.effectiveTargetTokens(1))       // 低于下限 → 夹到下限（不跳回 1000）
        assertEquals(8000, CompressionPlanner.effectiveTargetTokens(99999))  // 高于上限 → 夹到上限
        assertEquals(1500, CompressionPlanner.effectiveTargetTokens(1500))   // 区间内原样
        assertEquals(1000, plannerPlan(chainOf(30), plannerConfig(target = 0), budget = 3000).targetTokens)
        assertEquals(200, plannerPlan(chainOf(30), plannerConfig(target = 1), budget = 3000).targetTokens)
    }
}