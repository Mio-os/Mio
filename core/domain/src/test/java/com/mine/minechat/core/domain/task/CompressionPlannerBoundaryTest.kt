package com.mine.minechat.core.domain.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * [CompressionPlanner] 契约测试 · **边界分册**：对齐（§5.3 只向前、不越缝）/ 分块（§7.2）/ 计划接回链上。
 * 共用夹具与口径说明见 [CompressionPlannerSupport]；判定门禁与尺子见 [CompressionPlannerTest]。
 *
 * 对齐用例的每条消息都给足 [BIG_TOKENS]：折叠区得够厚才过得了手动档门禁 ④（`折叠区 ≥ 摘要目标`），
 * 而这里要验的是「边界落在哪一条」。夹具 [cfgKeeping] 让「保留链尾 N 条」照旧一眼可读。
 */
class CompressionPlannerBoundaryTest {

    // ---- 对齐（§5.3 两条规则 + 两条不变量） ----

    /** 规则 2：落点撞上**未执行**的工具调用 ⇒ 回退到它前面的 user 消息（不把 user 与调用拆开）。 */
    @Test
    fun `落点含未执行工具调用时回退到user消息`() {
        val chain = listOf(
            bigUser("u0"), bigAssistant("a1"), bigUser("u2"), toolCallMsg("x3"), bigUser("u4"), bigAssistant("a5"),
        )
        val config = cfgKeeping(chain, 3, budget = 1500)
        assertEquals("x3", chain[CompressionPlanner.keepStartIndex(chain, keepBudgetFor(chain, 3), 0)].id)
        val p = plannerPlan(chain, config, budget = 1500)
        assertEquals(listOf("u2", "x3", "u4", "a5"), p.keepMessages.map { it.id })
        assertEquals("a1", p.foldedToId)
    }

    /** 规则 1 + 2 连跳：落点含**已执行**工具 ⇒ 回退到未执行的调用 ⇒ 再回退到它的 user 消息。 */
    @Test
    fun `落点含已执行工具时逐级回退`() {
        val chain = listOf(
            bigUser("u0"), bigAssistant("a1"), bigUser("u2"), toolCallMsg("x3"),
            bigUser("u4"), toolDoneMsg("x5"), bigUser("u6"), bigAssistant("a7"),
        )
        val config = cfgKeeping(chain, 3, budget = 2100)
        assertEquals("x5", chain[CompressionPlanner.keepStartIndex(chain, keepBudgetFor(chain, 3), 0)].id)
        val p = plannerPlan(chain, config, budget = 2100)
        assertEquals(listOf("u2", "x3", "u4", "x5", "u6", "a7"), p.keepMessages.map { it.id })
        assertEquals("a1", p.foldedToId)
    }

    /** 对齐**不越过折叠缝**：缝之前的未执行调用不是对齐目标（否则同一段历史会被表示两次）。 */
    @Test
    fun `对齐不越过折叠缝`() {
        val chain = listOf(
            toolCallMsg("x0"), bigUser("u1"), summaryMsg("s2", "摘".repeat(296), "u0", "x0"),
            bigUser("u3"), toolDoneMsg("x4"), bigUser("u5"), bigAssistant("a6"),
        )
        val config = cfgKeeping(chain, 3, budget = 1800)
        assertEquals("x4", chain[CompressionPlanner.keepStartIndex(chain, keepBudgetFor(chain, 3), 2)].id)
        assertEquals("s2", plannerPlan(chain, config, budget = 1800).foldedFromId)
    }

    /** 不变量 ①：只向前（下标只减不增）⇒ 保留得只会更多，不会更少。 */
    @Test
    fun `对齐只向前且不减少保留条数`() {
        val chain = listOf(
            bigUser("u0"), bigAssistant("a1"), bigUser("u2"), toolCallMsg("x3"), bigUser("u4"), bigAssistant("a5"),
        )
        val p = plannerPlan(chain, cfgKeeping(chain, 3, budget = 1500), budget = 1500)
        assertTrue(p.keepMessages.size >= 3, "对齐只向前 ⇒ 保留段只会更长（实得 ${p.keepMessages.size}）")
    }

    /** 不变量 ②：对齐只看 `[floor, 落点]` ⇒ 追加新消息后同一落点的对齐结果不变（已定边界不漂）。 */
    @Test
    fun `追加新消息不改变同一落点的对齐结果`() {
        val chain = listOf(bigUser("u0"), bigAssistant("a1"), bigUser("u2"), toolCallMsg("x3"), bigUser("u4"))
        val grown = chain + chainOf(6, from = 100)
        assertEquals(
            CompressionPlanner.alignFoldStart(chain, 3),
            CompressionPlanner.alignFoldStart(grown, 3),
        )
    }

