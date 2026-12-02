package com.mine.mio.feature.netcapture.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// SSE 分块回归：钉住多行 data 连接、event 名、CRLF、末尾截断半帧照样成块等规范要点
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
        // 流被掐断：最后一帧只有 data 行、没有结束空行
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
        val chunks = splitSseChunks(": keep-alive\nid: 7\nretry: 3000\ndata: x\n\n")
        assertEquals(1, chunks.size)
        val chunk = chunks.single()
        assertEquals("x", chunk.data)
        assertEquals("7", chunk.id)
        assertEquals("3000", chunk.retry)
        assertEquals(listOf("keep-alive"), chunk.comments)
        assertTrue(chunk.rawChars > "data: x".length)
    }

    @Test
    fun `完整浏览器语义事件流默认全展开并支持事件与 JSON 节点折叠且稳定 Key`() {
        val raw = "event: delta\nid: 42\ndata: {\"a\":1,\"b\":[2]}\n\ndata: [DONE]\n\n"
        val chunks = splitSseChunks(raw)
        assertEquals(2, chunks.size)
        assertTrue(chunks[0].jsonData != null)
        assertTrue(chunks[1].jsonData == null)

        val rows = buildSseStreamRows(chunks)
        // 所有行 key 唯一且稳定
        assertEquals(rows.size, rows.map { it.stableKey }.toSet().size)
        assertTrue(rows.any { it is SseStreamRow.MetaField && it.name == "event" && it.value == "delta" })
        assertTrue(rows.any { it is SseStreamRow.MetaField && it.name == "id" && it.value == "42" })
        assertTrue(rows.any { it is SseStreamRow.JsonDataLine })
        assertTrue(rows.any { it is SseStreamRow.RawDataLine && it.text == "[DONE]" })

        // 折叠第 1 条事件后仅保留其 header，第 2 条事件的 key 不漂移
        val collapsed = buildSseStreamRows(chunks, collapsedEvents = setOf(1))
        assertEquals("ev:1:hdr", collapsed[0].stableKey)
        assertEquals("ev:2:hdr", collapsed[1].stableKey)
        assertEquals("ev:2:raw:0", collapsed[2].stableKey)
    }

    @Test
    fun `体积格式化按 B KB MB 递进`() {
        assertEquals("512 B", formatByteSize(512))
        assertEquals("1.5 KB", formatByteSize(1536))
        assertEquals("2 MB", formatByteSize(2L * 1024 * 1024))
    }
}