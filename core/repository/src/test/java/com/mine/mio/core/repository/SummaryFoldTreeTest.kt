package com.mine.mio.core.repository

import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 摘要行插进线性槽位之后时间线的形状：摘要取折叠段末条与下一槽位的中点槽序，
// flattenTimeline 按 slotOrder 自然穿过摘要，ChainWindow 以摘要为折叠缝。
class SummaryFoldTreeTest {

    private fun foldedRows() = listOf(
        testMsg("g", slotOrder = 10_000L, createdAt = 1),
        testMsg("u1", slotOrder = 20_000L, createdAt = 2),
        testMsg("a1", slotOrder = 30_000L, createdAt = 3),
        testMsg("S", slotOrder = 35_000L, createdAt = 10),
        testMsg("u2", slotOrder = 40_000L, createdAt = 4),
        testMsg("a2", slotOrder = 50_000L, createdAt = 5),
    )

    @Test
    fun `摘要插在折叠段之后且遍历按槽序自然穿过`() {
        val chain = flattenTimeline(foldedRows()).map { it.id }
        assertEquals(listOf("g", "u1", "a1", "S", "u2", "a2"), chain)
    }

    @Test
    fun `读取窗口从摘要行起算`() {
        val chain = flattenTimeline(foldedRows()).map { e ->
            ChatMessage(
                id = e.id,
                role = ChatRole.Assistant,
                parts = if (e.id == "S") listOf(ChatMessagePart.Summary("已折叠 u1~a1", "u1", "a1"))
                else listOf(ChatMessagePart.Text(e.preview)),
            )
        }
        val fold = ChainWindow.foldStartIndex(chain)
        assertEquals(3, fold)
        assertEquals(listOf("S", "u2", "a2"), ChainWindow.window(chain, fold, 100).map { it.id })
        assertEquals(listOf("S", "u2"), ChainWindow.readFrom(chain, "S", 2).map { it.id })
    }

    @Test
    fun `未压缩会话窗口是全量`() {
        val rows = listOf(
            testMsg("g", slotOrder = 10_000L, createdAt = 1),
            testMsg("u1", slotOrder = 20_000L, createdAt = 2),
            testMsg("a1", slotOrder = 30_000L, createdAt = 3),
        )
        val chain = flattenTimeline(rows).map {
            ChatMessage(id = it.id, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(it.preview)))
        }
        assertEquals(0, ChainWindow.foldStartIndex(chain))
        assertEquals(listOf("g", "u1", "a1"), ChainWindow.window(chain, 0, 100).map { it.id })
    }
}
