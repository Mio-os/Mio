package com.mine.minechat.core.domain.automation

// 内置记忆沉淀 Rounds 触发器的评估数据源（编排器消费面；实现住 core:memory——
// 轮次 = 记忆进度口径：会话时间线消息 ∖ 已沉淀标记）。
// 独立窄口而非挂在沉淀调度器上：core:automation 的编排器只依赖这一件事，
// 不把「什么时候沉淀」的判据拉回记忆（2026-11-09 v2 立法：记忆层纯存储，判据归自动化）。
interface AutomationRoundsCounter {
    // 该会话当前的待整理轮次（读失败 = 0，不炸评估链）
    suspend fun pendingTurns(sessionId: String): Int
}
