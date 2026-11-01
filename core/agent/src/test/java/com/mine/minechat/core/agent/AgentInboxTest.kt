package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 待送达队列（2026-11-02 二拍：插话与排队合一）：快照 / 撤回 / FIFO / 每条只取一条。 */
class AgentInboxTest {

    private fun msg(text: String) = PromptMessage("user", listOf(text))

    @Test
    fun `排队条目带预览且快照随入队更新`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerTurn(msg("第一条"), "第一条")
        inbox.offerTurn(msg("第二条"), "第二条")

        assertEquals(listOf("第一条", "第二条"), inbox.turns.value.map { it.preview })
        assertEquals(2, inbox.turns.value.size)
    }

    @Test
    fun `撤回指定条目后不再出队`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        val id = inbox.offerTurn(msg("要撤的"), "要撤的")
        inbox.offerTurn(msg("留下的"), "留下的")

        assertTrue(inbox.removeTurn(id))
        assertFalse(inbox.removeTurn(id), "重复撤回应返回 false")
        assertEquals(listOf("留下的"), inbox.turns.value.map { it.preview })
    }

    @Test
    fun `takeNext 按先进先出且同步移除快照`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerTurn(msg("A"), "A")
        inbox.offerTurn(msg("B"), "B")

        val first = inbox.takeNext()
        assertEquals("A", first!!.message.texts.single(), "应先进先出")
        assertEquals(1, inbox.turns.value.size, "取走一条后快照应少一条")

        assertTrue(inbox.takeNext() != null)
        assertNull(inbox.takeNext(), "取空后返回 null")
        assertFalse(inbox.hasTurn())
    }

    @Test
    fun `插话与排队同一条队列：按入队顺序送达，互不插队`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerSteer(msg("插话"), "插话")
        inbox.offerTurn(msg("排队"), "排队")

        assertTrue(inbox.hasSteer())
        assertTrue(inbox.hasTurn())
        // 先入队的插话先送达，且一次只取一条（另一条仍在队列）
        assertEquals(PendingKind.STEER, inbox.takeNext()!!.kind)
        assertFalse(inbox.hasSteer())
        assertTrue(inbox.hasTurn(), "取走插话不应影响排队")
        assertEquals(PendingKind.TURN, inbox.takeNext()!!.kind)
        assertFalse(inbox.hasTurn())
    }
}
