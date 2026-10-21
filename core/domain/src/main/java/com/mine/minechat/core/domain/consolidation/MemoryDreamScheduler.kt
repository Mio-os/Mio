package com.mine.minechat.core.domain.consolidation

import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.flow.Flow

/**
 * 记忆沉淀调度器接口（方案 D5；实现在 core:memory）。
 * 什么时候整理由本接口的触发方决定（feature:chat 生成收尾 / 会话切换、app ON_STOP / 启动补漏 / 记忆页手动）；
 * 整理本身 = 后台 agent 蒸馏，失败不自动重试（新轮次或手动才再触发）。
 */
interface MemoryConsolidationScheduler {

    /** 一轮生成成功后：闲置 2 分钟整理，积压 ≥6 轮即触发。 */
    fun onTurnFinished(sessionId: String)

    /** 用户离开会话：不会马上再有新消息，不用等到空闲。 */
    fun onConversationLeft(sessionId: String)

    /**
     * 上下文压缩成功后（P4-T7 第⑥触发器，方案 D11）：老历史刚被折叠进摘要行，
     * 此刻整理一轮收益最高（有 pending 才跑；对齐 Letta「压缩时做梦」/ Anthropic「清场前存记忆」）。
     */
    fun onContextCompacted(sessionId: String)

    /** 应用切后台：之后空闲计时不一定还能走完，有 pending 的现在开始。 */
    fun onAppHidden()

    /** 应用启动时补上进程被杀前没来得及整理的对话（7 天窗口）。 */
    suspend fun resumePending()

    /** 用户手动整理整个域：先处理所有待整理的轮次，再把域清理一遍（允许删文件）。 */
    fun organize(scope: MemoryScope)

    fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus>
}
