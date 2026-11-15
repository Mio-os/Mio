package com.mine.minechat.core.domain.consolidation

import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.AutomationTask
import kotlinx.coroutines.flow.Flow

// 记忆沉淀执行面（2026-11-09 v2 瘦身：调度判据整体退役——什么时候跑归自动化任务上的触发器，
// 本接口只剩「跑一次沉淀」的执行体与纯存储面的数据源/观测面）。
// 记忆层 = 纯存储：文件仓 + 进度标记（pendingTurns 数据源）+ run 历史 + memory 工具。
interface MemoryConsolidationScheduler {

    companion object {
        // 派生工件 TTL：子代理/记忆沉淀会话与 run 历史的即弃线（过程工件，结果持久）。
        const val DERIVED_TTL_MS = 24L * 60 * 60 * 1000
    }

    // Rounds 触发器的评估数据源：该会话的待整理轮次（时间线消息 ∖ 已沉淀标记）
    suspend fun pendingTurns(sessionId: String): Int

    // 会话路：fork 待整理窗口 → MEMORY 子会话 → 沉淀预设 + memory 工具组 → 主管线一轮
    suspend fun consolidateSession(sessionId: String): MemoryConsolidationRun

    // 助手批量：该助手全部会话各跑一遍会话路（≤8 按活跃倒序，并发 2）
    suspend fun consolidateAssistant(assistantId: String)

    // 全局路：map 提取 + reduce 融合（taskModelId = 任务三件套的模型绑定，空 = 回退会话模型）
    suspend fun consolidateGlobal(fullReview: Boolean, taskModelId: String = ""): MemoryConsolidationRun

    suspend fun consolidateSession(sessionId: String, task: AutomationTask): MemoryConsolidationRun = consolidateSession(sessionId)

    suspend fun consolidateAssistant(assistantId: String, task: AutomationTask) = consolidateAssistant(assistantId)

    suspend fun consolidateGlobal(fullReview: Boolean, task: AutomationTask): MemoryConsolidationRun =
        consolidateGlobal(fullReview, task.modelId)

    // 手动档（记忆页沉淀钮）：SESSION/ASSISTANT/GLOBAL 三域直入（不受触发器影响）
    suspend fun organize(scope: MemoryScope)

    // TTL 扫除：过期派生会话（子代理/记忆沉淀）+ 过期沉淀 run 历史（过程工件即弃）。
    suspend fun sweepDerived(cutoff: Long)

    fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus>
}
