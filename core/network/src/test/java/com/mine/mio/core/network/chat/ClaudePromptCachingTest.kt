package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Claude 自动提示词缓存回归：默认发顶层 cache_control，extraBody 可覆写 TTL 或置 null 关闭。
class ClaudePromptCachingTest {

    private val provider = Provider(
        id = "p1",
        name = "Claude",
        type = ProviderType.Claude,
        apiKey = "k",
    )

    private fun bodyOf(extraBody: JsonObject? = null): JsonObject {
        val raw = ClaudeStreamFormat.buildRequest(
            ChatStreamRequest(
                messages = listOf(
                    PromptMessage("system", listOf("You are a coding assistant.")),
                    PromptMessage("user", listOf("你好")),
                ),
                modelId = "claude-sonnet-4-6",
                provider = provider,
                extraBody = extraBody,
            ),
        ).body!!.let { b ->
            val buf = Buffer()
            b.writeTo(buf)
            buf.readUtf8()
        }
        return streamJson.parseToJsonElement(raw).jsonObject
    }

    @Test
    fun `默认请求携带顶层 ephemeral 自动缓存声明`() {
        val body = bodyOf()
        val cache = body["cache_control"]!!.jsonObject
        assertEquals("ephemeral", cache["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `extraBody 可覆写缓存 TTL`() {
        val extra = buildJsonObject {
            put("cache_control", buildJsonObject {
                put("type", "ephemeral")
                put("ttl", "1h")
            })
        }
        val cache = bodyOf(extra)["cache_control"]!!.jsonObject
        assertEquals("ephemeral", cache["type"]!!.jsonPrimitive.content)
        assertEquals("1h", cache["ttl"]!!.jsonPrimitive.content)
    }

    @Test
    fun `extraBody 置 null 可显式关闭自动缓存`() {
        val extra = buildJsonObject { put("cache_control", JsonNull) }
        assertFalse(bodyOf(extra).containsKey("cache_control"))
    }

    @Test
    fun `parseUsage 正确统计缓存命中与写入 token`() {
        val startPayload = """
            {"type":"message_start","message":{"usage":{"input_tokens":120,"cache_read_input_tokens":1800,"cache_creation_input_tokens":400}}}
        """.trimIndent()
        val usage = ClaudeStreamFormat.parseUsage(startPayload)!!
        assertEquals(2320, usage.promptTokens)
        assertEquals(1800, usage.cachedTokens)
    }

    @Test
    fun `developer 角色在 OpenAI 原生透传并在 Claude 与 Gemini 归入顶层 system`() {
        val msgs = listOf(
            PromptMessage("system", listOf("sys")),
            PromptMessage("developer", listOf("dev-rule")),
            PromptMessage("user", listOf("hi")),
        )
        fun readJson(req: okhttp3.Request): JsonObject {
            val buf = Buffer()
            req.body!!.writeTo(buf)
            return streamJson.parseToJsonElement(buf.readUtf8()).jsonObject
        }

        val openai = readJson(
            OpenAiStreamFormat.buildRequest(
                ChatStreamRequest(msgs, "gpt-5", Provider("p", "OpenAI", ProviderType.OpenAI, apiKey = "k")),
            ),
        )
        assertEquals(
            listOf("system", "developer", "user"),
            openai["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content },
        )

        val responses = readJson(
            OpenAiResponsesStreamFormat.buildRequest(
                ChatStreamRequest(msgs, "gpt-5", Provider("p", "Resp", ProviderType.OpenAIResponses, apiKey = "k")),
            ),
        )
        assertEquals(
            listOf("system", "developer", "user"),
            responses["input"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content },
        )

        val claude = readJson(ClaudeStreamFormat.buildRequest(ChatStreamRequest(msgs, "claude-sonnet-4-6", provider)))
        assertEquals("sys\ndev-rule", claude["system"]!!.jsonPrimitive.content)
        assertEquals(listOf("user"), claude["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content })

        val gemini = readJson(
            GeminiStreamFormat.buildRequest(
                ChatStreamRequest(msgs, "gemini-2.5-pro", Provider("p", "Gemini", ProviderType.Google, apiKey = "k")),
            ),
        )
        val sysText = gemini["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertEquals("sys\ndev-rule", sysText)
        assertTrue(gemini["contents"]!!.jsonArray.size == 1)
    }
}
