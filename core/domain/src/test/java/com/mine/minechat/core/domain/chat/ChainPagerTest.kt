package com.mine.minechat.core.domain.chat

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * [ChainPager] 契约测试（阶段 5 分页）。
 *
 * 锁四件事：① 页界是**锚 id** 语义（锚失效明确退化，绝不静默挪位）；② 页长 = 条数 / 字符**先到者**，
 * 单条超预算自成一面（不劈消息）；③ 未分页时是**原链同一实例**（短会话零行为变化）；
 * ④ ★ 拿分页窗口去喂 prompt 会**缩 `history.size`**（= 挪 AT_DEPTH 注入位）⇒ 回补全链是硬要求。
 */
class ChainPagerTest {

    private fun text(id: String) =
        ChatMessage(id = id, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(id)))

    /** id 为 m1…m[n] 的链（下标 i 的 id = "m${i + 1}"，便于按页界反推）。 */
    private fun chainOf(n: Int) = (1..n).map { text("m$it") }

    private fun ChatMessage.filler(chars: Int) =
        copy(parts = listOf(ChatMessagePart.Text("x".repeat(chars))))

    /** ③ 短会话：一页装得下 ⇒ 无更早页，且驻留窗口是**原链同一实例**（不重建列表）。 */
    @Test
    fun `整链一页装得下则原链原样驻留`() {
        val chain = chainOf(3)
        assertNull(ChainPager.tailAnchor(chain))
        assertSame(chain, ChainPager.resident(chain, ChainPager.tailAnchor(chain)))
        assertNull(ChainPager.olderAnchor(chain, null))
    }

    /** 空链不炸（会话刚建、开场白还没播种）。 */
    @Test
    fun `空链无锚且驻留为空`() {
        val empty = emptyList<ChatMessage>()
        assertNull(ChainPager.tailAnchor(empty))
        assertTrue(ChainPager.resident(empty, ChainPager.tailAnchor(empty)).isEmpty())
        assertEquals(0, ChainPager.startOf(empty, null))
    }

    /** ①+② 冷启动窗口 = **链尾一页**（50 条）：120 条的链只驻留 m71…m120。 */
    @Test
    fun `初始窗口是链尾一页`() {
        val chain = chainOf(120)
        val anchor = ChainPager.tailAnchor(chain)
        assertEquals("m71", anchor)
        assertEquals(70, ChainPager.startOf(chain, anchor))
        assertEquals((71..120).map { "m$it" }, ChainPager.resident(chain, anchor).map { it.id })
    }

    /** 页长受条数上限：一页恰好 [ChainPager.PAGE_SIZE] 条，多一条都不给。 */
    @Test
    fun `页长不超过条数上限`() {
        val chain = chainOf(200)
        assertEquals(ChainPager.PAGE_SIZE, ChainPager.resident(chain, ChainPager.tailAnchor(chain)).size)
    }

    /** 往回翻：铺满到链首时锚变 null ⇒ 窗口铺满全链（不会「差一页」也翻不到最古）。 */
    @Test
    fun `翻到链首时锚为null且窗口铺满`() {
        val chain = chainOf(60)
        val first = ChainPager.tailAnchor(chain)
        assertEquals("m11", first)
        assertNull(ChainPager.olderAnchor(chain, first))
        assertSame(chain, ChainPager.resident(chain, null))
    }

    /** ② 字符上限：条数没到 50 但字数超了 ⇒ 页界提前收在字符预算上。 */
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

    /**
     * ★ 单条超预算 ⇒ **该页只含它**，永不劈消息。
     * 页界若切在一条消息内部，渲染侧只能靠「一条消息拆成两个 item」实现 —— 那是 `key = message.id` 的破口，
     * 滚动锚定与切版本重排全跟着失稳。
     */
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

    /**
     * ① 锚失效（被删 / 切了版本 / 老锚来自别的链）⇒ 明确**退化**为链尾一页，
     * 既不静默回退到链首（凭空跳回最古），也不把全链一次性吞回屏幕（内存尖峰 = 分页白做）。
     */
    @Test
    fun `锚失效退化为链尾一页`() {
        val chain = chainOf(120)
        assertEquals(70, ChainPager.startOf(chain, "gone"))
        assertEquals((71..120).map { "m$it" }, ChainPager.resident(chain, "gone").map { it.id })
        // 且「上移一页」仍按链尾页继续走，不退化成全链
        assertEquals("m21", ChainPager.olderAnchor(chain, "gone"))
    }

    /**
     * 记忆里的锚要**归一化**后回存：陈锚若原样留着，「有没有更早页」的判据（锚非 null）会与屏上窗口
     * （已退化为链尾一页）打架 ⇒ 顶部预取从一页之前再往前翻，越翻越远却翻不到用户以为的那一页。
     */
    @Test
    fun `陈锚归一化为链尾页首`() {
        val chain = chainOf(120)
        assertEquals("m71", ChainPager.normalizedAnchor(chain, "gone"))
        assertEquals("m71", ChainPager.normalizedAnchor(chain, ChainPager.tailAnchor(chain)))
        assertNull(ChainPager.normalizedAnchor(chain, null))
        // 短会话：一页装得下 ⇒ 连陈锚都归一化成 null（全量驻留，不该凭空开始分页）
        assertNull(ChainPager.normalizedAnchor(chainOf(3), "gone"))
    }

    /** 直说一遍这条铁律：页界锚 id 必须**含锚**（窗口首条就是记忆里的那条，不是它的下一条）。 */
    @Test
    fun `窗口首条含锚`() {
        val chain = chainOf(120)
        val anchor = ChainPager.tailAnchor(chain)
        assertEquals(anchor, ChainPager.resident(chain, anchor).first().id)
    }

    // ---- ★ AT_DEPTH 收口（台账 #15 第二条 checkbox） ----

    /**
     * ★ 分页窗口**缩的是 `history.size`**：拿它去喂 prompt，世界书 `AT_DEPTH` 的注入位
     * `clamp(history.size - depth, 0, history.size)`（`PresetExpander.kt`）会**静默挪位**。
     *
     * 本测试不是「测出个 bug」，而是把「为什么 prompt 侧必须回补全链」钉在契约上：
     * 未压缩链上 [ChainWindow.promptWindow] 原样返回入参 ⇒ 交窗口进去 = prompt 只看到 50 条。
     * 回补唯一出口 = `ChatSessionManager.chainForPrompt`（发送 / 重生成 / 编辑宏上下文三处都走它）。
     */
    @Test
    fun `分页窗口缩链会让prompt窗口跟着缩`() {
        val chain = chainOf(120)
        val window = ChainPager.resident(chain, ChainPager.tailAnchor(chain))
        assertEquals(50, ChainWindow.promptWindow(window).size)
        assertEquals(120, ChainWindow.promptWindow(chain).size)
        // 且分页**不禁**用 promptWindow：压缩照旧在回补回来的全链上找折叠缝（两者互不干扰）
        assertSame(chain, ChainWindow.promptWindow(chain))
    }
}