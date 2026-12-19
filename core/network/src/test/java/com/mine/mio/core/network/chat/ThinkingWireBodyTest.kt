package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ThinkingConfig
import com.mine.mio.core.model.ThinkingLevel
import com.mine.mio.core.model.defaultThinking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 五协议思考注入的最终 HTTP 请求体回归：
// 1. 内置默认模板在空值档位（selectedIndex=0）中性化返回 null，避免向不兼容模型误发 thinking 字段；
// 2. 选中非空档位按协议注入完整思考载荷，绝不把别协议的键漏进请求体；
// 3. 用户自定义模板在空值档位仍保留非 null 字段，JsonNull 键由 deepMerge 摘除。
class ThinkingWireBodyTest {

    private val provider = Provider(
        id = "p1",
        name = "测试",
        type = ProviderType.Google,
        apiKey = "k",
    )

    private fun request(type: ProviderType, extraBody: JsonObject?) = ChatStreamRequest(
        messages = listOf(PromptMessage(role = "user", texts = listOf("你好"))),
        modelId = "gemini-3-pro",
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

    @Test
    fun `模型级思考只给当前协议一份 Gemini 选中档位请求体不出现 reasoning_effort`() {
        val fragment = ProviderType.Google.defaultThinking().copy(selectedIndex = 4).buildExtraBody()
        val body = bodyOf(ProviderType.Google, fragment)
        assertFalse(body.containsKey("reasoning_effort"), "Gemini 请求体顶层不得出现 reasoning_effort")
        val thinking = body["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        assertEquals("high", thinking["thinkingLevel"]!!.jsonPrimitive.content)
        assertTrue(thinking["includeThoughts"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `合并层本身不拦跨协议键因此请求侧取对协议是唯一防线`() {
        // 钉住 deepMerge 契约边界：它只做深度合并 + null 摘键，不认识协议——请求侧取对协议是唯一防线
        val leaked = bodyOf(
            ProviderType.Google,
            ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 3).buildExtraBody(),
        )
        assertTrue(leaked.containsKey("reasoning_effort"))
    }

    @Test
    fun `Gemini 与 Claude 默认空档中性化不向请求体误注思考字段`() {
        val googleDefault = ProviderType.Google.defaultThinking().buildExtraBody()
        assertNull(googleDefault, "Google 内置默认空档必须中性化为 null")
        val googleBody = bodyOf(ProviderType.Google, googleDefault)
        assertFalse(googleBody["generationConfig"]!!.jsonObject.containsKey("thinkingConfig"))
        assertFalse(googleBody.containsKey("reasoning_effort"))

        val claudeDefault = ProviderType.Claude.defaultThinking().buildExtraBody()
        assertNull(claudeDefault, "Claude 内置默认空档必须中性化为 null")
        val claudeBody = bodyOf(ProviderType.Claude, claudeDefault)
        assertFalse(claudeBody.containsKey("thinking"))
        assertFalse(claudeBody.containsKey("output_config"))
        assertFalse(claudeBody.containsKey("reasoning_effort"))
        assertFalse(claudeBody.containsKey("generationConfig"))

        val giDefault = ProviderType.GeminiInteractions.defaultThinking().buildExtraBody()
        assertNull(giDefault, "GeminiInteractions 内置默认空档必须中性化为 null")
        val giBody = bodyOf(ProviderType.GeminiInteractions, giDefault)
        assertFalse(giBody.containsKey("generation_config"))
    }

    @Test
    fun `Gemini 选中档位发出小写 thinkingLevel 含 xhigh 且携带 includeThoughts`() {
        val high = bodyOf(ProviderType.Google, ProviderType.Google.defaultThinking().copy(selectedIndex = 4).buildExtraBody())
        val highThinking = high["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        assertEquals("high", highThinking["thinkingLevel"]!!.jsonPrimitive.content)
        assertTrue(highThinking["includeThoughts"]!!.jsonPrimitive.boolean)

        val xhigh = bodyOf(ProviderType.Google, ProviderType.Google.defaultThinking().copy(selectedIndex = 5).buildExtraBody())
        val xhighThinking = xhigh["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        assertEquals("xhigh", xhighThinking["thinkingLevel"]!!.jsonPrimitive.content)
        assertTrue(xhighThinking["includeThoughts"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `GeminiInteractions 选中档位发出蛇形 generation_config`() {
        val cfg = ProviderType.GeminiInteractions.defaultThinking().copy(selectedIndex = 3)
        val body = bodyOf(ProviderType.GeminiInteractions, cfg.buildExtraBody())
        val gen = body["generation_config"]!!.jsonObject
        assertEquals("medium", gen["thinking_level"]!!.jsonPrimitive.content)
        assertEquals("auto", gen["thinking_summaries"]!!.jsonPrimitive.content)
    }

    @Test
    fun `OpenAI 请求体顶层带 reasoning_effort 且关闭档不发该键`() {
        val on = bodyOf(ProviderType.OpenAI, ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 3).buildExtraBody())
        assertEquals("high", on["reasoning_effort"]!!.jsonPrimitive.content)
        val off = bodyOf(ProviderType.OpenAI, ProviderType.OpenAI.defaultThinking().buildExtraBody())
        assertFalse(off.containsKey("reasoning_effort"), "关闭档不得发送 reasoning_effort")
    }

    @Test
    fun `Claude 选中档位注入 adaptive 思考块与小写 effort`() {
        val body = bodyOf(ProviderType.Claude, ProviderType.Claude.defaultThinking().copy(selectedIndex = 2).buildExtraBody())
        assertFalse(body.containsKey("reasoning_effort"), "绝不把 OpenAI 的键喂给 Claude")
        assertFalse(body.containsKey("generationConfig"), "绝不把 Gemini 的键喂给 Claude")
        val thinking = body["thinking"]!!.jsonObject
        assertEquals("adaptive", thinking["type"]!!.jsonPrimitive.content)
        assertEquals("summarized", thinking["display"]!!.jsonPrimitive.content)
        assertEquals("medium", body["output_config"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
    }

    @Test
    fun `用户自定义模板在空值档位仍渲染并仅摘除 null 键`() {
        val custom = ThinkingConfig(
            template = """{"generationConfig":{"thinkingConfig":{"thinkingLevel":${'$'}think,"includeThoughts":true,"customFlag":1}}}""",
            levels = listOf(ThinkingLevel("默认", ""), ThinkingLevel("高", "high")),
            selectedIndex = 0,
        )
        val body = bodyOf(ProviderType.Google, custom.buildExtraBody())
        val thinking = body["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        assertFalse(thinking.containsKey("thinkingLevel"), "null 键仍应被 deepMerge 摘除")
        assertTrue(thinking["includeThoughts"]!!.jsonPrimitive.boolean)
        assertEquals("1", thinking["customFlag"]!!.jsonPrimitive.content)
    }
}
