package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * [foldBlocks] 契约单测（2026-10-17 块装箱 → design/功能/块装箱/方案.md §2）：
 * 尾部 3 可折块 / 粘性块永不进盒且保序 / 计数 / ≤3 零变化。
 */
class MessageFoldTest {

    private fun chain(vararg steps: ChatMessagePart) = MessagePartBlock.ThinkingBlock(steps.toList())
    private fun text(i: Int) = MessagePartBlock.ContentBlock(ChatMessagePart.Text("正文$i"), i)
    private fun image(i: Int) = MessagePartBlock.ContentBlock(ChatMessagePart.Image("img://$i"), i)
    private fun think(t: Long) = ChatMessagePart.Thinking("思考", createdAt = t, finishedAt = t + 1)
    private fun tool(n: String) = ChatMessagePart.Tool(n, "结果")

    @Test
    fun `可折块不超过三个 - 不折`() {
        assertNull(listOf(chain(think(1)), text(1)).foldBlocks())
        // 链块 + 2 正文 = 3 个可折块（链块整块算 1，不按步数计）
        assertNull(listOf(chain(think(1), tool("a")), text(1), text(2)).foldBlocks())
    }

    @Test
    fun `恰四个可折块 - 盒一尾三`() {
        val blocks = listOf(text(0), text(1), text(2), text(3))
        val fold = blocks.foldBlocks()!!
        assertEquals(1, fold.box.size)
        assertEquals(3, fold.inline.size)
        assertEquals(0, fold.boxAt)
    }

    @Test
    fun `计数 - 思考工具正文分开数`() {
        val blocks = listOf(
            chain(think(1), tool("a"), tool("b")),
            text(0),
            chain(think(2)),
            text(1), text(2), text(3),
        )
        val fold = blocks.foldBlocks()!!
        // 6 个可折块（2 链 + 4 正文）：盒 = 链1 + 正文0 + 链2（3 块），尾 = 正文1/2/3
        assertEquals(3, fold.box.size)
        assertEquals(2, fold.boxThinking)
        assertEquals(2, fold.boxTool)
        assertEquals(1, fold.boxText)
        assertEquals(3, fold.boxTotal)
    }

    @Test
    fun `粘性块永不进盒 - 原位渲染`() {
        val blocks = listOf(text(0), image(1), text(2), text(3), image(4), text(5), text(6), text(7))
        val fold = blocks.foldBlocks()!!
        // 可折 = 6 个 text：盒 3（text0/2/3）、尾 3（text5/6/7）；两张图原位
        assertEquals(3, fold.box.size)
        assertEquals(listOf(image(1), image(4), text(5), text(6), text(7)), fold.inline)
    }

    @Test
    fun `粘性块先于盒 - 盒头插位保持原序`() {
        val blocks = listOf(image(0), text(1), text(2), text(3), text(4))
        val fold = blocks.foldBlocks()!!
        // 可折 4 个 text：盒 1（text1）、尾 3；图在盒前 ⇒ boxAt=1（先渲染图，再渲染盒）
        assertEquals(listOf(image(0), text(2), text(3), text(4)), fold.inline)
        assertEquals(1, fold.boxAt)
    }

    @Test
    fun `纯粘性消息 - 不折`() {
        assertNull(listOf(image(0), image(1), image(2), image(3), image(4)).foldBlocks())
    }

    @Test
    fun `foldKey - 链块身份与内容块下标`() {
        assertEquals("content_2", text(2).foldKey())
        val c1 = chain(think(100), tool("x"))
        val c2 = chain(think(200))
        assertEquals("chain_t100", c1.foldKey())
        assertEquals("chain_t200", c2.foldKey())
        assertEquals(c1.foldKey(), chain(think(100), tool("x"), tool("y")).foldKey()) // 尾步增长身份不变
    }
}
