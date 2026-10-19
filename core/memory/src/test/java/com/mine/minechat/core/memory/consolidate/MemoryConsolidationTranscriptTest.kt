package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 沉淀纯函数契约（方案 §4.1）：链+进度行 → 待整理集合；批截断；7 天窗口；transcript 预算。 */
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

    @Test
    fun `批截断只保最近 12 个用户轮`() {
        val chain = buildList {
            repeat(15) { i ->
                add(message("u$i", ChatRole.User, now + i))
                add(message("a$i", ChatRole.Assistant, now + i))
            }
        }
        val capped = capToTurnBudget(chain)
        assertEquals(12, capped.count { it.role == ChatRole.User })
        // 保尾：最早的 3 轮被切掉
        assertTrue(capped.none { it.id in setOf("u0", "u1", "u2", "a0", "a1", "a2") })
        assertTrue(capped.first().id == "u3")
        assertTrue(capped.last().id == "a14")
    }

    @Test
    fun `transcript 总量超预算保尾弃头并带位置编号`() {
        val long = "x".repeat(2_000)
        val chain = buildList {
            repeat(40) { i -> add(message("u$i", ChatRole.User, now + i, long)) }
        }
        val transcript = renderTranscript("s1", chain)
        assertTrue(transcript.length < 65_000, "transcript 应被压进预算附近，实际 ${transcript.length}")
        assertTrue(transcript.contains("更早的对话因长度预算被省略"))
        // 位置编号反映原始位置（弃头后首条编号 > 1，模型可引用原始序号）
        assertTrue(Regex("""\[\d+\] 用户:""").containsMatchIn(transcript))
    }

    @Test
    fun `助手轮单条 2k 截断带省略号`() {
        val long = "y".repeat(3_000)
        val chain = listOf(message("a1", ChatRole.Assistant, now, long))
        val transcript = renderTranscript("s1", chain)
        assertTrue(transcript.contains("..."))
        assertTrue(!transcript.contains("y".repeat(2_500)))
    }
}
