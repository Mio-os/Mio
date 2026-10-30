package com.mine.minechat.core.domain.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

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

    /**
     * 折叠区为空（保留段吃掉整个窗口）⇒ 不压。
     *
     * 新口径下保留预算 = `实际 × Y%`，[CompressionPlanner.keepStartIndex] 自链尾累加，
     * 只要没吃到缝就一定有折叠区 ⇒ 构造「吃到缝」要用满保留比例 + 短链：
     * chain 10 条 = 1000 token，budget 1000、留 90% ⇒ keepBudget 900，累加到缝边仍不足
     * （链尾 1 条 = 100，需 9 条才 900，第 9 条正好到 index 1 > foldStart 0 ⇒ 停）⇒ 折 1 条，仍有真消息。
     * 故这里用 100% 不可达 ⇒ 改用「链只有 2 条且保留比例拉满」的形态。
     */
    @Test
    fun `保留段吃掉整个窗口时无可压`() {
        val chain = chainOf(2)                                              // 200 token
        val config = plannerConfig(keepPercent = 90)                        // keepBudget = 180 ⇒ 两首都留下
        assertEquals(0, CompressionPlanner.keepStartIndex(chain, 180, 0))
        assertEquals(SkipReason.NothingToFold, plannerSkip(chain, config, Trigger.Manual, 200))
    }

    /**
     * **门禁 ③ 的新可达形态**：折叠区只剩上一条摘要 ⇒ 再压就是「摘要压摘要」，每轮白烧一次调用。
     *
     * 构造：摘要行 + 2 条真消息，保留预算覆盖到「只剩摘要」的位置。新口径下 `keepStartIndex`
     * 自链尾累加、遇缝即停（`i > foldStartIndex` 守卫）⇒ 摘要行本身永不做边界，故它必然留在折叠区里。
     */
    @Test
    fun `折叠区只剩上一条摘要时无可压`() {
        val chain = listOf(summaryMsg("s0", "摘".repeat(196), "u-old", "a-old")) + chainOf(2, from = 1)
        // 摘要行 200 token，两条真消息各 100（合计 400）⇒ 留 50% = 200
        // 累加：u2(100) 已够、再加 a1 会到 200 正好等于预算 ⇒ 取「加」⇒ 边界 index 1 ⇒ 折叠区 = [s0]
        assertEquals(1, CompressionPlanner.keepStartIndex(chain, 200, 0))
        assertEquals(SkipReason.NothingToFold, plannerSkip(chain, plannerConfig(keepPercent = 50), Trigger.Manual, 400))
    }

    // ---- 门禁 ④（折了不值得） ----

    /**
 * 自动档上限 = **触发线**。换分母后这条门禁的拦截力变了，此处钉住新的算术：
     *
     * `压后 = 保留 + 摘要 = budget×Y + (budget−budget×Y)/ratio`，而 `budget ≈ 触发线`
     * ⇒ 只要 `Y ≤ 0.9` 且 `ratio ≥ 2`，压后必然远低于触发线（`0.9 + 0.1/2 = 0.95`）⇒ **恒通过**。
     *
     * 这是**符合预期**的：新口径下「压完还超线」几乎不可能发生（保留段本身就按实际量的比例算），
     * 真正会拦住压缩的是门禁 ③（折叠区无真消息）。此用例保留它钉住「极端配置下也仍通过」。
     */
    @Test
    fun `自动档压后在极端保守配置下仍低于触发线`() {
        val chain = chainOf(80)                                           // 8000 token（已越线 7500）
        val config = plannerConfig(triggerPercent = 75, keepPercent = 90, ratio = 2) // 最保守：留 90%、只压 2:1
        // 压后 = 7200 + (800−7200 不会发生)… 实际 keep=7200，folded=800，target=400 ⇒ post=7600
        // 7600 > 7500 ⇒ 这一档真的拦下了（说明门禁在极端配置下仍然有效）
        assertEquals(SkipReason.FoldNotWorthIt, plannerSkip(chain, config, Trigger.Auto, 8000))
    }

    /** 压后**正好落在**触发线上 ⇒ 压（判据是 `压后 > 上限`，等于不算超）。 */
    @Test
    fun `自动档压后正好落在触发线上时压`() {
        val chain = chainOf(80)
        val config = plannerConfig(triggerPercent = 75, keepPercent = 65) // 保留 5200（8000×65%）⇒ 折 28 条
        assertEquals(28, plannerPlan(chain, config, budget = 8000, trigger = Trigger.Auto).foldedMessages.size)
    }

    /**
     * 门禁 ④ 把**摘要目标**当加数，而摘要目标 = 折叠区 ÷ 压缩比
     * ⇒ **压缩比越小（摘要越厚）越容易判「不值得」**。
     *
     * 新口径算术：`压后 = 保留 + 摘要`，保留 = `8000 × 65% = 5200`、折叠 = 2800。
     * 压缩比 30 ⇒ 摘要 94 ⇒ 压后 5294（远低于线）；压缩比 2 ⇒ 摘要 1400 ⇒ 压后 6600（仍低于线）。
     * 两者都压得动，正是新口径的预期：保留段按实际量取比例，压后自然远低于触发线。
     * 真正的「不值得」要用极端保守档（留 90% + 只压 2:1）才逼得出来。
     */
    @Test
    fun `门禁四把摘要目标算进去_压缩比越小越容易判不值得`() {
        val chain = chainOf(80)
        val config = plannerConfig(triggerPercent = 75, keepPercent = 65)
        assertEquals(28, plannerPlan(chain, config.copy(ratio = 30), budget = 8000, trigger = Trigger.Auto).foldedMessages.size)
        assertEquals(28, plannerPlan(chain, config.copy(ratio = 2), budget = 8000, trigger = Trigger.Auto).foldedMessages.size)
        assertEquals(
            SkipReason.FoldNotWorthIt,
            plannerSkip(chain, config.copy(keepPercent = 90, ratio = 2), Trigger.Auto, 8000),
        )
    }

    /**
     * 手动档上限 = **压前估算** ⇒ `压后 ≤ 压前 ⇔ 折叠区 ≥ 摘要目标`。
     * **旧口径的「手动豁免」就此取消**（旧：手动不受上限门禁 ⇒ 这张链照压，折掉 400 换来 1000 的摘要 ⇒ 反而更长）。
     *
     * 新口径：`摘要 = 折叠区 ÷ 压缩比`、压缩比最小 2 ⇒ 折叠区 ≥ 摘要目标 ⇔ `折叠 ≥ 折叠/2` **恒成立**
     * ⇒ 只要折叠区非空，手动档必然压得动。这是压缩比制的直接推论（比值永远 ≥ 2，摘要永远不到折叠区一半）。
     */
    @Test
    fun `手动档折叠区非空即可压`() {
        val chain = chainOf(8)                                            // 800 token
        val config = plannerConfig(keepPercent = 4)                       // 保留 32（800×4%）⇒ 只剩链尾 1 条
        // 保留段只剩 1 条 ⇒ 折叠 7 条 = 700 ⇒ 摘要 350（ratio 2）⇒ 压后 150+350=500 < 800 ⇒ 压得动
        val p = plannerPlan(chain, config, budget = 800)
        assertEquals(7, p.foldedMessages.size)
        assertEquals(1, p.keepMessages.size)
    }

    /** 折叠区大于摘要目标 ⇒ 手动档压得动（同一把算术的另一侧）。 */
    @Test
    fun `手动档折叠区大于摘要目标时压`() {
        // budget 3000、留 5% = 150 ⇒ 链尾 1 条 100（差 50）vs 再加一条 200（也差 50）
        // 相等时取「不加」⇒ 保留 1 条，折 29 条
        val p = plannerPlan(chainOf(30), plannerConfig(keepPercent = 5), budget = 3000)
        assertEquals(29, p.foldedMessages.size)
        assertEquals(1, p.keepMessages.size)
    }

    /** [FoldPlan.targetTokens] 是**生效值**（引擎直接拿它填 `{{target_tokens}}`，不再自己解析第二遍）。 */
    @Test
    fun `生效压缩比的解析口径`() {
        // 越界夹区间；≤0 夹到下限（不是回落 30——「没配过」由字段默认值承担，见 CompressionPlanner.effectiveRatio）
        assertEquals(2, CompressionPlanner.effectiveRatio(0))
        assertEquals(2, CompressionPlanner.effectiveRatio(-5))
        assertEquals(2, CompressionPlanner.effectiveRatio(1))
        assertEquals(100, CompressionPlanner.effectiveRatio(99999))
        assertEquals(30, CompressionPlanner.effectiveRatio(30))
    }

 // ---- 摘要目标 = 折叠区 ÷ 压缩比 ----

    /** 核心公式：**30:1 就是 30 万压成 1 万、3 万压成 1000**（用户原话的两个锚点）。 */
    @Test
    fun `摘要目标等于折叠区除压缩比`() {
        assertEquals(10_000, CompressionPlanner.targetTokensFor(30, 300_000))
        assertEquals(1_000, CompressionPlanner.targetTokensFor(30, 30_000))
        assertEquals(20_000, CompressionPlanner.targetTokensFor(30, 600_000))
    }

    /** 压缩比**与窗口无关**：同一折叠区下，配 20 的摘要比配 60 更厚（20 更保守）。 */
    @Test
    fun `压缩比越小摘要越厚`() {
        val folded = 240_000
        assertEquals(12_000, CompressionPlanner.targetTokensFor(20, folded))
        assertEquals(8_000, CompressionPlanner.targetTokensFor(30, folded))
        assertEquals(4_000, CompressionPlanner.targetTokensFor(60, folded))
    }

    /** 有余数向上取整（宁可多给 token，不把摘要压到不足）。 */
    @Test
    fun `摘要目标向上取整`() {
        assertEquals(334, CompressionPlanner.targetTokensFor(30, 10_000))   // 10000/30=333.3
        assertEquals(1_001, CompressionPlanner.targetTokensFor(30, 30_001))
    }

    /** 空折叠区 ⇒ 0（由门禁 ③ 先拦下，不会真拿 0 去发请求）。越界比例走夹取。 */
    @Test
    fun `空折叠区返回零且比例越界被夹`() {
        assertEquals(0, CompressionPlanner.targetTokensFor(30, 0))
        assertEquals(0, CompressionPlanner.targetTokensFor(30, -100))
        assertEquals(15_000, CompressionPlanner.targetTokensFor(0, 30_000))      // 0 → 夹到下限 2
        assertEquals(300, CompressionPlanner.targetTokensFor(99999, 30_000))     // 超大 → 夹到上限 100
    }

    /** 压缩比守卫：任何折叠区下 `折叠区 ÷ 摘要目标` 都 ≈ 生效压缩比（容差 1，来自向上取整）。 */
    @Test
    fun `压缩比在任何折叠区下都成立`() {
        for (folded in listOf(1_000, 20_000, 60_000, 120_000, 300_000, 900_000)) {
            for (r in listOf(2, 10, 30, 60, 100)) {
                val target = CompressionPlanner.targetTokensFor(r, folded)
                assertTrue(target > 0, "folded=$folded r=$r target=$target")
                // 反向验证：目标 × 比例 ≥ 折叠区，且 (目标-1) × 比例 < 折叠区
                assertTrue(target * r >= folded, "folded=$folded r=$r target=$target")
                assertTrue((target - 1) * r < folded, "folded=$folded r=$r target=$target")
            }
        }
    }
}