package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals

// 摘要行插进树之后选中链的形状：压缩写入 = 摘要挂折叠段末条之下 + 原孩子整体改挂摘要名下，
// 链变 … → tail → 摘要 → 下游；flattenTimeline 无需改动即可穿过摘要，ChainWindow 以摘要为折叠缝
class SummaryFoldTreeTest {

    // 压缩后的链：g → u1 → a1（被折叠段）→ 摘要 S → u2 → a2
    private fun foldedRows() = listOf(
        testMsg("g", parent = null, createdAt = 1),
        testMsg("u1", parent = "g", createdAt = 2),
        testMsg("a1", parent = "u1", createdAt = 3),
        // 摘要挂 a1 之下；a1 原来那批孩子（u2）已整体改挂到 S 名下
        testMsg("S", parent = "a1", createdAt = 10),
        testMsg("u2", parent = "S", createdAt = 4),
        testMsg("a2", parent = "u2", createdAt = 5),
    )

    @Test
    fun `摘要插在折叠段之后且遍历无需特殊处理`() {
        val chain = flattenTimeline(foldedRows()).map { it.id }
        assertEquals(listOf("g", "u1", "a1", "S", "u2", "a2"), chain)
    }

    // tail 有多孩子（fork）时：整体改挂后遍历在摘要下取到的与压缩前同一条（createdAt 最早者）
    @Test
    fun `整体改挂保住原分支选择`() {
        val rows = foldedRows() + testMsg("uFork", parent = "S", createdAt = 6)
        val chain = flattenTimeline(rows).map { it.id }
        // u2（createdAt=4）仍是最早一支，uFork 与压缩前一样不可见
        assertEquals(listOf("g", "u1", "a1", "S", "u2", "a2"), chain)
    }

    // 折叠缝 = 摘要行下标；窗口 = 摘要 + 后续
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

    // 未压缩的同一棵树：折叠缝在链首，窗口 = 全量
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