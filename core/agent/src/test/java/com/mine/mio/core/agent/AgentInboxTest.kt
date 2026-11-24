package com.mine.mio.core.agent

import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 待送达队列单测：快照 / 撤回 / 改写 / 升级 / 两个档位的领取口径。
class AgentInboxTest {

    private fun msg(text: String) = PromptMessage("user", listOf(text))

    @Test
    fun `排队条目带预览且快照随入队更新`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerTurn(msg("第一条"), "第一条")
        inbox.offerTurn(msg("第二条"), "第二条")

        assertEquals(listOf("第一条", "第二条"), inbox.turns.value.map { it.preview })
        assertEquals(2, inbox.turns.value.size)
        assertEquals(0, inbox.steers.value.size, "排队不能混进立即档")
    }

    @Test
    fun `输入区快照按送达顺序保留正文与附件`() {
        val inbox = SessionInbox()
        val body = "正文".repeat(80)
        val parts = listOf(ChatMessagePart.Text(body), ChatMessagePart.Document("file:///note.txt", "note.txt"))
        val waiting = inbox.offerTurn(msg("稍后"), "稍后")
        val ready = inbox.offerTurn(msg(body), body.take(60), parts)
        assertTrue(inbox.promote(ready))

        val pending = inbox.pending.value
        assertEquals(listOf(ready, waiting), pending.map { it.id })
        assertEquals(PendingKind.STEER, pending.first().kind)
        assertEquals(parts, pending.first().parts)
        assertTrue(inbox.removeSteer(ready))
        assertEquals(listOf(waiting), inbox.pending.value.map { it.id })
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
    fun `两条档位物理分开：立即插话不排在排队档里`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerSteer(msg("插话"), "插话")
        inbox.offerTurn(msg("排队"), "排队")

        assertTrue(inbox.hasSteer())
        assertTrue(inbox.hasTurn())
        assertEquals(1, inbox.steers.value.size)
        assertEquals(1, inbox.turns.value.size)

        // 步边界（claim STEP）只取立即档，排队一条不动
        val claimed = inbox.claim(ClaimTarget.STEP)
        assertEquals(listOf("插话"), claimed.map { it.preview })
        assertFalse(inbox.hasSteer())
        assertTrue(inbox.hasTurn(), "步边界不得吃掉排队项")

        // 整轮边界（claim TURN）取排队那条
        assertEquals(listOf("排队"), inbox.claim(ClaimTarget.TURN).map { it.preview })
        assertFalse(inbox.hasTurn())
    }

    @Test
    fun `claim TURN：先清立即档，再多取排队一条`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerSteer(msg("立即一"), "立即一")
        inbox.offerSteer(msg("立即二"), "立即二")
        inbox.offerTurn(msg("排队一"), "排队一")
        inbox.offerTurn(msg("排队二"), "排队二")

        val claimed = inbox.claim(ClaimTarget.TURN)
        // 顺序：立即档在前、排队那条在后（与 DSH claim 逐字一致）
        assertEquals(listOf("立即一", "立即二", "排队一"), claimed.map { it.preview })
        assertEquals(1, inbox.turns.value.size, "排队档一次只取一条")
    }

    @Test
    fun `升级：排队项挪到立即档，下一步生效`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        val id = inbox.offerTurn(msg("要立即的"), "要立即的")

        assertTrue(inbox.promote(id))
        assertFalse(inbox.hasTurn())
        assertEquals(1, inbox.steers.value.size)
        assertEquals("要立即的", inbox.steers.value.single().preview)
        // 已升级 ⇒ 步边界就能领到
        assertEquals(listOf("要立即的"), inbox.claim(ClaimTarget.STEP).map { it.preview })
    }

    @Test
    fun `升级不存在的条目返回 false`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        assertFalse(inbox.promote("nope"))
    }

    @Test
    fun `改写：原位替换且不动档位与顺序`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        val first = inbox.offerTurn(msg("原文一"), "原文一")
        inbox.offerTurn(msg("原文二"), "原文二")

        assertTrue(inbox.replace(first, msg("改后一"), "改后一"))
        assertEquals(listOf("改后一", "原文二"), inbox.turns.value.map { it.preview })
        assertFalse(inbox.replace("nope", msg("x"), "x"), "不存在的条目返回 false")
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
    fun `takeNext 立即档优先`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerTurn(msg("排队"), "排队")
        inbox.offerSteer(msg("立即"), "立即")

        assertEquals(PendingKind.STEER, inbox.takeNext()!!.kind, "立即档必须先送达")
        assertEquals(PendingKind.TURN, inbox.takeNext()!!.kind)
    }

    @Test
    fun `恢复：按 kind 还原到各自档位`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.restore(
            listOf(
                PendingInput("s1", PendingKind.STEER, "立即", msg("立即")),
                PendingInput("t2", PendingKind.TURN, "排队", msg("排队")),
            ),
        )

        assertEquals(1, inbox.steers.value.size)
        assertEquals(1, inbox.turns.value.size)
        assertTrue(inbox.hasSteer())
        assertTrue(inbox.hasTurn())
    }

    // ---- 两段式领取（persist-then-claim，对齐 ZCode steering 的先落库再进历史） ----

    @Test
    fun `peekSteers 只读不出队，confirmSteers 才移除`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        inbox.offerSteer(msg("插话一"), "插话一")
        inbox.offerSteer(msg("插话二"), "插话二")

        val peeked = inbox.peekSteers()
        assertEquals(listOf("插话一", "插话二"), peeked.map { it.preview })
        assertEquals(2, inbox.steers.value.size, "peek 不得取走条目")

        inbox.confirmSteers(peeked)
        assertTrue(inbox.steers.value.isEmpty(), "confirm 后立即档清空")
        assertFalse(inbox.hasSteer())
    }

    @Test
    fun `confirmSteers 幂等且只删命中 id（部分被撤回静默跳过）`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        val first = inbox.offerSteer(msg("插话一"), "插话一")
        inbox.offerSteer(msg("插话二"), "插话二")
        val firstItem = inbox.peekSteers().first { it.id == first }

        inbox.confirmSteers(listOf(firstItem))
        assertEquals(listOf("插话二"), inbox.steers.value.map { it.preview }, "只删命中的那条")
        inbox.confirmSteers(listOf(firstItem)) // 重复 confirm：已不在档，无副作用
        assertEquals(listOf("插话二"), inbox.steers.value.map { it.preview })
    }

    @Test
    fun `未 confirm 的条目可被用户撤回（两段式不挡撤回）`() {
        val inbox = AgentInbox<List<PromptMessage>>()
        val id = inbox.offerSteer(msg("要撤的"), "要撤的")
        inbox.peekSteers() // peek 之后条目仍在档

        assertTrue(inbox.removeSteer(id), "peek 过的条目仍可撤回")
        assertTrue(inbox.steers.value.isEmpty())
    }

    @Test
    fun `跨会话及重启重建后排队行 ID 全局唯一不碰撞`() {
        val sessionA = SessionInbox()
        val sessionB = SessionInbox()
        val idA = sessionA.offerTurn(msg("A"), "A")
        val idB = sessionB.offerTurn(msg("B"), "B")
        val steerA = sessionA.offerSteer(msg("SA"), "SA")
        val steerB = sessionB.offerSteer(msg("SB"), "SB")

        val afterRestart = SessionInbox()
        val idRestart = afterRestart.offerTurn(msg("重启后"), "重启后")

        val rowIds = setOf(inboxRowId(idA), inboxRowId(idB), inboxRowId(steerA), inboxRowId(steerB), inboxRowId(idRestart))
        assertEquals(5, rowIds.size, "不同会话或重启后的 inboxRowId 不得碰撞：$rowIds")
    }
}
