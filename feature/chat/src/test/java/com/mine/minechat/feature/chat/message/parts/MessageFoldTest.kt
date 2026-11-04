package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * [foldBlocks] 契约单测（2026-11-04 DSH turn-process 语义对齐版）：
 * 流式恒不折 / 完成态全收只留最终正文 / 无块数门槛（单链也折）/ 无正文纯链整收 /
 * 粘性块永不进盒、原位保序 / 纯正文与纯粘性零变化 / foldKey 身份稳定。
 */
class MessageFoldTest {

    private fun chain(vararg steps: ChatMessagePart) = MessagePartBlock.ThinkingBlock(steps.toList())
    private fun chainN(n: Int) = chain(*Array(n) { i -> think(100L + i) })
    private fun text(i: Int) = MessagePartBlock.ContentBlock(ChatMessagePart.Text("正文$i"), i)
    private fun image(i: Int) = MessagePartBlock.ContentBlock(ChatMessagePart.Image("img://$i"), i)
    private fun think(t: Long) = ChatMessagePart.Thinking("思考", createdAt = t, finishedAt = t + 1)
    private fun tool(n: String) = ChatMessagePart.Tool(n, "结果")

    @Test
    fun `流式态恒不折 - 过程块全部直显`() {
        // 长链 + 多段正文：生成期一条不折（DSH 详细档活轮行为），进度全可见
        assertNull(listOf(chainN(10), text(0), text(1)).foldBlocks(streaming = true))
        assertNull(listOf(chain(think(1)), text(1)).foldBlocks(streaming = true))
        assertNull(listOf(text(0), text(1), text(2), text(3)).foldBlocks(streaming = true))
    }

    @Test
    fun `完成态全收只留最终正文`() {
        val blocks = listOf(text(0), text(1), text(2), text(3))
        val fold = blocks.foldBlocks(streaming = false)!!
        assertEquals(3, fold.box.size)
        assertEquals(listOf(text(3)), fold.inline)
        assertEquals(0, fold.boxAt)
    }

    @Test
    fun `无块数门槛 - 单链加正文也折（旧大于三门槛已撤）`() {
        // 思考+正文：思考进盒、正文在场（DSH 无条数阈值，单思考节点也成组收折）
        val fold = listOf(chain(think(1)), text(1)).foldBlocks(streaming = false)!!
        assertEquals(listOf(chain(think(1))), fold.box)
        assertEquals(listOf(text(1)), fold.inline)
        assertEquals(0, fold.boxAt)
        // 链+两段正文：中间正文也进盒，只留最后一段（= DSH 的 answer）
        val f2 = listOf(chain(think(1), tool("a")), text(1), text(2)).foldBlocks(streaming = false)!!
        assertEquals(2, f2.box.size)
        assertEquals(listOf(text(2)), f2.inline)
    }

    @Test
    fun `计数 - 思考工具正文分开数`() {
        val blocks = listOf(
            chain(think(1), tool("a"), tool("b")),
            text(0),
            chain(think(2)),
            text(1), text(2), text(3),
        )
        val fold = blocks.foldBlocks(streaming = false)!!
        // 6 个可折块 → 盒 = 链1+正文0+链2+正文1+正文2（5 块），只留正文3
        assertEquals(5, fold.box.size)
        assertEquals(2, fold.boxThinking)
        assertEquals(2, fold.boxTool)
        assertEquals(3, fold.boxText)
        assertEquals(5, fold.boxTotal)
    }

    @Test
    fun `无正文纯链 - 整卡进盒（中断任务也收，2026-10-17 用户验收拍板保留）`() {
        // 无保底：任何步数的纯链完成态都整收——气泡只剩盒头卡（门槛已撤，小链照折）
        listOf(chainN(1), chainN(3), chainN(5)).forEach { blocks ->
            val fold = listOf(blocks).foldBlocks(streaming = false)!!
            assertEquals(1, fold.box.size)
            assertEquals(0, fold.inline.size)
            assertEquals(0, fold.boxAt)
        }
        // 单步链：思考 1 进盒
        val single = listOf(chain(think(1))).foldBlocks(streaming = false)!!
        assertEquals(1, single.boxThinking)
    }

    @Test
    fun `粘性块永不进盒 - 原位保序`() {
        val blocks = listOf(text(0), image(1), text(2), text(3), image(4), text(5), text(6), text(7))
        // 完成态：全收只留 text7，两张图原位
        val fold = blocks.foldBlocks(streaming = false)!!
        assertEquals(listOf(image(1), image(4), text(7)), fold.inline)
        assertEquals(5, fold.box.size)
        // 流式：恒不折——图与全部正文原位直显
        assertNull(blocks.foldBlocks(streaming = true))
    }

    @Test
    fun `粘性块先于盒 - 盒头插位保持原序`() {
        val blocks = listOf(image(0), text(1), text(2), text(3), text(4))
        val fold = blocks.foldBlocks(streaming = false)!!
        // 盒 = text1/2/3，图在盒前、text4 在盒后 ⇒ boxAt=1（先渲染图，再渲染盒，再渲染正文4）
        assertEquals(listOf(image(0), text(4)), fold.inline)
        assertEquals(1, fold.boxAt)
    }

    @Test
    fun `纯正文与纯粘性消息 - 不折（盒空）`() {
        assertNull(listOf(text(0)).foldBlocks(streaming = false))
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
