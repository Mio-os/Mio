package com.mine.minechat.feature.netcapture.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * SSE 分块回归：抓包页「分块」视图完全依赖 [splitSseChunks]——把流式响应原文按空行分帧，
 * 让「每一个 chunk 分别是什么」可逐条查看。钉住 SSE 规范里最容易写错的四处：
 * 多行 data 的 `\n` 连接、`event:` 事件名、CRLF、**末尾被截断的半帧照样成块**。
 */
class SseChunksTest {

    @Test
    fun `OpenAI 三帧按序切开`() {
        val raw = buildString {
            append("data: {\"choices\":[{\"delta\":{\"content\":\"你\"}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"好\"}}]}\n\n")
            append("data: [DONE]\n\n")
        }
        val chunks = splitSseChunks(raw)
        assertEquals(3, chunks.size)
        assertEquals(listOf(1, 2, 3), chunks.map { it.index })
        assertEquals("[DONE]", chunks[2].data)
        assertTrue(chunks[0].data.contains("你"))
        assertTrue(chunks.all { it.rawChars > 0 })
    }

    @Test
    fun `多行 data 用换行连接`() {
        val chunks = splitSseChunks("data: 第一行\ndata: 第二行\n\n")
        assertEquals(1, chunks.size)
        assertEquals("第一行\n第二行", chunks.single().data)
    }

    @Test
    fun `event 行给出事件名`() {
        val chunks = splitSseChunks("event: content_block_delta\ndata: {\"t\":1}\n\n")
        assertEquals("content_block_delta", chunks.single().event)
    }

    @Test
    fun `CRLF 分帧同样成立`() {
        val chunks = splitSseChunks("data: a\r\n\r\ndata: b\r\n\r\n")
        assertEquals(listOf("a", "b"), chunks.map { it.data })
    }

    @Test
    fun `末尾半帧照样成块`() {
        // 流被掐断：最后一帧只有 data 行、没有结束空行（截断/取消时最常见）
        val chunks = splitSseChunks("data: a\n\ndata: 半截载荷")
        assertEquals(2, chunks.size)
        assertEquals("半截载荷", chunks[1].data)
    }

    @Test
    fun `非 SSE 正文不给分块_普通 JSON 换行不算帧`() {
        val json = "{\n  \"ok\": true,\n  \"text\": \"你好\"\n}"
        assertTrue(splitSseChunks(json).isEmpty(), "没有 data:/event: 行 ⇒ 不是 SSE，UI 只给原文")
        assertTrue(splitSseChunks("").isEmpty())
        assertTrue(splitSseChunks(null).isEmpty())
    }

    @Test
    fun `注释与 id 行不污染载荷但计入块大小`() {
        val chunks = splitSseChunks(": keep-alive\nid: 7\ndata: x\n\n")
        assertEquals(1, chunks.size)
        assertEquals("x", chunks.single().data)
        assertTrue(chunks.single().rawChars > "data: x".length)
    }

    @Test
    fun `体积格式化按 B KB MB 递进`() {
        assertEquals("512 B", formatByteSize(512))
        assertEquals("1.5 KB", formatByteSize(1536))
        assertEquals("2.0 MB", formatByteSize(2L * 1024 * 1024))
    }
}