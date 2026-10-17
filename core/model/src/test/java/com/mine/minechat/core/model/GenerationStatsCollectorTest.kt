package com.mine.minechat.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [GenerationStatsCollector] 契约单测（2026-10-17 统计栏改版）：
 * 轮计数含重试、TTFT 同轮幂等/失败轮不进分母、模型/工具耗时累计、token 三项求和、快照只读。
 */
class GenerationStatsCollectorTest {

    @Test
    fun `请求数 = 轮数（含重试轮）`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0)
        c.onRoundStart(100)
        c.onRoundStart(200)
        assertEquals(3, c.stats().requestCount)
    }

    @Test
    fun `TTFT 同轮幂等 - 只记首个`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0)
        c.onFirstToken(300)
        c.onFirstToken(900)
        assertEquals(300, c.stats().ttftSumMs)
        assertEquals(1, c.stats().ttftCount)
    }

    @Test
    fun `TTFT 逐轮各记 - 求和可平均`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0); c.onFirstToken(200)
        c.onRoundStart(1000); c.onFirstToken(1400)
        assertEquals(600, c.stats().ttftSumMs)
        assertEquals(2, c.stats().ttftCount)
    }

    @Test
    fun `无首 token 的轮不进 TTFT 分母`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0)
        c.onRoundStart(100) // 失败轮：没等到首 token 就断流
        assertEquals(0, c.stats().ttftCount)
        assertEquals(0L, c.stats().ttftSumMs)
    }

    @Test
    fun `模型用时 = 各轮开始到收完之和`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0); c.onRoundEnd(1500)
        c.onRoundStart(2000); c.onRoundEnd(2600)
        assertEquals(2100L, c.stats().modelTimeMs)
    }

    @Test
    fun `工具用时独立累计`() {
        val c = GenerationStatsCollector()
        c.onToolRun(1200)
        c.onToolRun(800)
        assertEquals(2000L, c.stats().toolTimeMs)
    }

    @Test
    fun `token 三项求和 - 跨轮累加`() {
        val c = GenerationStatsCollector()
        c.onUsage(TokenUsage(promptTokens = 6800, cachedTokens = 6000, completionTokens = 350))
        c.onUsage(TokenUsage(promptTokens = 4200, cachedTokens = 3900, completionTokens = 460))
        val u = c.usage()
        assertEquals(11000, u.promptTokens)
        assertEquals(9900, u.cachedTokens)
        assertEquals(810, u.completionTokens)
    }

    @Test
    fun `无 usage 回报保持全零`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0); c.onRoundEnd(500)
        val u = c.usage()
        assertEquals(0, u.promptTokens)
        assertEquals(0, u.cachedTokens)
        assertEquals(0, u.completionTokens)
    }

    @Test
    fun `快照是当前值拷贝 - 后续累计不影响已取快照`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0); c.onRoundEnd(100)
        val snap = c.stats()
        c.onToolRun(999)
        assertEquals(0L, snap.toolTimeMs)
        assertEquals(999L, c.stats().toolTimeMs)
    }
}
