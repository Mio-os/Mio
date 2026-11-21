package com.mine.minechat.core.repository

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals

// message_part.type 字面量 = 存量数据的契约：改名不会编译报错、只会让存量分片静默被丢弃，故焊死；
// 真要改字面量必须同时写存量行改写的 Migration
class MessagePartTypeContractTest {

    @Test
    fun `常量 = 库中 type 列的存量字面量`() {
        assertEquals("thinking", MessagePartType.THINKING)
        assertEquals("tool", MessagePartType.TOOL)
        assertEquals("text", MessagePartType.TEXT)
        assertEquals("image", MessagePartType.IMAGE)
        assertEquals("document", MessagePartType.DOCUMENT)
        assertEquals("summary", MessagePartType.SUMMARY)
        assertEquals("deliverable", MessagePartType.DELIVERABLE)
        assertEquals("a2ui", MessagePartType.A2UI)
    }
}