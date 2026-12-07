package com.mine.mio.core.domain.task

import com.mine.mio.core.model.ChatMessage

// 模型视图唯一拼装口：清理层只在这里接进「送模型」的链。
// 一期由压缩编排层（ContextBudgetImpl）在越线后调用；prompt / 自动化 / 上下文视图将来复用同一函数，避免再分叉。
object CompactionView {

    // 按策略清理后返回模型视图；无清理项时原样返回（零拷贝语义）
    fun promptChain(
        chain: List<ChatMessage>,
        pinnedIds: Set<String> = emptySet(),
        policy: PrunePolicy = PrunePolicy(),
    ): List<ChatMessage> {
        val plan = CompactionPrune.plan(chain, pinnedIds, policy)
        return if (plan.stubbedCalls == 0) chain else CompactionPrune.apply(chain, plan, policy)
    }
}
