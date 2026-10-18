package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 工具回媒体配对契约单测（2026-10-18 r2 拍板「图收进工具行」）：守两条静默失效——
 * ① 分组层把回显图收进折叠盒 steps（若走漏 = 时间线又冒独立图块，用户看到的正是这个 bug 面）；
 * ② 配对层把图配给**紧随其前的工具**（配错主 = 图进了别的工具面板；无主图兜底独立渲染，不静默吞数据）。
 * 用户发图（独立消息、思考累积器为空）必须保持独立成块——用户图渲染路径是绝不许被本改动碰的存量面。
 */
class ToolImagePairTest {

    private fun think(t: Long) = ChatMessagePart.Thinking("思考", createdAt = t, finishedAt = t + 1)
    private fun tool(n: String) = ChatMessagePart.Tool(n, "结果")
    private fun img(url: String) = ChatMessagePart.Image(url)
    private fun text(s: String) = ChatMessagePart.Text(s)

    // ---- 分组层：groupMessageParts ----

    @Test
    fun `思考运行中到达的图收进折叠盒不再独立成块`() {
        val blocks = listOf(
            think(1L), tool("generate_image"), img("file:///upload/gen_1_a.png"), text("正文"),
        ).groupMessageParts()
        assertEquals(2, blocks.size, "折叠盒 + 正文两块，图不再独立成块")
        val chain = blocks[0] as MessagePartBlock.ThinkingBlock
        assertEquals(3, chain.steps.size, "图作为 steps 一员进盒，等配对给工具行")
    }

    @Test
    fun `工具后连多图全收进盒`() {
        val blocks = listOf(
            tool("generate_image"), img("file:///a.png"), img("file:///b.png"),
        ).groupMessageParts()
        assertEquals(1, blocks.size)
        assertEquals(3, (blocks[0] as MessagePartBlock.ThinkingBlock).steps.size)
    }

    @Test
    fun `用户消息的图照旧独立成块`() {
        // 用户消息无思考/工具 ⇒ 累积器空，图不命中收进分支 → 独立 ContentBlock（存量行为不动）
        val blocks = listOf(text("看这张"), img("file:///upload/user_1.jpg")).groupMessageParts()
        assertEquals(2, blocks.size)
        val imageBlock = blocks[1] as MessagePartBlock.ContentBlock
        assertTrue(imageBlock.part is ChatMessagePart.Image)
    }

    @Test
    fun `裸图消息独立成块`() {
        val blocks = listOf(img("file:///only.png")).groupMessageParts()
        assertEquals(1, blocks.size)
        assertTrue((blocks[0] as MessagePartBlock.ContentBlock).part is ChatMessagePart.Image)
    }

    @Test
    fun `图后正文冲刷折叠盒图与正文各归其位`() {
        val blocks = listOf(
            think(1L), tool("generate_image"), img("file:///g.png"), text("完成"),
        ).groupMessageParts()
        val textBlock = blocks[1] as MessagePartBlock.ContentBlock
        assertEquals("完成", (textBlock.part as ChatMessagePart.Text).content)
    }

    // ---- 配对层：pairToolImages ----

    @Test
    fun `图配给紧随其前的工具`() {
        val steps = listOf(think(1L), tool("generate_image"), img("file:///g.png"))
        val chain = pairToolImages(steps)
        assertEquals(2, chain.size, "思考 + 工具两渲染步（图不占步数）")
        val toolStep = chain[1] as ChainStep.Tool
        assertEquals("generate_image", toolStep.part.name)
        assertEquals(listOf("file:///g.png"), toolStep.images.map { it.url })
    }

    @Test
    fun `两工具各自吞并自己的连续图`() {
        val chain = pairToolImages(
            listOf(
                tool("a"), img("file:///a1.png"), img("file:///a2.png"),
                think(2L),
                tool("b"), img("file:///b1.png"),
            ),
        )
        val toolA = chain[0] as ChainStep.Tool
        val toolB = chain[2] as ChainStep.Tool
        assertEquals(listOf("file:///a1.png", "file:///a2.png"), toolA.images.map { it.url })
        assertEquals(listOf("file:///b1.png"), toolB.images.map { it.url })
    }

    @Test
    fun `图不占折叠窗口步数`() {
        // [思考, 工具, 图] = 3 个 part 但渲染步只有 2（思考+工具）——「再显示 N 步」计数与可见行一致
        val chain = pairToolImages(listOf(think(1L), tool("generate_image"), img("file:///g.png")))
        assertEquals(2, chain.size)
    }

    @Test
    fun `无主图兜底独立渲染不静默吞`() {
        // 防御路径：图前面没有工具（正常链路不发生）→ StandaloneImage 宁可显示也不丢
        val chain = pairToolImages(listOf(think(1L), img("file:///orphan.png")))
        assertEquals(2, chain.size)
        assertTrue(chain[1] is ChainStep.StandaloneImage)
    }

    @Test
    fun `无图工具渲染步零变化`() {
        val chain = pairToolImages(listOf(think(1L), tool("web_search")))
        assertEquals(2, chain.size)
        assertTrue((chain[0] as ChainStep.Think).part.content == "思考")
        assertTrue((chain[1] as ChainStep.Tool).images.isEmpty())
    }
}
