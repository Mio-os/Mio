package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 视觉通道回填协议单测：工具结果的 modelImages → 紧随 tool 消息的 user 图片消息（三协议通吃）；
// 无 modelImages 不注入；展示通道（images）不受影响。
class ToolImageChannelTest {

    private class FixedDispatcher(private val result: ToolResultContent) : ToolDispatcher {
        override suspend fun dispatch(
            name: String,
            arguments: JsonObject,
            identity: TurnIdentity,
            callId: String?,
        ) = result
    }

    private fun call(name: String = "read_image") = ToolCall(id = "c-$name", name = name, arguments = JsonObject(emptyMap()))
    private val identity = TurnIdentity(sessionId = "s-test")

    @Test
    fun `modelImages 转紧随的 user 图片消息`() = runBlocking {
        val result = ToolResultContent("✅ 已读取图片", modelImages = listOf("file:///cache/read_a.jpg"))
        val parts = mutableListOf<com.mine.mio.core.model.ChatMessagePart>()
        val out = runToolRound(FixedDispatcher(result), listOf(call()), identity, parts, GenerationStatsCollector(), 1, {})

        assertEquals(2, out.messages.size, "tool 消息 + 紧随的 user 图片消息")
        val toolMsg = out.messages[0]
        assertEquals("tool", toolMsg.role)
        assertEquals("✅ 已读取图片", toolMsg.texts.single())
        val imageMsg = out.messages[1]
        assertEquals("user", imageMsg.role)
        assertEquals(listOf(PromptImage("file:///cache/read_a.jpg")), imageMsg.images, "图片进 user 消息（模型可见）")
        assertTrue("（read_image 返回的图片）" in imageMsg.texts.single(), "图片消息带来源标注")
    }

    @Test
    fun `无 modelImages 不注入 user 消息`() = runBlocking {
        val result = ToolResultContent("纯文本结果", images = listOf("file:///cache/display.jpg"))
        val parts = mutableListOf<com.mine.mio.core.model.ChatMessagePart>()
        val out = runToolRound(FixedDispatcher(result), listOf(call()), identity, parts, GenerationStatsCollector(), 1, {})

        assertEquals(1, out.messages.size, "只有 tool 消息，无注入")
        assertEquals("tool", out.messages.single().role)
        assertEquals(1, parts.count { it is com.mine.mio.core.model.ChatMessagePart.Image }, "展示通道照常上屏")
    }

    @Test
    fun `多图按序注入同一条 user 消息`() = runBlocking {
        val result = ToolResultContent("两图", modelImages = listOf("file:///a.jpg", "file:///b.jpg"))
        val parts = mutableListOf<com.mine.mio.core.model.ChatMessagePart>()
        val out = runToolRound(FixedDispatcher(result), listOf(call()), identity, parts, GenerationStatsCollector(), 1, {})

        assertEquals(
            listOf(PromptImage("file:///a.jpg"), PromptImage("file:///b.jpg")),
            out.messages[1].images,
            "多图并列同一条图片消息",
        )
    }

    @Test
    fun `并发多工具时_全部tool消息连续排完后再追加user图片消息`() = runBlocking {
        val dispatcher = object : ToolDispatcher {
            override suspend fun dispatch(
                name: String,
                arguments: JsonObject,
                identity: TurnIdentity,
                callId: String?,
            ) = when (name) {
                "browser_screenshot" -> ToolResultContent("""{"status":"ready"}""", modelImages = listOf("file:///shot.jpg"))
                else -> ToolResultContent("""{"status":"ready","tabs":[]}""")
            }
        }
        val calls = listOf(call("browser_screenshot"), call("browser_tabs"))
        val parts = mutableListOf<com.mine.mio.core.model.ChatMessagePart>()
        val out = runToolRound(dispatcher, calls, identity, parts, GenerationStatsCollector(), 1, {})

        assertEquals(listOf("tool", "tool", "user"), out.messages.map { it.role }, "两条 tool 必须连续，图片 user 消息排在最后")
        assertEquals("c-browser_screenshot", out.messages[0].toolCallId)
        assertEquals("c-browser_tabs", out.messages[1].toolCallId)
        assertEquals(listOf(PromptImage("file:///shot.jpg")), out.messages[2].images)
    }
}
