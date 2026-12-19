package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolCall
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

// 思考回传的最终 HTTP 请求体回归：
// OpenAI = assistant 历史行带 reasoning_content（纯文本轮与工具轮两形态）；
// Claude = 纯文本轮 thinking 签名块先于正文；其余协议不消费 reasoning。
class ReasoningPassbackWireTest {

    private fun bodyOf(
        type: ProviderType,
        messages: List<PromptMessage>,
    ): JsonObject {
        val format = when (type) {
            ProviderType.OpenAI -> OpenAiStreamFormat
            ProviderType.OpenAIResponses -> OpenAiResponsesStreamFormat
            ProviderType.Google -> GeminiStreamFormat
            ProviderType.GeminiInteractions -> GeminiInteractionsStreamFormat
            ProviderType.Claude -> ClaudeStreamFormat
        }
        val raw = format.buildRequest(
            ChatStreamRequest(
                messages = messages,
                modelId = "m",
                provider = Provider(id = "p1", name = "测试", type = type, apiKey = "k"),
            ),
        ).body!!.let { b ->
            val buf = okio.Buffer()
            b.writeTo(buf)
            buf.readUtf8()
        }
        return streamJson.parseToJsonElement(raw).jsonObject
    }

    @Test
    fun `OpenAI 纯文本 assistant 行带 reasoning_content`() {
        val body = bodyOf(
            ProviderType.OpenAI,
            listOf(
                PromptMessage(role = "user", texts = listOf("问")),
                PromptMessage(role = "assistant", texts = listOf("答"), reasoning = "先想"),
                PromptMessage(role = "user", texts = listOf("追问")),
            ),
        )
        val messages = body["messages"]!!.jsonArray
        val assistant = messages.map { it.jsonObject }.first { it["role"]!!.jsonPrimitive.content == "assistant" }
        assertEquals("先想", assistant["reasoning_content"]!!.jsonPrimitive.content)
        assertEquals("答", assistant["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun `OpenAI 工具轮 assistant 行 reasoning_content 与 tool_calls 并存`() {
        val body = bodyOf(
            ProviderType.OpenAI,
            listOf(
                PromptMessage(
                    role = "assistant",
                    texts = listOf("先查"),
                    toolCalls = listOf(ToolCall(id = "c1", name = "search", arguments = JsonObject(emptyMap()))),
                    reasoning = "要查了",
                ),
            ),
        )
        val assistant = body["messages"]!!.jsonArray.first().jsonObject
        assertEquals("要查了", assistant["reasoning_content"]!!.jsonPrimitive.content)
        assertEquals("c1", assistant["tool_calls"]!!.jsonArray.first().jsonObject["id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `无思考载荷的 assistant 行不出现 reasoning_content 键`() {
        val body = bodyOf(
            ProviderType.OpenAI,
            listOf(PromptMessage(role = "assistant", texts = listOf("答"))),
        )
        val assistant = body["messages"]!!.jsonArray.first().jsonObject
        assertFalse(assistant.containsKey("reasoning_content"), "无载荷不得发空键")
    }

    @Test
    fun `Claude 纯文本轮 thinking 签名块先于正文`() {
        val thinking = NativeBlock(
            protocol = ProviderType.Claude,
            payload = buildJsonObject {
                put("type", "thinking")
                put("thinking", "")
                put("signature", "SIG_A")
            },
        )
        val body = bodyOf(
            ProviderType.Claude,
            listOf(PromptMessage(role = "assistant", texts = listOf("答"), nativeBlocks = listOf(thinking))),
        )
        val content = body["messages"]!!.jsonArray.first().jsonObject["content"]!!.jsonArray
        assertEquals("thinking", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("SIG_A", content[0].jsonObject["signature"]!!.jsonPrimitive.content)
        assertEquals("text", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("答", content[1].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `Gemini 不消费 reasoning 载荷`() {
        // Gemini 思考回传须原样 thoughtSignature（未落库），reasoning 文本不得伪装成正文/thought 部件
        val body = bodyOf(
            ProviderType.Google,
            listOf(PromptMessage(role = "assistant", texts = listOf("答"), reasoning = "先想")),
        )
        val parts = body["contents"]!!.jsonArray.first().jsonObject["parts"]!!.jsonArray
        assertEquals(1, parts.size, "思考原文不得混进 Gemini contents")
        assertEquals("答", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
    }
}
