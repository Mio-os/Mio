package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals

/**
 * 摘要行插进树之后，**选中链的形状**（上下文压缩方案 §4 的树形态契约）。
 *
 * 压缩写入 = 两条组成的原子动作（`MessageRepositoryImpl.insertSummary`）：
 * ① 摘要行挂在被折叠段末条 `tail` 之下；② `tail` 原有孩子**整体**改挂到摘要名下。
 * 于是链从 `… → tail → 下游` 变成 `… → tail → 摘要 → 下游`。
 *
 * 本测试用行构造器手工摆出压缩后的树（不走 Room），断言：
 *  - [flattenTimeline] 遍历**一行都不用改**就能穿过摘要（摘要就是链上一个普通节点）；
 *  - 摘要取到的下游 = `tail` 原来那批孩子里 `created_at` 最早的那条（压缩前后分支逐条不变）；
 *  - [ChainWindow] 恰好以摘要为折叠缝 ⇒ prompt 与分页拿到的窗口 = 摘要 + 后续。
 */
class SummaryFoldTreeTest {

    /** 压缩后的链：开场白 g → u1 → a1（被折叠段）→ 摘要 S → u2 → a2。 */
    private fun foldedRows() = listOf(
        testMsg("g", parent = null, createdAt = 1),
        testMsg("u1", parent = "g", createdAt = 2),
        testMsg("a1", parent = "u1", createdAt = 3),
        // 摘要挂在被折叠段末条 a1 之下；a1 原来那批孩子（u2）已整体改挂到 S 名下
        testMsg("S", parent = "a1", createdAt = 10),
        testMsg("u2", parent = "S", createdAt = 4),
        testMsg("a2", parent = "u2", createdAt = 5),
    )

    @Test
    fun `摘要插在折叠段之后且遍历无需特殊处理`() {
        val chain = flattenTimeline(foldedRows()).map { it.id }
        assertEquals(listOf("g", "u1", "a1", "S", "u2", "a2"), chain)
    }

    /**
     * `tail` 有多孩子（罕见 fork）时也不能出岔：整体改挂后遍历在摘要下取到的，
     * 与压缩前在 `tail` 下取到的是**同一条**（都是 createdAt 最早者）。
     */
    @Test
    fun `整体改挂保住原分支选择`() {
        val rows = foldedRows() + testMsg("uFork", parent = "S", createdAt = 6)
        val chain = flattenTimeline(rows).map { it.id }
        // u2（createdAt=4）仍是最早一支，uFork 与压缩前一样不可见
        assertEquals(listOf("g", "u1", "a1", "S", "u2", "a2"), chain)
    }

    /** 折叠缝 = 摘要行下标；窗口 = 摘要 + 后续（prompt 组装与分页都吃这个窗口）。 */
    @Test
    fun `读取窗口从摘要行起算`() {
        val chain = flattenTimeline(foldedRows()).map { e ->
            ChatMessage(
                id = e.id,
                role = ChatRole.Assistant,
                parts = if (e.id == "S") listOf(ChatMessagePart.Summary("已折叠 u1~a1", "u1", "a1"))
                else listOf(ChatMessagePart.Text(e.content)),
            )
        }
        val fold = ChainWindow.foldStartIndex(chain)
        assertEquals(3, fold)
        assertEquals(listOf("S", "u2", "a2"), ChainWindow.window(chain, fold, 100).map { it.id })
        assertEquals(listOf("S", "u2"), ChainWindow.readFrom(chain, "S", 2).map { it.id })
    }

    /** 未压缩的同一棵树：折叠缝在链首，窗口 = 全量（老会话零行为变化）。 */
    @Test
    fun `未压缩会话窗口是全量`() {
        val rows = listOf(
            testMsg("g", parent = null, createdAt = 1),
            testMsg("u1", parent = "g", createdAt = 2),
            testMsg("a1", parent = "u1", createdAt = 3),
        )
        val chain = flattenTimeline(rows).map {
            ChatMessage(id = it.id, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(it.content)))
        }
        assertEquals(0, ChainWindow.foldStartIndex(chain))
        assertEquals(listOf("g", "u1", "a1"), ChainWindow.window(chain, 0, 100).map { it.id })
    }
}