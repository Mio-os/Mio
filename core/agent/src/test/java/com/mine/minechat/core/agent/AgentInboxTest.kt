package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 输入邮箱 4 例：排队快照 / 撤回 / 出队顺序 / steer 与 turn 互不干扰（对齐 DSH 排队条语义）。 */
class AgentInboxTest {

    private fun msg(text: String) = PromptMessage("user", listOf(text))

    @Test
    fun `排队条目带预览且快照随入队更新`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerTurn(listOf(msg("第一条")), "第一条")
        inbox.offerTurn(listOf(msg("第二条")), "第二条")

        assertEquals(listOf("第一条", "第二条"), inbox.turns.value.map { it.preview })
        assertEquals(2, inbox.turns.value.size)
    }

    @Test
    fun `撤回指定条目后不再出队`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        val id = inbox.offerTurn(listOf(msg("要撤的")), "要撤的")
        inbox.offerTurn(listOf(msg("留下的")), "留下的")

        assertTrue(inbox.removeTurn(id))
        assertFalse(inbox.removeTurn(id), "重复撤回应返回 false")
        assertEquals(listOf("留下的"), inbox.turns.value.map { it.preview })
        assertEquals("留下的", inbox.turns.value.single().preview)
    }

    @Test
    fun `出队按先进先出且同步移除快照`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerTurn(listOf(msg("A")), "A")
        inbox.offerTurn(listOf(msg("B")), "B")

        val first = inbox.drainTurn()
        assertEquals("A", first!!.second.first().texts.single(), "应先进先出")
        assertEquals(1, inbox.turns.value.size, "出队后快照应少一条")

        val second = inbox.drainTurn()
        assertTrue(second != null)
        assertNull(inbox.drainTurn(), "取空后返回 null")
        assertFalse(inbox.hasTurn())
    }

    @Test
    fun `steer 与 turn 两条队列互不干扰`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerSteer(msg("插话"), "插话")
        inbox.offerTurn(listOf(msg("排队")), "排队")

        assertTrue(inbox.hasSteer())
        assertTrue(inbox.hasTurn())
        assertEquals(1, inbox.drainStep().size)
        assertFalse(inbox.hasSteer())
        assertTrue(inbox.hasTurn(), "领走 steer 不应影响排队")
    }
}