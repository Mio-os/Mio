package com.mine.mio.core.agent.runtime

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.TokenUsage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RoundStreamApplierThrottleTest {

    @Test
    fun `burst tokens emit live stats on first token, throttle intermediate tokens, and always flush on done`() {
        var liveStatsCount = 0
        var lastUsage: TokenUsage? = null
        val listener = object : AgentLoopListener {
            override val supportsPartDeltas: Boolean = true
            override fun onLiveStats(usage: TokenUsage, stats: GenerationStats) {
                liveStatsCount++
                lastUsage = usage
            }
        }
        val applier = RoundStreamApplier(
            parts = mutableListOf<ChatMessagePart>(),
            stats = GenerationStatsCollector(),
            onDelta = NoopPartsDelta,
            streamListener = listener,
            onContent = {},
        )

        repeat(50) { i ->
            applier.apply(ChatStreamEvent.TextDelta("tok$i "))
        }
        // 首字立刻发 1 次；50 个瞬间连发 token 在 150ms 节流窗内绝不刷 50 次
        assertTrue(liveStatsCount in 1..2, "Expected throttled liveStats count in 1..2, got $liveStatsCount")

        val beforeDone = liveStatsCount
        val finalUsage = TokenUsage(promptTokens = 512, completionTokens = 128)
        applier.apply(ChatStreamEvent.Done(usage = finalUsage))
        assertEquals(beforeDone + 1, liveStatsCount)
        assertEquals(finalUsage, lastUsage)
    }
}
