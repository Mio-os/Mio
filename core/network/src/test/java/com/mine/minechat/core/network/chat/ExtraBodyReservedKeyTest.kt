package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.PromptMessage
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

/**
 * `extraBody` **保留键封口**回归。
 *
 * 事故形态：三个 format 都是先写死 `model` / `stream` / `stream_options` / `messages`、**最后**才
 * `deepMerge(extraBody)`，而 `extraBody` 来自用户自由书写的思考模板 ⇒ 模板里写一句 `"stream": false`
 * 就能把请求改成非流式，解析侧却仍按 SSE 读 ⇒ 整条流静默挂住到看门狗判死（首字节 120s / 进流 60s），
 * 用户看到的是「请求超时」。
 *
 * 断言读的是**发出去的字节**（`buildRequest().body`），不是中间片段——封口若只在片段层做、
 * 忘接 format，本测试必炸。
 */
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
            ProviderType.Claude -> ClaudeStreamFormat
        }
        val raw = format.buildRequest(request(type, extraBody)).body!!.let { b ->
            val buf = okio.Buffer()
            b.writeTo(buf)
            buf.readUtf8()
        }
        return streamJson.parseToJsonElement(raw).jsonObject
    }

    /** 用户模板能写出的最坏片段：改流式、改模型、清空历史。 */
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
}
