package com.mine.minechat.core.tools.local

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole

// fork 窗口选取（纯函数 JVM 可测，2026-11-09 派发统一）：
// 从链尾回收到字符预算为止，切口对齐轮边界（用户消息起）——子代理 fork 只拿「最新的规划窗口」，
// 拷贝按消息树结构保真（见 SessionForkRepository.forkWindow），不再是文本转述前置。
internal fun forkWindowIds(messages: List<ChatMessage>, maxChars: Int): List<String> {
    if (messages.isEmpty() || maxChars <= 0) return emptyList()
    // 每条消息的正文长度（Text 段拼接；纯图/工具消息计 0）
    val lengths = messages.map { m ->
        m.parts.filterIsInstance<ChatMessagePart.Text>().sumOf { it.content.length }
    }
    var total = 0
    var start = messages.size
    for (i in messages.indices.reversed()) {
        val len = lengths[i]
        // 至少保最末一条（单条超预算也不许空窗）
        if (total + len > maxChars && start < messages.size) break
        total += len
        start = i
    }
    if (start >= messages.size) return emptyList()
    // 切口对齐轮边界：窗口首条若非用户消息，前移到窗口内第一条用户消息；整窗无用户消息则原样保留
    val firstUser = (start until messages.size).firstOrNull { messages[it].role == ChatRole.User } ?: start
    return messages.subList(firstUser, messages.size).map { it.id }
}
