package com.mine.minechat.core.domain.consolidation

import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MessageSource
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

    suspend fun consolidateSession(sessionId: String, task: AutomationTask): MemoryConsolidationRun = consolidateSession(sessionId)

    // 用户明确选择一个根会话及该分支的起止消息进行回顾。
    suspend fun review(sessionId: String, firstMessage: String, lastMessage: String): MemoryConsolidationRun

    // 手动档（记忆页沉淀钮）：SESSION/ASSISTANT/GLOBAL 三域直入（不受触发器影响）
    suspend fun organize(scope: MemoryScope)

    // TTL 扫除：过期派生会话（子代理/记忆沉淀）+ 过期沉淀 run 历史（过程工件即弃）。
    suspend fun sweepDerived(cutoff: Long)

    fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus>
}

// 只有用户实际发送、且已有完成回复的轮次可作为整理来源。
fun completedMemoryConversation(messages: List<ChatMessage>): List<ChatMessage> {
    val users = messages.filter { it.role == ChatRole.User && it.source == MessageSource.USER }.mapTo(hashSetOf()) { it.id }
    val replies = messages.filter { it.role == ChatRole.Assistant && it.finishedAt != null && it.stats?.interrupted != true && it.parentId in users }
    val ids = replies.flatMapTo(hashSetOf()) { listOf(it.parentId, it.id) }
    return messages.filter { it.id in ids }
}

// 立即执行当前记忆自动化，允许只重试一个仍在任务范围内的来源。
interface MemoryAutomationLauncher {
    suspend fun runMemory(taskId: String, sessionId: String? = null)
}
