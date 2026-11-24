package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.PromptMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

// Gemini 工具结果消息（functionResponse）形态回归：role 必须 user、name 必须函数名、结果放 result 键
class GeminiFunctionResponseTest {

    private val provider = Provider(
        id = "p1",
        name = "测试",
        type = ProviderType.Google,
        apiKey = "k",
    )

    private val json = Json { ignoreUnknownKeys = true }

    private fun bodyOf(messages: List<PromptMessage>): JsonObject {
        val raw = GeminiStreamFormat.buildRequest(
            ChatStreamRequest(messages = messages, modelId = "gemini-3.5-flash-lite", provider = provider),
        ).body!!.let { b ->
            val buf = Buffer()
            b.writeTo(buf)
            buf.readUtf8()
        }
        return json.parseToJsonElement(raw).jsonObject
    }

    private fun contentsOf(body: JsonObject) = body["contents"]!!.jsonArray

    @Test
    fun `工具结果消息 role 必须是 user 而非 function`() {
        // 真机实证：role=function 被 400 拒
        val body = bodyOf(
            listOf(
                PromptMessage("user", listOf("查天气")),
                PromptMessage("tool", listOf("20C"), toolCallId = "call_43493", toolName = "get_weather"),
            ),
        )
        val role = contentsOf(body)[1].jsonObject["role"]!!.jsonPrimitive.content
        assertEquals("user", role)
    }

    @Test
    fun `functionResponse name 用函数名而非调用 id`() {
        // 真机实证：name 为空被 400 拒，调用 id 也不是函数名
        val body = bodyOf(
            listOf(
                PromptMessage("tool", listOf("20C"), toolCallId = "call_43493", toolName = "get_weather"),
            ),
        )
        val fr = contentsOf(body)[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["functionResponse"]!!.jsonObject
        assertEquals("get_weather", fr["name"]!!.jsonPrimitive.content)
        assertFalse(fr["name"]!!.jsonPrimitive.content.startsWith("call_"), "不得把调用 id 当函数名")
    }

    @Test
    fun `响应体原样放 result 键`() {
        // 真机接受形态：response 是对象，结果文本在 result 键下
        val body = bodyOf(listOf(PromptMessage("tool", listOf("20C sunny"), toolName = "get_weather")))
        val fr = contentsOf(body)[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["functionResponse"]!!.jsonObject
        assertEquals("20C sunny", fr["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)
    }

    @Test
    fun `toolName 缺失时退化为空串而非崩溃`() {
        // 兜底：历史消息可能没有 toolName；空名由服务端报错，客户端不崩溃
        val body = bodyOf(listOf(PromptMessage("tool", listOf("x"), toolCallId = "call_1")))
        val fr = contentsOf(body)[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["functionResponse"]!!.jsonObject
        assertEquals("", fr["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `连续多个 tool 结果合并进同一 user 轮且 Gemini 3_4 透传配对 id`() {
        val body = bodyOf(
            listOf(
                PromptMessage("tool", listOf("20C"), toolCallId = "fc_1", toolName = "get_weather"),
                PromptMessage("tool", listOf("saved"), toolCallId = "fc_2", toolName = "save_note"),
            ),
        )
        assertEquals(1, contentsOf(body).size)
        val parts = contentsOf(body)[0].jsonObject["parts"]!!.jsonArray
        assertEquals(2, parts.size)
        assertEquals("fc_1", parts[0].jsonObject["functionResponse"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("fc_2", parts[1].jsonObject["functionResponse"]!!.jsonObject["id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `工具结果后紧跟视觉通道user消息时合并进同一user轮避免连续user报400`() {
        val body = bodyOf(
            listOf(
                PromptMessage("tool", listOf("shot"), toolCallId = "fc_1", toolName = "browser_screenshot"),
                PromptMessage("tool", listOf("tabs"), toolCallId = "fc_2", toolName = "browser_tabs"),
                PromptMessage("user", listOf("（browser_screenshot 返回的图片）")),
            ),
        )
        assertEquals(1, contentsOf(body).size, "functionResponse 与紧随的 user 提示必须合并进同一条 user 轮")
        val parts = contentsOf(body)[0].jsonObject["parts"]!!.jsonArray
        assertEquals(3, parts.size)
        assertEquals("browser_screenshot", parts[0].jsonObject["functionResponse"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("browser_tabs", parts[1].jsonObject["functionResponse"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("（browser_screenshot 返回的图片）", parts[2].jsonObject["text"]!!.jsonPrimitive.content)
    }
}