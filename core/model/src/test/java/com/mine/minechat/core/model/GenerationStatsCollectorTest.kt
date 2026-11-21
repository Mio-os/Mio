package com.mine.minechat.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// GenerationStatsCollector 契约单测：轮计数含重试、TTFT 同轮幂等/失败轮不进分母、耗时累计、token 求和、快照只读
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

    // ---- 流式期实时面（usageLive/statsLive）----

    @Test
    fun `流式期输出估算 - 已完轮真实值加当前轮 delta 计数`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0); c.onRoundEnd(500)
        c.onUsage(TokenUsage(promptTokens = 6800, completionTokens = 350))
        c.onRoundStart(1000) // 新一轮：估算从零起
        repeat(120) { c.onStreamDelta() }
        val u = c.usageLive()
        assertEquals(6800, u.promptTokens, "输入是上一轮真实值（本轮还没回报）")
        assertEquals(350 + 120, u.completionTokens, "输出 = 已完轮真实 + 当前轮估算")
        assertEquals(350, c.usage().completionTokens, "落库快照不含估算")
    }

    @Test
    fun `真实 usage 回报即顶掉本轮估算 - 不双算`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0)
        repeat(120) { c.onStreamDelta() }
        c.onUsage(TokenUsage(promptTokens = 1000, completionTokens = 118))
        assertEquals(118, c.usageLive().completionTokens, "Done 落地后估算清零，只剩真实值")
    }

    @Test
    fun `statsLive 模型用时含在飞轮活体段 - 轮收口后不再重复计`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0); c.onRoundEnd(1000)
        c.onRoundStart(2000)
        assertEquals(1500L, c.statsLive(now = 2500).modelTimeMs, "1000 已完 + 500 在飞")
        c.onRoundEnd(3000)
        assertEquals(2000L, c.statsLive(now = 3500).modelTimeMs, "收口后活体段停止，只剩已累计值")
    }

    @Test
    fun `reset 连实时面一起归零`() {
        val c = GenerationStatsCollector()
        c.onRoundStart(0)
        repeat(10) { c.onStreamDelta() }
        c.reset()
        c.onRoundStart(5000)
        assertEquals(0, c.usageLive().completionTokens, "复位后估算不得跨段残留")
        assertEquals(0L, c.statsLive(now = 5000).modelTimeMs)
    }
}