package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 沉淀纯函数契约：链+进度行 → 待整理集合；批截断；7 天窗口；transcript 预算。
class MemoryConsolidationTranscriptTest {

    private fun message(id: String, role: ChatRole, at: Long, text: String = "内容$id") =
        ChatMessage(id = id, role = role, parts = listOf(ChatMessagePart.Text(text)), createdAt = at)

    private val now = 1_000_000_000_000L

    @Test
    fun `已整理消息出局，未整理保留`() {
        val chain = listOf(
            message("m1", ChatRole.User, now - 100),
            message("m2", ChatRole.Assistant, now - 90),
            message("m3", ChatRole.User, now - 50),
        )
        val pending = computePendingMessages(chain, consolidated = setOf("m1", "m2"), now = now)
        assertEquals(listOf("m3"), pending.map { it.id })
    }

    @Test
    fun `7 天窗口外不再回灌`() {
        val eightDaysAgo = now - 8L * 24 * 60 * 60 * 1000
        val chain = listOf(
            message("old", ChatRole.User, eightDaysAgo),
            message("new", ChatRole.User, now - 100),
        )
        val pending = computePendingMessages(chain, consolidated = emptySet(), now = now)
        assertEquals(listOf("new"), pending.map { it.id })
    }

    @Test
    fun `无时间戳（createdAt=0）宽容保留`() {
        val chain = listOf(message("legacy", ChatRole.User, 0L))
        val pending = computePendingMessages(chain, consolidated = emptySet(), now = now)
        assertEquals(listOf("legacy"), pending.map { it.id })
    }

    @Test
    fun `轮数 = 用户消息数`() {
        val chain = listOf(
            message("m1", ChatRole.User, now),
            message("m2", ChatRole.Assistant, now),
            message("m3", ChatRole.Assistant, now),
        )
        assertEquals(1, countPendingTurns(chain))
    }
}
