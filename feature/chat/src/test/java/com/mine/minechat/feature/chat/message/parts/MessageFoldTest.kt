package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * [foldBlocks] 契约单测（2026-10-17 块装箱二拍：纯链步数规则 + 完成态全收 → design/功能/块装箱/方案.md §2）：
 * 尾窗 3 / 超限链卡（>3 步）即收 / 流式在飞豁免 / 完成态只留最终正文 / 粘性块永不进盒 / ≤3 零变化。
 */
class MessageFoldTest {

    private fun chain(vararg steps: ChatMessagePart) = MessagePartBlock.ThinkingBlock(steps.toList())
    private fun chainN(n: Int) = chain(*Array(n) { i -> think(100L + i) })
    private fun text(i: Int) = MessagePartBlock.ContentBlock(ChatMessagePart.Text("正文$i"), i)
    private fun image(i: Int) = MessagePartBlock.ContentBlock(ChatMessagePart.Image("img://$i"), i)
    private fun think(t: Long) = ChatMessagePart.Thinking("思考", createdAt = t, finishedAt = t + 1)
    private fun tool(n: String) = ChatMessagePart.Tool(n, "结果")

    @Test
    fun `可折块不超过三个且无超限链 - 不折`() {
        assertNull(listOf(chain(think(1)), text(1)).foldBlocks(streaming = false))
        // 链块 + 2 正文 = 3 个可折块（链块整块算 1，不按步数计）；链 2 步 ≤ 3 非超限
        assertNull(listOf(chain(think(1), tool("a")), text(1), text(2)).foldBlocks(streaming = false))
    }

    @Test
    fun `流式态 - 尾窗三块前面进盒`() {
        val blocks = listOf(text(0), text(1), text(2), text(3))
        val fold = blocks.foldBlocks(streaming = true)!!
        assertEquals(1, fold.box.size)
        assertEquals(3, fold.inline.size)
        assertEquals(0, fold.boxAt)
    }

    @Test
    fun `完成态 - 全收只留最终正文`() {
        val blocks = listOf(text(0), text(1), text(2), text(3))
        val fold = blocks.foldBlocks(streaming = false)!!
        assertEquals(3, fold.box.size)
        assertEquals(listOf(text(3)), fold.inline)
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
        val fold = blocks.foldBlocks(streaming = true)!!
        // 流式：6 个可折块（2 链 + 4 正文）→ 盒 = 链1 + 正文0 + 链2（3 块），尾 = 正文1/2/3
        assertEquals(3, fold.box.size)
        assertEquals(2, fold.boxThinking)
        assertEquals(2, fold.boxTool)
        assertEquals(1, fold.boxText)
        assertEquals(3, fold.boxTotal)
    }

    @Test
    fun `超限链卡 - 步数超过三即收（唯一块也收）`() {
        // 纯工具链合成一张卡（块数 1）但 4 步 > 3 ⇒ 完成态整体进盒，只留正文
        val blocks = listOf(chainN(4), text(0))
        val fold = blocks.foldBlocks(streaming = false)!!
        assertEquals(1, fold.box.size)
        assertEquals(4, fold.boxThinking)
        assertEquals(listOf(text(0)), fold.inline)
    }

    @Test
    fun `超限链卡 - 流式在飞豁免（生成进度必须可见）`() {
        // 在飞块 = 最后一个可折块：纯链在飞（步数超限）也不收 ⇒ 不折
        assertNull(listOf(chainN(5)).foldBlocks(streaming = true))
        // 完成的超限链 + 在飞正文（最后可折块）⇒ 链进盒、正文在场
        val f1 = listOf(chainN(5), text(0)).foldBlocks(streaming = true)!!
        assertEquals(1, f1.box.size)
        assertEquals(listOf(text(0)), f1.inline)
        // 两段正文：尾窗补足到 3（超限链不占尾窗）
        val f2 = listOf(chainN(5), text(0), text(1)).foldBlocks(streaming = true)!!
        assertEquals(listOf(text(0), text(1)), f2.inline)
        assertEquals(1, f2.box.size)
    }

    @Test
    fun `无正文纯链完成态 - 整卡进盒（中断任务也收，2026-10-17 用户验收拍板）`() {
        // 防空盒后门已撤：>3 步纯链无正文 ⇒ 整卡进盒，气泡只剩盒头卡
        val fold = listOf(chainN(4)).foldBlocks(streaming = false)!!
        assertEquals(1, fold.box.size)
        assertEquals(0, fold.inline.size)
        assertEquals(0, fold.boxAt)
        // ≤3 步小链：不折（现状思考容器保留）
        assertNull(listOf(chainN(3)).foldBlocks(streaming = false))
        assertNull(listOf(chainN(2)).foldBlocks(streaming = false))
    }

    @Test
    fun `粘性块永不进盒 - 原位渲染`() {
        val blocks = listOf(text(0), image(1), text(2), text(3), image(4), text(5), text(6), text(7))
        val fold = blocks.foldBlocks(streaming = true)!!
        // 流式：可折 6 个 text → 盒 3（text0/2/3）、尾 3（text5/6/7）；两张图原位
        assertEquals(3, fold.box.size)
        assertEquals(listOf(image(1), image(4), text(5), text(6), text(7)), fold.inline)
        // 完成态：全收只留 text7，图仍原位
        val fin = blocks.foldBlocks(streaming = false)!!
        assertEquals(listOf(image(1), image(4), text(7)), fin.inline)
        assertEquals(5, fin.box.size)
    }

    @Test
    fun `粘性块先于盒 - 盒头插位保持原序`() {
        val blocks = listOf(image(0), text(1), text(2), text(3), text(4))
        val fold = blocks.foldBlocks(streaming = true)!!
        // 流式：可折 4 个 text → 盒 1（text1）、尾 3；图在盒前 ⇒ boxAt=1（先渲染图，再渲染盒）
        assertEquals(listOf(image(0), text(2), text(3), text(4)), fold.inline)
        assertEquals(1, fold.boxAt)
    }

    @Test
    fun `纯粘性消息 - 不折`() {
        assertNull(listOf(image(0), image(1), image(2), image(3), image(4)).foldBlocks(streaming = false))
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
