package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatRole

/**
 * 沉淀整理的待整理计算 + transcript 拼装（纯函数，JVM 单测门 §4.1 MemoryProgressTest 的靶子）。
 *
 * 预算（方案 §3.10）：单会话单批 12 轮、用户轮 8k / 助手轮 2k 字符截断、总量 60k、补漏窗口 7 天。
 */
object ConsolidationBudget {
    /** 单会话单批轮数。 */
    const val MAX_TURNS_PER_CONVERSATION = 12

    /** transcript 总字符预算。 */
    const val MAX_TRANSCRIPT_LENGTH = 60_000

    /** 用户轮单条字符预算。 */
    const val USER_TURN_BUDGET = 8_000

    /** 助手轮单条字符预算。 */
    const val ASSISTANT_TURN_BUDGET = 2_000

    /** 启动补漏窗口。 */
    const val PENDING_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

    /** GLOBAL 单批会话数。 */
    const val MAX_CONVERSATIONS_PER_RUN = 8
}

/**
 * 待整理消息 = 链上消息 ∖ 已整理进度行，再过 7 天窗口（窗口外不再回灌）。
 * createdAt==0（旧数据/无时间戳）宽容保留——不因迁移字段缺时间就丢内容。
 */
internal fun computePendingMessages(
    messages: List<ChatMessage>,
    consolidated: Set<String>,
    now: Long = System.currentTimeMillis(),
    windowMs: Long = ConsolidationBudget.PENDING_WINDOW_MS,
): List<ChatMessage> = messages.filter { message ->
    message.id !in consolidated && (message.createdAt == 0L || now - message.createdAt <= windowMs)
}

/** 待整理「轮数」= 待整理消息里的用户消息数（用户消息 = 一轮之始）。 */
internal fun countPendingTurns(pending: List<ChatMessage>): Int =
    pending.count { it.role == ChatRole.User }

/** 单批上限：从尾部往回收，凑满 [ConsolidationBudget.MAX_TURNS_PER_CONVERSATION] 个用户轮即止；切口对齐轮边界（保整轮配对）。 */
internal fun capToTurnBudget(messages: List<ChatMessage>): List<ChatMessage> {
    var userCount = 0
    for (i in messages.indices.reversed()) {
        if (messages[i].role != ChatRole.User) continue
        userCount++
        if (userCount <= ConsolidationBudget.MAX_TURNS_PER_CONVERSATION) continue
        // 第 13 轮（自尾数）连同其后的助手行整轮丢弃，从下一个用户轮起保留
        val keepFrom = ((i + 1) until messages.size).firstOrNull { j -> messages[j].role == ChatRole.User }
        return if (keepFrom == null) emptyList() else messages.subList(keepFrom, messages.size)
    }
    return messages
}

/**
 * transcript 文本（单一会话）：位置编号 + 按角色截断（用户 8k / 助手 2k），总量超预算时**保尾弃头**
 * （最新对话最重要），被截断的条目尾注 "..."。
 */
internal fun renderTranscript(
    sessionId: String,
    messages: List<ChatMessage>,
): String {
    if (messages.isEmpty()) return ""
    val turns = messages.map { message -> message.toTurnText() }
    var total = turns.sumOf { it.length }
    var start = 0
    while (total > ConsolidationBudget.MAX_TRANSCRIPT_LENGTH && start < turns.size) {
        total -= turns[start].length
        start++
    }
    val numbered = turns.subList(start, turns.size).mapIndexed { index, text ->
        "[${start + index + 1}] $text"
    }
    return buildString {
        appendLine("<conversation session=\"$sessionId\">")
        if (start > 0) appendLine("(更早的对话因长度预算被省略)")
        numbered.forEach { appendLine(it) }
        append("</conversation>")
    }
}

private fun ChatMessage.toTurnText(): String {
    val budget = if (role == ChatRole.User) {
        ConsolidationBudget.USER_TURN_BUDGET
    } else {
        ConsolidationBudget.ASSISTANT_TURN_BUDGET
    }
    val label = if (role == ChatRole.User) "用户" else "助手"
    val text = parts.filterIsInstance<com.mine.minechat.core.model.ChatMessagePart.Text>()
        .joinToString("\n") { it.content }
        .trim()
    return if (text.length <= budget) "$label: $text" else "$label: ${text.take(budget)}..."
}