    // ---- 分块（§7.2） ----

    /** 分块：二分递归、每块 ≤ 上限、拼接无损且顺序稳定。 */
    @Test
    fun `分块二分递归且顺序稳定无损`() {
        val messages = chainOf(1000)
        val chunks = CompressionPlanner.chunks(messages, maxPerChunk = 256)
        assertEquals(4, chunks.size)
        assertTrue(chunks.all { it.size <= 256 })
        assertEquals(messages.map { it.id }, chunks.flatten().map { it.id })
    }

    /** 不超上限 = 单块原样返回；空表 = 零块（不产空块去发空请求）。 */
    @Test
    fun `分块边界与空表`() {
        assertEquals(1, CompressionPlanner.chunks(chainOf(256), 256).size)
        assertEquals(2, CompressionPlanner.chunks(chainOf(257), 256).size)
        assertTrue(CompressionPlanner.chunks(emptyList(), 256).isEmpty())
    }

    /** 每块摘要目标：单块 = 总目标；多块按块均分，下限 200。 */
    @Test
    fun `每块摘要目标按块均分带下限`() {
        assertEquals(1000, CompressionPlanner.chunkTargetTokens(1))
        assertEquals(500, CompressionPlanner.chunkTargetTokens(2))
        assertEquals(200, CompressionPlanner.chunkTargetTokens(5))
        assertEquals(200, CompressionPlanner.chunkTargetTokens(8))
    }

    /** 均分的分子是**配置**的总目标（缺省参数才用出厂 1000）——否则改配置只改判定、不改摘要长度。 */
    @Test
    fun `每块摘要目标跟着配置的总目标走`() {
        assertEquals(4000, CompressionPlanner.chunkTargetTokens(1, 4000))
        assertEquals(2000, CompressionPlanner.chunkTargetTokens(2, 4000))
        assertEquals(200, CompressionPlanner.chunkTargetTokens(40, 4000))   // 下限护栏仍生效
        assertEquals(4000, CompressionPlanner.chunkTargetTokens(0, 4000))   // 块数非法 → 原样总目标
    }

    // ---- 计划接回链上（发送钩子拿它当本轮 history） ----

    /** [FoldPlan.applyTo]：摘要落在缝上（[FoldPlan.foldedToId] 之后）、保留段与全序一字不动。 */
    @Test
    fun `摘要接回折叠缝上`() {
        val chain = chainOf(10)
        val p = plannerPlan(chain, cfgKeeping(chain, 4, budget = 1000), budget = 1000)
        val out = p.applyTo(chain, summaryMsg("s", "摘要", p.foldedFromId, p.foldedToId))

        assertEquals(
            listOf("u0", "a1", "u2", "a3", "u4", "a5", "s", "u6", "a7", "u8", "a9"),
            out.map { it.id },
        )
        assertEquals(p.keepMessages, out.takeLast(p.keepMessages.size))
        assertEquals(p.foldedToId, out[out.indexOfId("s") - 1].id)
    }

    /** 套娃（折叠区首条本身是上一条摘要）也照样接在缝上 —— 缝由保留段长度反推，与起点无关。 */
    @Test
    fun `套娃压缩摘要接在上一条摘要之后`() {
        val chain = listOf(summaryMsg("s0", "早前摘要", "u-2", "a-1")) + chainOf(10, from = 1)
        // 保留链尾 4 条 = 400 token，budget 1200 ⇒ 33%（1200×33% = 396，取最近后仍是 4 条）
        val p = plannerPlan(chain, cfgKeeping(chain, 4, budget = 1200), budget = 1200)
        val out = p.applyTo(chain, summaryMsg("s1", "新摘要", p.foldedFromId, p.foldedToId))

        assertEquals("s0", p.foldedFromId)
        assertEquals("u6", p.foldedToId)
        assertEquals(
            listOf("s0", "a1", "u2", "a3", "u4", "a5", "u6", "s1", "a7", "u8", "a9", "u10"),
            out.map { it.id },
        )
    }

    /** 链与计划不匹配（例如尾巴变长后仍拿旧计划来接）⇒ **明确报错**：接错位置 = 摘要与它表示的历史错位，且不报错。 */
    @Test
    fun `链与计划不匹配时明确报错`() {
        val chain = chainOf(10)
        val p = plannerPlan(chain, cfgKeeping(chain, 4, budget = 1000), budget = 1000)
        val grown = chain + user("u99", "又一条")
        assertFailsWith<IllegalArgumentException> {
            p.applyTo(grown, summaryMsg("s", "摘要", p.foldedFromId, p.foldedToId))
        }
    }
}