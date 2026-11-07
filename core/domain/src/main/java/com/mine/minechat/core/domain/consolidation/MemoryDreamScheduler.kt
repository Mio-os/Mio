package com.mine.minechat.core.domain.consolidation

import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.flow.Flow

// 记忆沉淀调度器接口：声明各触发时机（生成收尾/离会话/压缩后/切后台/启动补漏/手动），实现在 core:memory。
interface MemoryConsolidationScheduler {

    companion object {
        // 派生工件 TTL：子代理/记忆沉淀会话与 run 历史的即弃线（过程工件，结果持久）。
        const val DERIVED_TTL_MS = 24L * 60 * 60 * 1000
    }

    // 一轮生成成功后：闲置 2 分钟整理，积压 ≥6 轮即触发。
    fun onTurnFinished(sessionId: String)

    // 用户离开会话：立即整理，不用等空闲。
    fun onConversationLeft(sessionId: String)

    // 上下文压缩成功后：老历史刚折叠进摘要，此刻整理收益最高（有 pending 才跑）。
    fun onContextCompacted(sessionId: String)

    // 应用切后台：空闲计时未必能走完，有 pending 的现在开始。
    fun onAppHidden()

    // 应用启动时补上进程被杀前没来得及整理的对话（7 天窗口）。
    suspend fun resumePending()

    // 用户手动整理整个域：先处理待整理轮次，再清理一遍域（允许删文件）。
    fun organize(scope: MemoryScope)

    // TTL 扫除：过期派生会话（子代理/记忆沉淀）+ 过期沉淀 run 历史（过程工件即弃）。
    suspend fun sweepDerived(cutoff: Long)

    fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus>
}
