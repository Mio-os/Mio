package com.mine.minechat.core.domain.consolidation

import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.flow.Flow

// 记忆页面的手动整理、历史回顾及运行记录。
interface MemoryConsolidationScheduler {

    companion object {
        // 派生工件 TTL：子代理/记忆沉淀会话与 run 历史的即弃线（过程工件，结果持久）。
        const val DERIVED_TTL_MS = 24L * 60 * 60 * 1000
    }

    // 用户明确选择一个根会话及该分支的起止消息进行回顾。
    suspend fun review(sessionId: String, firstMessage: String, lastMessage: String): MemoryConsolidationRun

    // 手动档（记忆页沉淀钮）：SESSION/ASSISTANT/GLOBAL 三域直入（不受触发器影响）
    suspend fun organize(scope: MemoryScope)

    // TTL 扫除：过期派生会话（子代理/记忆沉淀）+ 过期沉淀 run 历史（过程工件即弃）。
    suspend fun sweepDerived(cutoff: Long)

    fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus>
}
