package com.mine.minechat.core.a2ui

import kotlin.test.Test
import kotlin.test.assertEquals

// 流分裂器单测：标签跨 chunk 劈半 / 块外正文透传 / 栅栏剥除 / 多块序列 / 收口语义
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
        // "<a2ui-" 是开标签前缀：扣住不放行；下个 chunk 证伪（x）后原样放行——不丢不猜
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
        // 块内出现 "<a2ui-json>" 字样（如模型在 JSON 字符串里举例）——块内只认闭标签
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
        // "<a2ui" 断流时不是完整标签：按正文原样放行（不吞不猜）
        assertEquals(listOf(A2uiSplitEvent.Prose("abc"), A2uiSplitEvent.Prose("<a2ui")), events)
    }
}
