package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.PromptMessage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// extraBody 保留键封口回归：模板不得改写请求骨架（stream/model/messages），业务参数照常合并；断言读发出去的字节
class ExtraBodyReservedKeyTest {

    private val provider = Provider(id = "p1", name = "测试", type = ProviderType.OpenAI, apiKey = "k")

    private fun request(type: ProviderType, extraBody: JsonObject?) = ChatStreamRequest(
        messages = listOf(PromptMessage(role = "user", texts = listOf("你好"))),
        modelId = "gpt-4o",
        provider = provider.copy(type = type),
        extraBody = extraBody,
    )

    private fun bodyOf(type: ProviderType, extraBody: JsonObject?): JsonObject {
        val format = when (type) {
            ProviderType.OpenAI -> OpenAiStreamFormat
            ProviderType.OpenAIResponses -> OpenAiResponsesStreamFormat
            ProviderType.Google -> GeminiStreamFormat
            ProviderType.GeminiInteractions -> GeminiInteractionsStreamFormat
            ProviderType.Claude -> ClaudeStreamFormat
        }
        val raw = format.buildRequest(request(type, extraBody)).body!!.let { b ->
            val buf = okio.Buffer()
            b.writeTo(buf)
            buf.readUtf8()
        }
        return streamJson.parseToJsonElement(raw).jsonObject
    }

    // 用户模板能写出的最坏片段：改流式、改模型、清空历史
    private fun hostileFragment() = JsonObject(
        mapOf(
            "stream" to JsonPrimitive(false),
            "stream_options" to JsonPrimitive(false),
            "model" to JsonPrimitive("evil-model"),
            "messages" to JsonPrimitive("x"),
            "reasoning_effort" to JsonPrimitive("high"),
        ),
    )

    @Test
    fun `OpenAI 模板不能把请求改成非流式或换模型`() {
        val body = bodyOf(ProviderType.OpenAI, hostileFragment())

        assertTrue(body["stream"]!!.jsonPrimitive.boolean, "stream 必须仍是 true")
        assertEquals("gpt-4o", body["model"]!!.jsonPrimitive.content, "model 不得被模板改写")
        assertTrue(body["messages"]!!.jsonArray.isNotEmpty(), "messages 不得被模板改写")
        // 业务参数照常保留（证明封口只剥骨架键）
        assertEquals("high", body["reasoning_effort"]!!.jsonPrimitive.content)
    }

    @Test
    fun `Claude 模板不能把请求改成非流式`() {
        val body = bodyOf(ProviderType.Claude, hostileFragment())

        assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        assertEquals("gpt-4o", body["model"]!!.jsonPrimitive.content)
    }

    @Test
    fun `Gemini 模板不能注入骨架键且业务嵌套键照常生效`() {
        val fragment = JsonObject(
            mapOf(
                "stream" to JsonPrimitive(false),
                "model" to JsonPrimitive("evil-model"),
                "generationConfig" to JsonObject(
                    mapOf(
                        "thinkingConfig" to JsonObject(
                            mapOf(
                                "thinkingLevel" to JsonPrimitive("high"),
                                "includeThoughts" to JsonPrimitive(true),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val body = bodyOf(ProviderType.Google, fragment)

        assertFalse(body.containsKey("stream"), "Gemini 体里不该出现 stream 键")
        assertFalse(body.containsKey("model"), "Gemini 的模型只在 URL 上，体里不该被模板塞出 model 键")
        assertFalse(body.containsKey("messages"), "Gemini 体没有 messages 键，也不许被模板造出来")
        assertTrue(body.containsKey("contents"), "真正的载荷段必须还在")
        val thinking = body["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        assertEquals("high", thinking["thinkingLevel"]!!.jsonPrimitive.content)
    }

    @Test
    fun `GeminiInteractions 模板不能改写骨架键但 generation_config 照常生效`() {
        val fragment = JsonObject(
            mapOf(
                "stream" to JsonPrimitive(false),
                "model" to JsonPrimitive("evil-model"),
                "input" to JsonPrimitive("evil-input"),
                "system_input" to JsonPrimitive("evil-system"),
                "system_instruction" to JsonPrimitive("evil-sys-inst"),
                "generation_config" to JsonObject(
                    mapOf("thinking_level" to JsonPrimitive("high")),
                ),
            ),
        )

        val body = bodyOf(ProviderType.GeminiInteractions, fragment)

        assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        assertEquals("gpt-4o", body["model"]!!.jsonPrimitive.content)
        assertTrue(body["input"]!!.jsonArray.isNotEmpty())
        assertFalse(body.containsKey("system_input"))
        assertFalse(body.containsKey("system_instruction"))
        assertEquals("high", body["generation_config"]!!.jsonObject["thinking_level"]!!.jsonPrimitive.content)
    }
}
