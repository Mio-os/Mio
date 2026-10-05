package com.mine.minechat.core.knowledge.chunk

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Chunker 契约：段落边界优先 + 超长段滑窗（方案 §6.3），空白文本零块。 */
class ChunkerTest {

    @Test
    fun `空白文本返回空表`() {
        assertTrue(Chunker.chunk("").isEmpty())
        assertTrue(Chunker.chunk("   \n\n  ").isEmpty())
    }

    @Test
    fun `短段落合并进同一块且以空行连接`() {
        val chunks = Chunker.chunk("第一段\n\n第二段", chunkSize = 100, overlap = 0)
        assertEquals(listOf("第一段\n\n第二段"), chunks)
    }

    @Test
    fun `超过块上限时在段落边界封块`() {
        val chunks = Chunker.chunk("aaaa\n\nbbbb\n\ncccc", chunkSize = 10, overlap = 0)
        // "aaaa\n\nbbbb" = 10 字恰好装满；再加 cccc（+2 分隔 +4）超上限 → 另起一块
        assertEquals(listOf("aaaa\n\nbbbb", "cccc"), chunks)
    }

    @Test
    fun `超长单段滑窗切分且窗间重叠`() {
        val text = "x".repeat(25)
        val chunks = Chunker.chunk(text, chunkSize = 10, overlap = 2)
        // 步长 = 10-2 = 8：起点 0/8/16 → [0,10) [8,18) [16,25)
        assertEquals(3, chunks.size)
        assertEquals(10, chunks[0].length)
        assertEquals(10, chunks[1].length)
        assertEquals(9, chunks[2].length)
    }

    @Test
    fun `CRLF与CR归一为LF`() {
        val chunks = Chunker.chunk("第一段\r\n\r\n第二段\r第三段", chunkSize = 100, overlap = 0)
        assertEquals(1, chunks.size)
        assertTrue(chunks[0].contains("第一段\n\n第二段\n第三段"))
    }

    @Test
    fun `不产出空白块`() {
        val chunks = Chunker.chunk("\n\n第一段\n\n\n\n第二段\n\n", chunkSize = 5, overlap = 0)
        assertTrue(chunks.all { it.isNotBlank() })
    }
}
