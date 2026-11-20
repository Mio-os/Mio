package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatRole

// 日常整理按七天增量取材，每个执行窗口最多十二轮。
object ConsolidationBudget {
    // 单会话单批轮数。
    const val MAX_TURNS_PER_CONVERSATION = 12

    // 启动补漏窗口。
    const val PENDING_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

}

// 待整理消息 = 链上消息 ∖ 已整理进度行，再过 7 天窗口；createdAt==0 宽容保留。
internal fun computePendingMessages(
    messages: List<ChatMessage>,
    consolidated: Set<String>,
    now: Long = System.currentTimeMillis(),
    windowMs: Long = ConsolidationBudget.PENDING_WINDOW_MS,
): List<ChatMessage> = messages.filter { message ->
    message.id !in consolidated && (message.createdAt == 0L || now - message.createdAt <= windowMs)
}

// 待整理「轮数」= 待整理消息里的用户消息数（用户消息 = 一轮之始）。
internal fun countPendingTurns(pending: List<ChatMessage>): Int =
    pending.count { it.role == ChatRole.User }
