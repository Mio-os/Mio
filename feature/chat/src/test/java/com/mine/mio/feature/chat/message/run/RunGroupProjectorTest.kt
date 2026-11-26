package com.mine.mio.feature.chat.message.run

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RunGroupProjectorTest {

    @Test
    fun `31 tools plus thinking and answer in one run collapse to a single AgentRun with stable key`() {
        val parts = buildList {
            add(ChatMessagePart.Thinking("先规划", createdAt = 1_000L, finishedAt = 3_500L))
            repeat(31) { idx ->
                add(ChatMessagePart.Tool(name = "tool_$idx", content = "ok_$idx", arguments = "{}", running = false, toolCallId = "call_$idx"))
            }
            add(ChatMessagePart.Text("# 结论\n已完成 31 项检查。"))
        }
        val user = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("帮我查一下")))
        val replyLive = ChatMessage("a1", ChatRole.Assistant, parts, parentId = "u1", runId = "run-1")

        val liveItems = projectConversationItems(listOf(user, replyLive), liveMessageId = "a1", activeRunId = "run-1")
        val settledItems = projectConversationItems(listOf(user, replyLive), liveMessageId = null, activeRunId = null)

        assertEquals(2, liveItems.size)
        assertTrue(liveItems[0] is ConversationItem.UserTurn)
        val liveRun = liveItems[1] as ConversationItem.AgentRun
        val settledRun = settledItems[1] as ConversationItem.AgentRun
        assertEquals("run:run-1", liveRun.itemKey)
        assertEquals(liveRun.itemKey, settledRun.itemKey)
        assertEquals(31, settledRun.summary.toolCount)
        assertEquals(2.5f, settledRun.summary.thinkingSeconds)
        assertEquals("结论", settledRun.summary.previewLine)
        assertTrue(liveRun.isLive)
        assertFalse(settledRun.isLive)
    }

    @Test
    fun `mid-run steer and SAME_RUN receipt with shared runId stay inside one AgentRun`() {
        val user = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("开始任务")))
        val seg1 = ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Tool("search", "r1")), parentId = "u1", runId = "run-steer")
        val steer = ChatMessage("inbox_1", ChatRole.User, listOf(ChatMessagePart.Text("补充约束")), parentId = "a1", source = MessageSource.USER, runId = "run-steer")
        val receipt = ChatMessage("receipt_1", ChatRole.User, listOf(ChatMessagePart.Text("子代理回报")), parentId = "inbox_1", source = MessageSource.SUBAGENT, receiptPlacement = ReceiptPlacement.SAME_RUN, runId = "run-steer")
        val seg2 = ChatMessage("a2", ChatRole.Assistant, listOf(ChatMessagePart.Text("最终答案")), parentId = "receipt_1", runId = "run-steer")

        val items = projectConversationItems(listOf(user, seg1, steer, receipt, seg2))
        assertEquals(2, items.size)
        val run = items[1] as ConversationItem.AgentRun
        assertEquals("run:run-steer", run.itemKey)
        assertNull(run.triggerMessage)
        assertEquals(4, run.segments.size)
        assertEquals("a2", run.primaryAssistant?.id)
        assertEquals("最终答案", run.summary.previewLine)
    }

    @Test
    fun `non-user trigger and reply share one AgentRun while separate runs never merge`() {
        val trigger1 = ChatMessage("t1", ChatRole.User, listOf(ChatMessagePart.Text("定时巡检")), source = MessageSource.SCHEDULE, runId = "run-sched-1")
        val reply1 = ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("巡检正常")), parentId = "t1", runId = "run-sched-1")
        val trigger2 = ChatMessage("t2", ChatRole.User, listOf(ChatMessagePart.Text("子代理新轮回报")), source = MessageSource.SUBAGENT, receiptPlacement = ReceiptPlacement.NEW_RUN, runId = "run-sub-2")
        val reply2 = ChatMessage("a2", ChatRole.Assistant, listOf(ChatMessagePart.Text("已处理")), parentId = "t2", runId = "run-sub-2")

        val items = projectConversationItems(listOf(trigger1, reply1, trigger2, reply2))
        assertEquals(2, items.size)
        val run1 = items[0] as ConversationItem.AgentRun
        val run2 = items[1] as ConversationItem.AgentRun
        assertNotEquals(run1.itemKey, run2.itemKey)
        assertEquals("t1", run1.triggerMessage?.id)
        assertEquals("a1", run1.primaryAssistant?.id)
        assertEquals("t2", run2.triggerMessage?.id)
        assertEquals("a2", run2.primaryAssistant?.id)
    }

    @Test
    fun `legacy messages without runId do not erroneously merge separate assistant turns`() {
        val g = ChatMessage("g1", ChatRole.Assistant, listOf(ChatMessagePart.Text("开场白")))
        val u = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("你好")))
        val a1 = ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("答复 1")))
        val a2 = ChatMessage("a2", ChatRole.Assistant, listOf(ChatMessagePart.Text("答复 2")))

        val items = projectConversationItems(listOf(g, u, a1, a2))
        assertEquals(4, items.size)
        assertEquals("run:g1", items[0].itemKey)
        assertEquals("user:u1", items[1].itemKey)
        assertEquals("run:a1", items[2].itemKey)
        assertEquals("run:a2", items[3].itemKey)
    }

    @Test
    fun `empty or blank-only live assistant placeholder produces no empty AgentRun`() {
        val user = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("你好")))
        val emptyLive = ChatMessage("a1", ChatRole.Assistant, emptyList(), runId = "run-live")
        val blankLive = ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("   \n\t  ")), runId = "run-live")

        val itemsEmpty = projectConversationItems(listOf(user, emptyLive), liveMessageId = "a1", activeRunId = "run-live")
        val itemsBlank = projectConversationItems(listOf(user, blankLive), liveMessageId = "a1", activeRunId = "run-live")

        assertEquals(1, itemsEmpty.size)
        assertTrue(itemsEmpty[0] is ConversationItem.UserTurn)
        assertEquals(1, itemsBlank.size)
        assertTrue(itemsBlank[0] is ConversationItem.UserTurn)
    }
}
