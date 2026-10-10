package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [RichShellProtocol] 编解码单测：请求编码形态（壳 JS 按键取值钉死）/ 回执解码容错（未知字段 /
 * 坏 JSON → null 不炸）/ 回执三形态（shell-ready / rendered / error）。
 */
class RichShellProtocolTest {

    @Test
    fun `请求编码含四要素且无默认噪声`() {
        val text = RichShellProtocol.encodeRequest("r7", "graph TD; A-->B", "dark", mapOf("primaryColor" to "#FF0000"))
        assertTrue(text.contains("\"kind\":\"render\""), text)
        assertTrue(text.contains("\"reqId\":\"r7\""), text)
        assertTrue(text.contains("\"source\":\"graph TD; A-->B\""), text)
        assertTrue(text.contains("\"theme\":\"dark\""), text)
        assertTrue(text.contains("\"primaryColor\":\"#FF0000\""), text)
    }

    @Test
    fun `请求编码不给壳塞转义反斜杠`() {
        val text = RichShellProtocol.encodeRequest("r1", "graph TD\nA[\"中文\\\"引号\"]", "default", emptyMap())
        val decoded = RichShellProtocol.decodeReply(text) // 同一模型往返：结构对称性
        assertEquals("graph TD\nA[\"中文\\\"引号\"]", decoded?.source)
    }

    @Test
    fun `回执解码 rendered 全字段`() {
        val reply = RichShellProtocol.decodeReply("""{"kind":"rendered","reqId":"r9","svg":"<svg/>","width":800,"height":600}""")
        assertNotNull(reply)
        assertEquals("rendered", reply?.kind)
        assertEquals("r9", reply?.reqId)
        assertEquals("<svg/>", reply?.svg)
        assertEquals(800, reply?.width)
        assertEquals(600, reply?.height)
    }

    @Test
    fun `回执解码 error 与 shell-ready`() {
        val error = RichShellProtocol.decodeReply("""{"kind":"error","reqId":"r2","error":"语法错"}""")
        assertEquals("error", error?.kind)
        assertEquals("语法错", error?.error)
        val ready = RichShellProtocol.decodeReply("""{"kind":"shell-ready"}""")
        assertEquals("shell-ready", ready?.kind)
    }

    @Test
    fun `未知字段容忍（壳与宿主不同步不炸）`() {
        val reply = RichShellProtocol.decodeReply("""{"kind":"rendered","reqId":"r1","svg":"s","futureField":42}""")
        assertEquals("r1", reply?.reqId)
    }

    @Test
    fun `坏 JSON 与空串回 null`() {
        assertNull(RichShellProtocol.decodeReply("不是 JSON"))
        assertNull(RichShellProtocol.decodeReply(""))
        assertNull(RichShellProtocol.decodeReply("""{"kind":123}"""))
    }
}
