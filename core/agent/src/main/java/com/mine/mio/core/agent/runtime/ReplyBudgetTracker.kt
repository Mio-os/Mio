package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ReplyContextBudget
import com.mine.mio.core.model.TokenUsage

/** 只用已报告 usage 的真实请求推进覆盖位置；后续取消不会把旧结果误标为已消费。 */
internal class ReplyBudgetTracker {
    private var checkpoint: ReplyContextBudget? = null
    private var rewritten = false

    fun record(before: Int, parts: List<ChatMessagePart>, usage: TokenUsage?) {
        if (rewritten || usage == null || usage.promptTokens <= 0) return
        val covered = CompressionBudget.replayTokens(parts)
        checkpoint = ReplyContextBudget(usage.promptTokens,
            usage.completionTokens.takeIf { it > 0 } ?: (covered - before).coerceAtLeast(0), covered)
    }

    // 轮内压缩只改请求，不改落库回复。保留之前的完整回放锚点，不能用压短后的 usage 覆盖它。
    fun onHistoryRewritten() { rewritten = true }

    fun snapshot(stats: GenerationStats): GenerationStats = stats.copy(contextBudget = checkpoint)

    fun reset() { checkpoint = null; rewritten = false }
}
