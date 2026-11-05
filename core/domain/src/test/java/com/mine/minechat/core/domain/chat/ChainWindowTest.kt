package com.mine.minechat.core.domain.chat

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

// [ChainWindow] 契约测试：窗口边界是锚 id 语义；折叠缝取链上最新摘要
class ChainWindowTest {

    private fun msg(id: String, vararg parts: ChatMessagePart) =
        ChatMessage(id = id, role = ChatRole.Assistant, parts = parts.toList())

    private fun text(id: String) = msg(id, ChatMessagePart.Text(id))

    private fun summary(id: String, from: String, to: String) =
        msg(id, ChatMessagePart.Summary("摘要 $from~$to", from, to))

    // 未压缩链：折叠缝在链首 = 全量历史。
    @Test
    fun `无摘要时折叠缝是链首`() {
        val chain = listOf(text("a"), text("b"), text("c"))
        assertEquals(0, ChainWindow.foldStartIndex(chain))
        assertEquals(chain, ChainWindow.window(chain, ChainWindow.foldStartIndex(chain), 100))
    }

    // 空链不炸（会话刚建、开场白未播种）。
    @Test
    fun `空链折叠缝为 0 且窗口为空`() {
        assertEquals(0, ChainWindow.foldStartIndex(emptyList()))
        assertTrue(ChainWindow.window(emptyList(), 0, 10).isEmpty())
        assertTrue(ChainWindow.readFrom(emptyList(), "", 10).isEmpty())
    }

    // 压缩后的链：折叠缝 = 链上最新摘要。
    @Test
    fun `折叠缝取链上最新摘要行`() {
        val chain = listOf(text("g1"), text("g2"), summary("S", "g1", "g2"), text("k1"), text("k2"))
        assertEquals(2, ChainWindow.foldStartIndex(chain))
        assertEquals(listOf("S", "k1", "k2"), ChainWindow.window(chain, 2, 100).map { it.id })
    }

    // 套娃压缩取最外层摘要，防已折叠历史被捞回上下文。
    @Test
    fun `套娃压缩取最外层摘要`() {
        val chain = listOf(
            summary("S1", "g1", "g2"), text("m1"), text("m2"),
            summary("S2", "S1", "m2"), text("k1"),
        )
        assertEquals(3, ChainWindow.foldStartIndex(chain))
        assertEquals(listOf("S2", "k1"), ChainWindow.window(chain, 3, 100).map { it.id })
    }

    // 折叠缝认定只看 part 类型，不看时间戳。
    @Test
    fun `摘要认定只看 part 类型`() {
        val chain = listOf(
            ChatMessage(id = "x", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text("no")), createdAt = 999),
            ChatMessage(id = "y", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Summary("s", "a", "b")), createdAt = 1),
        )
        assertEquals(1, ChainWindow.foldStartIndex(chain))
    }

    // 锚 id 窗口：从锚（含锚）向后取 limit 条。
    @Test
    fun `锚 id 窗口含锚且受 limit 截断`() {
        val chain = (1..10).map { text("m$it") }
        assertEquals(listOf("m5", "m6", "m7"), ChainWindow.readFrom(chain, "m5", 3).map { it.id })
    }

    // limit 超出剩余长度只取到链尾。
    @Test
    fun `limit 超长只到链尾`() {
        val chain = listOf(text("a"), text("b"), text("c"))
        assertEquals(listOf("b", "c"), ChainWindow.readFrom(chain, "b", 99).map { it.id })
    }

    // 空锚 = 从链首起（合法形态，区别于锚失效）。
    @Test
    fun `空锚从链首起`() {
        val chain = listOf(text("a"), text("b"), text("c"))
        assertEquals(listOf("a", "b"), ChainWindow.readFrom(chain, "", 2).map { it.id })
    }

    // 锚失效明确返回空，绝不静默回退链首。
    @Test
    fun `锚不在链上返回空而不是回退链首`() {
        val chain = listOf(text("a"), text("b"), text("c"))
        assertTrue(ChainWindow.readFrom(chain, "gone", 10).isEmpty())
    }

    // limit <= 0 返回空表，不给「全量」危险默认。
    @Test
    fun `非正 limit 返回空`() {
        val chain = listOf(text("a"), text("b"))
        assertTrue(ChainWindow.readFrom(chain, "a", 0).isEmpty())
        assertTrue(ChainWindow.readFrom(chain, "", -1).isEmpty())
        assertTrue(ChainWindow.window(chain, 0, 0).isEmpty())
    }

    // 越界 fromIndex 返回空，不 clamp。
    @Test
    fun `越界起点返回空`() {
        val chain = listOf(text("a"), text("b"))
        assertTrue(ChainWindow.window(chain, 2, 5).isEmpty())
        assertTrue(ChainWindow.window(chain, -1, 5).isEmpty())
    }

    // 未压缩：prompt 窗口即原链同一实例，零行为变化。
    @Test
    fun `无摘要时prompt窗口是原链`() {
        val chain = listOf(text("a"), text("b"), text("c"))
        assertSame(chain, ChainWindow.promptWindow(chain))
        assertTrue(ChainWindow.promptWindow(emptyList()).isEmpty())
    }

    // 压缩后：prompt 窗口自摘要起算，缝前老行不进 prompt。
    @Test
    fun `有摘要时prompt窗口自摘要起`() {
        val chain = listOf(text("g1"), text("g2"), summary("S", "g1", "g2"), text("k1"), text("k2"))
        assertEquals(listOf("S", "k1", "k2"), ChainWindow.promptWindow(chain).map { it.id })
    }

    // 重生成走截断链：prompt 窗口自截断链中最新摘要起算。
    @Test
    fun `截断链上取其中的最新摘要`() {
        val chain = listOf(
            text("g1"), summary("S1", "g0", "g1"), text("m1"),
            summary("S2", "S1", "m1"), text("k1"),
        )
        assertEquals(listOf("S2", "k1"), ChainWindow.promptWindow(chain.take(5)).map { it.id })
        assertEquals(listOf("S1", "m1"), ChainWindow.promptWindow(chain.take(3)).map { it.id })
    }
}