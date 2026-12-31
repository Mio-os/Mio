package com.mine.mio.feature.chat.message.parts.a2ui

import com.mine.mio.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class A2uiStreamSplitterTest {

    private fun feedAll(vararg chunks: String): List<A2uiSplitEvent> {
        val splitter = A2uiStreamSplitter()
        return chunks.flatMap { splitter.feed(it) }
    }

    @Test
    fun `无标签全文透传`() {
        val events = feedAll("你好", "，世界")
        assertEquals(listOf(A2uiSplitEvent.Prose("你好"), A2uiSplitEvent.Prose("，世界")), events)
    }

    @Test
    fun `整块一次到达`() {
        val events = feedAll("前文<a2ui-json>[{\"a\":1}]</a2ui-json>后文")
        assertEquals(
            listOf(
                A2uiSplitEvent.Prose("前文"),
                A2uiSplitEvent.BlockOpened,
                A2uiSplitEvent.BlockAppended("[{\"a\":1}]"),
                A2uiSplitEvent.BlockAppended("</a2ui-json>"),
                A2uiSplitEvent.BlockClosed,
                A2uiSplitEvent.Prose("后文"),
            ),
            events,
        )
    }

    @Test
    fun `标签跨 chunk 劈半不丢不裂`() {
        val events = feedAll("前文<a2ui", "-json>[1", "]</a2ui", "-json>后文")
        assertEquals(
            listOf(
                A2uiSplitEvent.Prose("前文"),
                A2uiSplitEvent.BlockOpened,
                A2uiSplitEvent.BlockAppended("[1"),
                A2uiSplitEvent.BlockAppended("]"),
                A2uiSplitEvent.BlockAppended("</a2ui-json>"),
                A2uiSplitEvent.BlockClosed,
                A2uiSplitEvent.Prose("后文"),
            ),
            events,
        )
    }

    @Test
    fun `标签前缀尾巴扣住不放行直到定界`() {
        val s = A2uiStreamSplitter()
        assertEquals(listOf(A2uiSplitEvent.Prose("正文")), s.feed("正文<a2ui-"))
        assertEquals(listOf(A2uiSplitEvent.Prose("<a2ui-x")), s.feed("x"))
    }

    @Test
    fun `紧邻开标签的栅栏剥掉`() {
        val events = feedAll("说明文字\n```json\n<a2ui-json>[1]</a2ui-json>\n```")
        assertEquals(
            listOf(
                A2uiSplitEvent.Prose("说明文字\n"),
                A2uiSplitEvent.BlockOpened,
                A2uiSplitEvent.BlockAppended("[1]"),
                A2uiSplitEvent.BlockAppended("</a2ui-json>"),
                A2uiSplitEvent.BlockClosed,
            ),
            events,
        )
    }

    @Test
    fun `收尾栅栏跨 chunk 劈半也吞掉`() {
        val events = feedAll("<a2ui-json>[1]</a2ui-json>\n", "`", "``后文")
        assertEquals(
            listOf(
                A2uiSplitEvent.BlockOpened,
                A2uiSplitEvent.BlockAppended("[1]"),
                A2uiSplitEvent.BlockAppended("</a2ui-json>"),
                A2uiSplitEvent.BlockClosed,
                A2uiSplitEvent.Prose("后文"),
            ),
            events,
        )
    }

    @Test
    fun `多块序列各自独立`() {
        val events = feedAll("A<a2ui-json>[1]</a2ui-json>B<a2ui-json>[2]</a2ui-json>C")
        assertEquals(
            listOf(
                A2uiSplitEvent.Prose("A"),
                A2uiSplitEvent.BlockOpened,
                A2uiSplitEvent.BlockAppended("[1]"),
                A2uiSplitEvent.BlockAppended("</a2ui-json>"),
                A2uiSplitEvent.BlockClosed,
                A2uiSplitEvent.Prose("B"),
                A2uiSplitEvent.BlockOpened,
                A2uiSplitEvent.BlockAppended("[2]"),
                A2uiSplitEvent.BlockAppended("</a2ui-json>"),
                A2uiSplitEvent.BlockClosed,
                A2uiSplitEvent.Prose("C"),
            ),
            events,
        )
    }

    @Test
    fun `块内正文含假标签字样不误伤`() {
        val events = feedAll("<a2ui-json>[\"x<a2ui-json>y\"]</a2ui-json>")
        assertEquals(
            listOf(
                A2uiSplitEvent.BlockOpened,
                A2uiSplitEvent.BlockAppended("[\"x<a2ui-json>y\"]"),
                A2uiSplitEvent.BlockAppended("</a2ui-json>"),
                A2uiSplitEvent.BlockClosed,
            ),
            events,
        )
    }

    @Test
    fun `close 收口放行扣住的尾巴`() {
        val s = A2uiStreamSplitter()
        val fed = s.feed("正文<a2ui-json>[1")
        val events = fed + s.close()
        assertEquals(
            listOf(
                A2uiSplitEvent.Prose("正文"),
                A2uiSplitEvent.BlockOpened,
                A2uiSplitEvent.BlockAppended("[1"),
            ),
            events,
        )
    }

    @Test
    fun `close 块外尾巴收口`() {
        val s = A2uiStreamSplitter()
        val fed = s.feed("abc<a2ui")
        val events = fed + s.close()
        assertEquals(listOf(A2uiSplitEvent.Prose("abc"), A2uiSplitEvent.Prose("<a2ui")), events)
    }

    @Test
    fun `expandA2uiBlocks 展示层按需劈分且无标签零分配`() {
        val plain = listOf(ChatMessagePart.Text("普通正文"))
        assertSame(plain, plain.expandA2uiBlocks())

        val mixed = listOf(
            ChatMessagePart.Text("前文<a2ui-json>[{\"a\":1}]</a2ui-json>后文"),
            ChatMessagePart.A2ui("<a2ui-json>[{\"legacy\":true}]</a2ui-json>"),
        ).expandA2uiBlocks()
        assertEquals(4, mixed.size)
        assertEquals(ChatMessagePart.Text("前文"), mixed[0])
        val firstCard = mixed[1] as ChatMessagePart.A2ui
        assertTrue(firstCard.closed)
        assertEquals(ChatMessagePart.Text("后文"), mixed[2])
        assertTrue((mixed[3] as ChatMessagePart.A2ui).closed)

        val streaming = listOf(ChatMessagePart.Text("开始<a2ui-json>[{\"a\":1}")).expandA2uiBlocks()
        assertEquals(2, streaming.size)
        assertFalse((streaming[1] as ChatMessagePart.A2ui).closed)
    }
}
