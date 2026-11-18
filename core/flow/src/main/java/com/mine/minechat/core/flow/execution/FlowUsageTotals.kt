package com.mine.minechat.core.flow.execution

import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.TokenUsage

// 每个执行单元覆盖自己的累计快照，部分落库重入不重复计费。
internal class FlowUsageTotals {
    private val values = mutableMapOf<String, Pair<TokenUsage, GenerationStats>>()

    @Synchronized
    fun put(id: String, usage: TokenUsage?, stats: GenerationStats?) {
        values[id] = (usage ?: TokenUsage()) to (stats ?: GenerationStats())
    }

    @Synchronized
    fun snapshot(): Pair<TokenUsage, GenerationStats> {
        val usage = values.values.map { it.first }
        val stats = values.values.map { it.second }
        return TokenUsage(usage.sumOf { it.promptTokens }, usage.sumOf { it.cachedTokens },
            usage.sumOf { it.completionTokens }) to GenerationStats(
            stats.sumOf { it.requestCount }, stats.sumOf { it.modelTimeMs }, stats.sumOf { it.toolTimeMs },
            stats.sumOf { it.ttftSumMs }, stats.sumOf { it.ttftCount })
    }
}
