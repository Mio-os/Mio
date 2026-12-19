package com.mine.mio.core.domain.chat

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// [ChainPager] 分页契约测试：锚 id 页界、条数/字符双预算页长、短链原实例、prompt 侧需回补全链
class ChainPagerTest {

    private fun text(id: String) =
        ChatMessage(id = id, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(id)))

    // id 为 m1…m[n] 的链，便于按页界反推。
    private fun chainOf(n: Int) = (1..n).map { text("m$it") }

    private fun ChatMessage.filler(chars: Int) =
        copy(parts = listOf(ChatMessagePart.Text("x".repeat(chars))))

    // 短会话一页装得下：无更早页，驻留窗口是原链同一实例。
    @Test
    fun `整链一页装得下则原链原样驻留`() {
        val chain = chainOf(3)
        assertNull(ChainPager.tailAnchor(chain))
        assertSame(chain, ChainPager.resident(chain, ChainPager.tailAnchor(chain)))
        assertNull(ChainPager.olderAnchor(chain, null))
    }

    // 空链不炸（会话刚建、开场白未播种）。
    @Test
    fun `空链无锚且驻留为空`() {
        val empty = emptyList<ChatMessage>()
        assertNull(ChainPager.tailAnchor(empty))
        assertTrue(ChainPager.resident(empty, ChainPager.tailAnchor(empty)).isEmpty())
        assertEquals(0, ChainPager.startOf(empty, null))
    }

    // 冷启动窗口 = 链尾一页。
    @Test
    fun `初始窗口是链尾一页`() {
        val chain = chainOf(120)
        val anchor = ChainPager.tailAnchor(chain)
        assertEquals("m71", anchor)
        assertEquals(70, ChainPager.startOf(chain, anchor))
        assertEquals((71..120).map { "m$it" }, ChainPager.resident(chain, anchor).map { it.id })
    }

    // 页长受条数上限。
    @Test
    fun `页长不超过条数上限`() {
        val chain = chainOf(200)
        assertEquals(ChainPager.PAGE_SIZE, ChainPager.resident(chain, ChainPager.tailAnchor(chain)).size)
    }

    // 翻到链首时锚变 null，窗口铺满全链。
    @Test
    fun `翻到链首时锚为null且窗口铺满`() {
        val chain = chainOf(60)
        val first = ChainPager.tailAnchor(chain)
        assertEquals("m11", first)
        assertNull(ChainPager.olderAnchor(chain, first))
        assertSame(chain, ChainPager.resident(chain, null))
    }

    // 页长受字符上限：条数没到但字数超了，页界提前收。
    @Test
    fun `页长受字符上限`() {
        val chain = listOf(text("m1"), text("m2").filler(60_000), text("m3").filler(60_000))
        // 链尾起：m3（60k）收下，再加 m2 就 120k > 100k ⇒ 页界落在 m3 前
        val anchor = ChainPager.tailAnchor(chain)
        assertEquals("m3", anchor)
        assertEquals(listOf("m3"), ChainPager.resident(chain, anchor).map { it.id })
        // 再往上一页：m2 收下后加 m1 才 60k+2 ≤ 100k ⇒ 这一页是 m1+m2，页首落在链首 ⇒ 锚为 null（= 铺满全链）
        assertNull(ChainPager.olderAnchor(chain, anchor))
        // 窗口恒是「锚起至链尾」：铺满后取回的就是整条链（同一实例）
        assertSame(chain, ChainPager.resident(chain, ChainPager.olderAnchor(chain, anchor)))
    }

    // 单条超预算自成一面，永不劈消息（劈了会破坏 key=message.id 的滚动锚定）。
    @Test
    fun `单条超预算自成一面`() {
        val chain = listOf(text("m1"), text("m2").filler(ChainPager.PAGE_CHAR_BUDGET + 1), text("m3"))
        val anchor = ChainPager.tailAnchor(chain)
        assertEquals("m3", anchor)
        assertEquals(listOf("m3"), ChainPager.resident(chain, anchor).map { it.id })
        // 上一页的**页首**就是那条巨消息自己（它装不下别的，别人也装不下它），于是窗口 = 自它起至链尾
        val older = ChainPager.olderAnchor(chain, anchor)
        assertEquals("m2", older)
        assertEquals(listOf("m2", "m3"), ChainPager.resident(chain, older).map { it.id })
    }

    // 锚失效（被删/切版本/异链）明确退化为链尾一页，不回链首也不吞全链。
    @Test
    fun `锚失效退化为链尾一页`() {
        val chain = chainOf(120)
        assertEquals(70, ChainPager.startOf(chain, "gone"))
        assertEquals((71..120).map { "m$it" }, ChainPager.resident(chain, "gone").map { it.id })
        // 且「上移一页」仍按链尾页继续走，不退化成全链
        assertEquals("m21", ChainPager.olderAnchor(chain, "gone"))
    }

    // 陈锚归一化为链尾页首后回存，避免「有无更早页」判据与窗口打架。
    @Test
    fun `陈锚归一化为链尾页首`() {
        val chain = chainOf(120)
        assertEquals("m71", ChainPager.normalizedAnchor(chain, "gone"))
        assertEquals("m71", ChainPager.normalizedAnchor(chain, ChainPager.tailAnchor(chain)))
        assertNull(ChainPager.normalizedAnchor(chain, null))
        // 短会话：一页装得下 ⇒ 连陈锚都归一化成 null（全量驻留，不该凭空开始分页）
        assertNull(ChainPager.normalizedAnchor(chainOf(3), "gone"))
    }

    // 页界锚 id 必须含锚：窗口首条就是锚那条。
    @Test
    fun `窗口首条含锚`() {
        val chain = chainOf(120)
        val anchor = ChainPager.tailAnchor(chain)
        assertEquals(anchor, ChainPager.resident(chain, anchor).first().id)
    }

    // 分页窗口会缩 history.size（挪 AT_DEPTH 注入位），prompt 侧必须经 chainForPrompt 回补全链。
    @Test
    fun `分页窗口缩链会让prompt窗口跟着缩`() {
        val chain = chainOf(120)
        val window = ChainPager.resident(chain, ChainPager.tailAnchor(chain))
        assertEquals(50, ChainWindow.promptWindow(window).size)
        assertEquals(120, ChainWindow.promptWindow(chain).size)
        // 且分页**不禁**用 promptWindow：压缩照旧在回补回来的全链上找折叠缝（两者互不干扰）
        assertSame(chain, ChainWindow.promptWindow(chain))
    }

    // 锚正好指向下标 0（链首首条消息）时不得误判为失效并退化为链尾一页。
    @Test
    fun `锚指向链首首条消息时startOf返回0且全链原样驻留`() {
        val chain = chainOf(120)
        assertEquals(0, ChainPager.startOf(chain, "m1"))
        assertNull(ChainPager.normalizedAnchor(chain, "m1"))
        assertSame(chain, ChainPager.resident(chain, "m1"))
    }

    // 恰好等于字符预算上限的两条消息应完整留在同一页，仅超过 1 字符才切页。
    @Test
    fun `恰好达到字符预算上限时不提前切页`() {
        val exactChain = listOf(
            text("m1").filler(60_000),
            text("m2").filler(ChainPager.PAGE_CHAR_BUDGET - 60_000),
        )
        assertNull(ChainPager.tailAnchor(exactChain))
        assertSame(exactChain, ChainPager.resident(exactChain, ChainPager.tailAnchor(exactChain)))

        val overByOne = listOf(
            text("m1").filler(60_000),
            text("m2").filler(ChainPager.PAGE_CHAR_BUDGET - 60_000 + 1),
        )
        assertEquals("m2", ChainPager.tailAnchor(overByOne))
    }

    // charsOf 必须同时计入 Summary、Thinking、Tool(arguments + content)，非文本块（Image）计 0。
    @Test
    fun `字符预算计入Summary与Thinking与Tool入参结果且非文本块计0`() {
        val summaryChain = listOf(
            ChatMessage(
                id = "m1",
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Summary(content = "s".repeat(60_000), foldedFromId = "a", foldedToId = "b")),
            ),
            text("m2").filler(50_000),
        )
        assertEquals("m2", ChainPager.tailAnchor(summaryChain))

        val thinkingChain = listOf(
            ChatMessage(
                id = "m1",
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Thinking(content = "k".repeat(60_000))),
            ),
            text("m2").filler(50_000),
        )
        assertEquals("m2", ChainPager.tailAnchor(thinkingChain))

        // Tool 块若误将 arguments.length + content.length 写成减法（40k - 40k = 0），则 30k + 0 <= 100k 不会切页
        val toolChain = listOf(
            ChatMessage(
                id = "m1",
                role = ChatRole.Assistant,
                parts = listOf(
                    ChatMessagePart.Tool(
                        name = "search",
                        arguments = "a".repeat(40_000),
                        content = "r".repeat(40_000),
                    ),
                ),
            ),
            text("m2").filler(30_000),
        )
        assertEquals("m2", ChainPager.tailAnchor(toolChain))

        // 非文本 Image 块不消耗字符预算，配合恰好满预算的 Text 仍可同页驻留
        val nonTextChain = listOf(
            ChatMessage(id = "m1", role = ChatRole.User, parts = listOf(ChatMessagePart.Image("file:///a.png"))),
            text("m2").filler(ChainPager.PAGE_CHAR_BUDGET),
        )
        assertNull(ChainPager.tailAnchor(nonTextChain))
    }

    // resident 传给 ChainWindow.window 的窗口长度必须是 chain.size - start（超大虚拟链下加号会溢出成负数导致返回空表）。
    @Test
    fun `resident计算剩余长度使用减法避免大列表limit溢出`() {
        val virtualHugeChain = object : AbstractList<ChatMessage>() {
            override val size: Int = Int.MAX_VALUE
            override fun get(index: Int): ChatMessage = text("m$index")
        }
        val window = ChainPager.resident(virtualHugeChain, "m1")
        assertEquals(Int.MAX_VALUE - 1, window.size)
        assertEquals("m1", window.first().id)
    }
}