package com.mine.mio.core.domain.chat

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource

// 选中链的「锚 id 读取窗口」切片原语：prompt 组装与分页共用同一套边界。
// 锚记在消息 id 上，链被改写后要么仍有效、要么明确失效（返回空表，绝不静默挪位）。
object ChainWindow {

    // 一轮由人工用户消息和紧随其后（至下一条用户消息前）的成功回复组成，定时唤醒与中断回复不计轮。
    fun completedUserTurns(messages: List<ChatMessage>): List<ChatMessage> {
        val kept = hashSetOf<String>()
        var pendingUser: ChatMessage? = null
        for (m in messages) {
            when (m.role) {
                ChatRole.User -> pendingUser = m.takeIf { it.source == MessageSource.USER }
                ChatRole.Assistant -> {
                    val user = pendingUser ?: continue
                    if (m.finishedAt != null && m.stats?.interrupted != true) {
                        kept += user.id
                        kept += m.id
                    }
                }
            }
        }
        return messages.filter { it.id in kept }
    }

    // 链上最新一条摘要行的下标；无摘要 = 0（全量历史）。取最新以正确处理压缩套娃。
    fun foldStartIndex(chain: List<ChatMessage>): Int {
        val idx = chain.indexOfLast { m -> m.parts.any { it is ChatMessagePart.Summary } }
        return if (idx < 0) 0 else idx
    }

    // prompt 侧读取窗口 = 自折叠缝到链尾；无摘要则原链原样返回。调用方须交完整链进来。
    fun promptWindow(chain: List<ChatMessage>): List<ChatMessage> {
        val start = foldStartIndex(chain)
        return if (start <= 0) chain else chain.subList(start, chain.size)
    }

    // 从 fromIndex（含）起至多 limit 条；越界或 limit <= 0 返回空表，不猜不回退。
    fun window(chain: List<ChatMessage>, fromIndex: Int, limit: Int): List<ChatMessage> {
        if (limit <= 0 || fromIndex !in chain.indices) return emptyList()
        return chain.subList(fromIndex, minOf(chain.size, fromIndex + limit))
    }

    // 锚 id 读取窗口：空串 = 从链首起；锚不在链上返回空表。
    fun readFrom(chain: List<ChatMessage>, fromMessageId: String, limit: Int): List<ChatMessage> {
        if (fromMessageId.isEmpty()) return window(chain, 0, limit)
        val idx = chain.indexOfFirst { it.id == fromMessageId }
        return if (idx < 0) emptyList() else window(chain, idx, limit)
    }
}