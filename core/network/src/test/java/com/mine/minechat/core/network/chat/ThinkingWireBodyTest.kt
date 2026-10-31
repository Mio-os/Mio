package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.forType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 三协议思考注入的**请求体**回归。
 *
 * 事故：思考档位选中非「关闭」时，`ThinkingConfig.buildExtraBody()` 产出 OpenAI 口味的顶层
 * `reasoning_effort`，被 `deepMerge` 原样并进 **Gemini** 请求体顶层。`GenerateContentRequest` 没有这个字段
 * ⇒ proto-JSON 解析器硬拒 400（Google 原文 `Unknown name "reasoning_effort" at 'request': Cannot find field.`）。
 *
 * 本测试读的是**最终 HTTP 请求体**（`buildRequest().body`），不是中间片段——中间片段对但合并错、
 * 或键位置放错，都必须在"发出去的字节"这一层被抓住。
 */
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
    fun `助手只配了 OpenAI 档位时 Gemini 请求体不出现 reasoning_effort`() {
        // 原事故现场：助手 thinking 里那份**OpenAI** 配置档位选到「高」。
        // 真实防线在请求侧——按当前模型协议取那一份（`forType(Google)` 拿到的是 Gemini 配置，不是 OpenAI 那份）；
        // 若哪天有人退回「直接 buildExtraBody()」，下面第一行断言就会当场炸。
        val assistantThinking = mapOf(
            ProviderType.OpenAI to ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 3),
        )
        val fragment = assistantThinking.forType(ProviderType.Google).buildExtraBody()
        val body = bodyOf(ProviderType.Google, fragment)
        assertFalse(body.containsKey("reasoning_effort"), "Gemini 请求体顶层不得出现 reasoning_effort")
        // 且 Gemini 那份仍按自己的模板注入（证明确实取到了 Gemini 配置而非空片段）
        assertTrue(body["generationConfig"]!!.jsonObject.containsKey("thinkingConfig"))
    }

    @Test
    fun `合并层本身不拦跨协议键因此请求侧取对协议是唯一防线`() {
        // 钉住 deepMerge 的契约边界：它只做「深度合并 + null 摘键」，**不认识协议**——
        // 把一个非空的 OpenAI 片段喂给 Gemini 体，顶层照样会出现 reasoning_effort。
        // 故「请求侧必须按协议取配置」不是风格问题，而是唯一防线（上面那条测试守的就是它）。
        val leaked = bodyOf(
            ProviderType.Google,
            ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 3).buildExtraBody(),
        )
        assertTrue(leaked.containsKey("reasoning_effort"))
    }

    @Test
    fun `Gemini 默认档不发 thinkingLevel 只发 includeThoughts`() {
        val body = bodyOf(ProviderType.Google, ProviderType.Google.defaultThinking().buildExtraBody())
        val thinking = body["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        // 「默认」档 = 不发强度键（proto-JSON 不接受 null 枚举值）
        assertFalse(thinking.containsKey("thinkingLevel"), "默认档不得发送 thinkingLevel")
        assertTrue(thinking["includeThoughts"]!!.jsonPrimitive.boolean)
        // 采样参数块仍在（deepMerge 是合并不是覆盖）
        assertTrue(body["generationConfig"]!!.jsonObject.isNotEmpty())
    }

    @Test
    fun `Gemini 选中档位发出小写 thinkingLevel`() {
        val cfg = ProviderType.Google.defaultThinking().copy(selectedIndex = 4)
        val body = bodyOf(ProviderType.Google, cfg.buildExtraBody())
        val thinking = body["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        assertEquals("high", thinking["thinkingLevel"]!!.jsonPrimitive.content)
    }

    @Test
    fun `OpenAI 请求体顶层带 reasoning_effort 且关闭档不发该键`() {
        val on = bodyOf(ProviderType.OpenAI, ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 3).buildExtraBody())
        assertEquals("high", on["reasoning_effort"]!!.jsonPrimitive.content)
        val off = bodyOf(ProviderType.OpenAI, ProviderType.OpenAI.defaultThinking().buildExtraBody())
        assertFalse(off.containsKey("reasoning_effort"), "关闭档不得发送 reasoning_effort")
    }

    @Test
    fun `Claude 默认注入 adaptive 且整个 output_config 被摘除`() {
        // 默认档 effort = null ⇒ 递归清理后 output_config 变空对象 ⇒ **连父键一并摘除**
        // （见 MergeJson.deepMerge：空对象无意义，不发）⇒ 用模型自身默认强度。
        val body = bodyOf(ProviderType.Claude, ProviderType.Claude.defaultThinking().buildExtraBody())
        assertFalse(body.containsKey("reasoning_effort"), "绝不把 OpenAI 的键喂给 Claude")
        assertFalse(body.containsKey("generationConfig"), "绝不把 Gemini 的键喂给 Claude")
        val thinking = body["thinking"]!!.jsonObject
        assertEquals("adaptive", thinking["type"]!!.jsonPrimitive.content)
        assertEquals("summarized", thinking["display"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("output_config"), "默认档不得发送空 output_config")
    }

    @Test
    fun `Claude 选中档位发送小写 effort`() {
        val body = bodyOf(ProviderType.Claude, ProviderType.Claude.defaultThinking().copy(selectedIndex = 2).buildExtraBody())
        assertEquals("medium", body["output_config"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
    }

    @Test
    fun `缺配置时按协议默认取片段`() {
        val map = emptyMap<ProviderType, ThinkingConfig>()
        // 空 Map（未配置）⇒ forType 回退协议默认 ⇒ Gemini 仍只发 includeThoughts，不发强度键
        val body = bodyOf(ProviderType.Google, map.forType(ProviderType.Google).buildExtraBody())
        val thinking = body["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        assertFalse(thinking.containsKey("thinkingLevel"))
        assertTrue(thinking["includeThoughts"]!!.jsonPrimitive.boolean)
    }
}