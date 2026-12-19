package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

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
        assertEquals("mcp_app", MessagePartType.MCP_APP)
        assertEquals("hook", MessagePartType.HOOK)
        assertEquals("native_state", MessagePartType.NATIVE_STATE)
    }

    @Test
    fun `mcp_app 与 hook 兼容读取 Rust 带 type 标签行且损坏行安全降级不崩`() {
        val rustTaggedMcp = MessagePartEntity(
            id = "p1",
            messageId = "m1",
            type = MessagePartType.MCP_APP,
            index = 0,
            content = """{"type":"mcp_app","serverId":"srv1","toolName":"plot","resourceUri":"ui://p/1","title":"Plot"}""",
        )
        val mcp = rustTaggedMcp.toPart() as ChatMessagePart.McpApp
        assertEquals("srv1", mcp.serverId)
        assertEquals("plot", mcp.toolName)

        val rustTaggedHook = MessagePartEntity(
            id = "p2",
            messageId = "m1",
            type = MessagePartType.HOOK,
            index = 1,
            content = """{"type":"hook","hookId":"h1","stage":"tool.before","title":"Gate","status":"completed"}""",
        )
        val hook = rustTaggedHook.toPart() as ChatMessagePart.Hook
        assertEquals("h1", hook.hookId)
        assertEquals("tool.before", hook.stage)

        // 反例：损坏 JSON 必须安全降级返回 null，绝不抛异常崩掉整段聊天记录
        val broken = MessagePartEntity(id = "p3", messageId = "m1", type = MessagePartType.HOOK, index = 2, content = "{broken")
        assertNull(broken.toPart())

        val rustTaggedNative = MessagePartEntity(
            id = "p4",
            messageId = "m1",
            type = MessagePartType.NATIVE_STATE,
            index = 3,
            content = """{"type":"native_state","protocol":"claude","originProviderId":"p1","originModelId":"m1","payload":{"sig":"s"},"blockOrder":["native","text"]}""",
        )
        val nativeState = rustTaggedNative.toPart() as ChatMessagePart.NativeState
        assertEquals("claude", nativeState.protocol)
        assertEquals(listOf("native", "text"), nativeState.blockOrder)

        val brokenNative = MessagePartEntity(id = "p5", messageId = "m1", type = MessagePartType.NATIVE_STATE, index = 4, content = "{broken")
        assertNull(brokenNative.toPart())
    }
}