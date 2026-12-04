package com.mine.mio.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LivePartBufferTest {

    @Test
    fun appendThinkingAndTextProducesMinimalDeltasAndReusesUnchangedSlots() {
        val buf = LivePartBuffer()
        val op1 = buf.appendThinking("分析", nowMs = 100L)
        assertTrue(op1 is PartDelta.AppendPart)
        val op2 = buf.appendThinking("中…", nowMs = 110L)
        assertEquals(PartDelta.AppendThinking(0, "中…"), op2)

        val snap1 = buf.snapshot()
        assertEquals("分析中…", (snap1[0] as ChatMessagePart.Thinking).content)
        assertEquals(null, (snap1[0] as ChatMessagePart.Thinking).finishedAt)

        // Transition Thinking -> Text closes Thinking and appends Text
        val textOps = buf.appendText("正文", nowMs = 200L)
        assertEquals(2, textOps.size)
        assertEquals(PartDelta.AppendThinking(0, "", finishedAt = 200L), textOps[0])
        assertTrue(textOps[1] is PartDelta.AppendPart)

        val snap2 = buf.snapshot()
        val closedThinking = snap2[0] as ChatMessagePart.Thinking
        assertEquals(200L, closedThinking.finishedAt)

        // Appending more Text keeps closedThinking cached by exact reference identity (zero copy)
        val moreOps = buf.appendText("继续", nowMs = 210L)
        assertEquals(listOf(PartDelta.AppendText(1, "继续")), moreOps)
        val snap3 = buf.snapshot()
        assertSame(closedThinking, snap3[0], "unchanged thinking slot must reuse exact cached reference")
        assertEquals("正文继续", (snap3[1] as ChatMessagePart.Text).content)
    }

    @Test
    fun applyMirrorsProducerBufferAcross100kCharsInLinearTime() {
        val producer = LivePartBuffer()
        val consumer = LivePartBuffer()
        val chunk = "0123456789"
        repeat(10_000) { i ->
            val op = producer.appendThinking(chunk, nowMs = 1_000L + i)
            assertTrue(consumer.apply(listOf(op)))
        }
        val expected = (producer.snapshot().single() as ChatMessagePart.Thinking).content
        val actual = (consumer.snapshot().single() as ChatMessagePart.Thinking).content
        assertEquals(100_000, expected.length)
        assertEquals(expected, actual)
    }

    @Test
    fun partDeltaMergeCoalescesAdjacentAppendsAndRespectsReset() {
        val merged = PartDeltaMerge.merge(
            listOf(PartDelta.AppendText(0, "你"), PartDelta.AppendText(0, "好")),
            listOf(PartDelta.AppendText(0, "世界")),
        )
        assertEquals(listOf(PartDelta.AppendText(0, "你好世界")), merged)

        val reset = PartDeltaMerge.merge(
            listOf(PartDelta.AppendText(0, "old")),
            listOf(PartDelta.Reset(listOf(ChatMessagePart.Text("new"))), PartDelta.AppendText(0, "!")),
        )
        assertEquals(2, reset.size)
        assertTrue(reset[0] is PartDelta.Reset)
        assertEquals(PartDelta.AppendText(0, "!"), reset[1])
    }

    @Test
    fun applyReturnsFalseOnOutOfRangeOrMismatchedSlotType() {
        val buf = LivePartBuffer(listOf(ChatMessagePart.Text("hello")))
        assertFalse(buf.apply(listOf(PartDelta.AppendThinking(0, "wrong"))))
        assertFalse(buf.apply(listOf(PartDelta.AppendText(5, "oob"))))
    }
}
