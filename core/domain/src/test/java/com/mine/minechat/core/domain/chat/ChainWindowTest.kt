package com.mine.minechat.core.domain.chat

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * [ChainWindow] 契约测试（上下文压缩 §8.2 ① 的接口部分）。
 *
 * 锁两件事：① 窗口边界是**锚 id** 语义（锚不在了就明确失效，绝不静默挪到链首）；
 * ② 折叠缝 = 链上**最新**那条摘要（套娃压缩取最外层）。
 */
class ChainWindowTest {

    private fun msg(id: String, vararg parts: ChatMessagePart) =
        ChatMessage(id = id, role = ChatRole.Assistant, parts = parts.toList())

    private fun text(id: String) = msg(id, ChatMessagePart.Text(id))

    private fun summary(id: String, from: String, to: String) =
        msg(id, ChatMessagePart.Summary("摘要 $from~$to", from, to))

    /** 未压缩链：折叠缝在链首 = 全量历史。 */
    @Test
    fun `无摘要时折叠缝是链首`() {
        val chain = listOf(text("a"), text("b"), text("c"))
        assertEquals(0, ChainWindow.foldStartIndex(chain))
        assertEquals(chain, ChainWindow.window(chain, ChainWindow.foldStartIndex(chain), 100))
    }

    /** 空链不炸（会话刚建、开场白还没播种）。 */
    @Test
    fun `空链折叠缝为 0 且窗口为空`() {
        assertEquals(0, ChainWindow.foldStartIndex(emptyList()))
        assertTrue(ChainWindow.window(emptyList(), 0, 10).isEmpty())
        assertTrue(ChainWindow.readFrom(emptyList(), "", 10).isEmpty())
    }

    /** 压缩后的链：`… g1 → g2 → S → k1 → k2`，折叠缝 = S。 */
    @Test
    fun `折叠缝取链上最新摘要行`() {
        val chain = listOf(text("g1"), text("g2"), summary("S", "g1", "g2"), text("k1"), text("k2"))
        assertEquals(2, ChainWindow.foldStartIndex(chain))
        assertEquals(listOf("S", "k1", "k2"), ChainWindow.window(chain, 2, 100).map { it.id })
    }

    /**
     * 套娃压缩（第二次折叠范围含第一次的摘要）：边界取**最外层**那条。
     * 若错取最旧，第二次压缩后窗口会从内层摘要起算 —— 第一次压缩后又聊的那几轮又被捞回上下文。
     */
    @Test
    fun `套娃压缩取最外层摘要`() {
        val chain = listOf(
            summary("S1", "g1", "g2"), text("m1"), text("m2"),
            summary("S2", "S1", "m2"), text("k1"),
        )
        assertEquals(3, ChainWindow.foldStartIndex(chain))
        assertEquals(listOf("S2", "k1"), ChainWindow.window(chain, 3, 100).map { it.id })
    }

    /** 摘要行带 createdAt 但**位置说话**：折叠缝认定只看 part 类型，不看时间戳。 */
    @Test
    fun `摘要认定只看 part 类型`() {
        val chain = listOf(
            ChatMessage(id = "x", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text("no")), createdAt = 999),
            ChatMessage(id = "y", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Summary("s", "a", "b")), createdAt = 1),
        )
        assertEquals(1, ChainWindow.foldStartIndex(chain))
    }

    /** 锚 id 语义：从锚（含锚）向后取 limit 条。 */
    @Test
    fun `锚 id 窗口含锚且受 limit 截断`() {
        val chain = (1..10).map { text("m$it") }
        assertEquals(listOf("m5", "m6", "m7"), ChainWindow.readFrom(chain, "m5", 3).map { it.id })
    }

    /** limit 超出剩余长度 = 取到链尾为止（不越界、不补空）。 */
    @Test
    fun `limit 超长只到链尾`() {
        val chain = listOf(text("a"), text("b"), text("c"))
        assertEquals(listOf("b", "c"), ChainWindow.readFrom(chain, "b", 99).map { it.id })
    }

    /** 空锚 = 从链首起（「没有锚」是合法形态，区别于「锚失效」）。 */
    @Test
    fun `空锚从链首起`() {
        val chain = listOf(text("a"), text("b"), text("c"))
        assertEquals(listOf("a", "b"), ChainWindow.readFrom(chain, "", 2).map { it.id })
    }

    /**
     * ★ 锚失效必须**明确返回空**，绝不静默回退到链首：
     * 消息被删 / 切了版本后，旧锚指向的行可能已不在选中链上 —— 若回退到链首，
     * 分页会凭空跳回最古、prompt 会把早已折叠掉的历史整段塞回去（且无任何报错）。
     */
    @Test
    fun `锚不在链上返回空而不是回退链首`() {
        val chain = listOf(text("a"), text("b"), text("c"))
        assertTrue(ChainWindow.readFrom(chain, "gone", 10).isEmpty())
    }

    /** limit <= 0 = 空表（调用方传错预算时不给「全量」这种危险默认）。 */
    @Test
    fun `非正 limit 返回空`() {
        val chain = listOf(text("a"), text("b"))
        assertTrue(ChainWindow.readFrom(chain, "a", 0).isEmpty())
        assertTrue(ChainWindow.readFrom(chain, "", -1).isEmpty())
        assertTrue(ChainWindow.window(chain, 0, 0).isEmpty())
    }

    /** 越界 fromIndex 返回空（不 clamp —— clamp 会把「下标算错」悄悄变成「从链尾开始」）。 */
    @Test
    fun `越界起点返回空`() {
        val chain = listOf(text("a"), text("b"))
        assertTrue(ChainWindow.window(chain, 2, 5).isEmpty())
        assertTrue(ChainWindow.window(chain, -1, 5).isEmpty())
    }

    // ---- prompt 侧读取窗口（阶段 4：ChatPromptAssembler 的消费面） ----

    /** 未压缩 ⇒ **原链原样**（同一实例，未压缩会话连一次列表重建都不发生 = 零行为变化）。 */
    @Test
    fun `无摘要时prompt窗口是原链`() {
        val chain = listOf(text("a"), text("b"), text("c"))
        assertSame(chain, ChainWindow.promptWindow(chain))
        assertTrue(ChainWindow.promptWindow(emptyList()).isEmpty())
    }

    /** 压缩后 ⇒ 摘要起算：缝之前的老行不再进 prompt，但它们在链上（分页/回退都还够得着）。 */
    @Test
    fun `有摘要时prompt窗口自摘要起`() {
        val chain = listOf(text("g1"), text("g2"), summary("S", "g1", "g2"), text("k1"), text("k2"))
        assertEquals(listOf("S", "k1", "k2"), ChainWindow.promptWindow(chain).map { it.id })
    }

    /**
     * ★ 重生成走的是**截断链**（`takeWhile { it.id != target }`）：截断链里的最新摘要是谁，窗口就从谁起算。
     * 目标在保留段内 ⇒ 截断链里含**新**摘要（S2）⇒ 从 S2 起（不把 S2 表示过的历史再送一遍）；
     * 目标在折叠区内（往回重生成老消息）⇒ 截断链里只有**旧**摘要（S1）⇒ 从 S1 起（那段历史必须真送）。
     */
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