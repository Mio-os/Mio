package com.mine.mio.core.repository

import com.mine.mio.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// message_part.tool_call_id / signature 两列往返保真：
// tool_call_id 是工具配对键、signature 是 Claude thinking 回传凭证，漏写即跨任务回传静默失效
class MessagePartExtraColumnsRoundTripTest {

    @Test
    fun `tool call id 往返保真`() {
        val part = ChatMessagePart.Tool(
            name = "web_search",
            content = "结果",
            arguments = """{"q":"x"}""",
            toolCallId = "call_abc123",
        )
        val entity = part.toPartEntity(id = "p0", messageId = "m1", index = 0)
        assertEquals("call_abc123", entity.toolCallId)
        assertEquals(part, entity.toPart())
    }

    @Test
    fun `老行无 tool call id - 保持 null 不伪造`() {
        val part = ChatMessagePart.Tool(name = "t", content = "r")
        val entity = part.toPartEntity(id = "p0", messageId = "m1", index = 0)
        assertNull(entity.toolCallId, "没有原 id 就不该编一个（派生逻辑在读取侧，不在落库侧）")
        assertNull((entity.toPart() as ChatMessagePart.Tool).toolCallId)
    }

    @Test
    fun `空白 tool call id 不入库`() {
        val entity = ChatMessagePart.Tool(name = "t", content = "r", toolCallId = "   ")
            .toPartEntity(id = "p0", messageId = "m1", index = 0)
        assertNull(entity.toolCallId)
    }

    @Test
    fun `thinking signature 往返保真`() {
        val part = ChatMessagePart.Thinking(
            content = "先想一想",
            createdAt = 11L,
            finishedAt = 22L,
            signature = "SIG_XYZ+/==",
        )
        val entity = part.toPartEntity(id = "p1", messageId = "m1", index = 1)
        assertEquals("SIG_XYZ+/==", entity.signature)
        assertEquals(part, entity.toPart())
    }

    @Test
    fun `无签名思考块 - 保持 null`() {
        val part = ChatMessagePart.Thinking(content = "嗯", createdAt = 1L, finishedAt = 2L)
        val entity = part.toPartEntity(id = "p1", messageId = "m1", index = 0)
        assertNull(entity.signature)
        assertEquals(part, entity.toPart())
    }

    @Test
    fun `tool thoughtSignature 复用 signature 列往返保真且空白不入库`() {
        val part = ChatMessagePart.Tool(
            name = "get_weather",
            content = "sunny",
            arguments = """{"city":"Tokyo"}""",
            toolCallId = "call_gem_1",
            thoughtSignature = "GEM_SIG_XYZ+/==",
        )
        val entity = part.toPartEntity(id = "p0", messageId = "m1", index = 0)
        assertEquals("GEM_SIG_XYZ+/==", entity.signature)
        assertEquals(part, entity.toPart())

        val blankSig = ChatMessagePart.Tool(
            name = "get_weather",
            content = "sunny",
            toolCallId = "call_gem_2",
            thoughtSignature = "   \t  ",
        )
        val blankEntity = blankSig.toPartEntity(id = "p1", messageId = "m1", index = 1)
        assertNull(blankEntity.signature)
        assertNull((blankEntity.toPart() as ChatMessagePart.Tool).thoughtSignature)
    }

    @Test
    fun `两类列互不串味`() {
        // 无 thoughtSignature 的 tool 行 signature 为 null，thinking 行不带 tool_call_id
        val toolRow = ChatMessagePart.Tool(name = "t", content = "r", toolCallId = "c1")
            .toPartEntity("p0", "m1", 0)
        assertNull(toolRow.signature)
        val thinkRow = ChatMessagePart.Thinking(content = "想", signature = "S")
            .toPartEntity("p1", "m1", 1)
        assertNull(thinkRow.toolCallId)
    }
}
