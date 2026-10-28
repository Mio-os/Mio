package com.mine.minechat.core.repository

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * `message_part.tool_call_id` / `message_part.signature` 两列往返保真（2026-10-28 结构化历史 B 轮）。
 *
 * 这两列不是装饰：跨任务原样回传时，
 *  - `tool_call_id` 是 `tool_use ↔ tool_result` 的**唯一配对键**（三家协议都靠它认对，缺了即配对失败）；
 *  - `signature` 是 Claude 历史 thinking 块的**回传凭证**（缺了官方硬校验直接 400）。
 * 任何一侧漏写都会让「历史原样回传」在真机上静默失效（编译期无感），故用往返锁死。
 */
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
    fun `两类列互不串味`() {
        // tool 行不该带 signature，thinking 行不该带 tool_call_id
        val toolRow = ChatMessagePart.Tool(name = "t", content = "r", toolCallId = "c1")
            .toPartEntity("p0", "m1", 0)
        assertNull(toolRow.signature)
        val thinkRow = ChatMessagePart.Thinking(content = "想", signature = "S")
            .toPartEntity("p1", "m1", 1)
        assertNull(thinkRow.toolCallId)
    }
}
