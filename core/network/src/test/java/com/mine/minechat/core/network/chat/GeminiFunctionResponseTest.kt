package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.PromptMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * Gemini **工具结果消息（functionResponse）形态**回归（2026-10-13，真机实证）。
 *
 * 用真实 key 打 `generativelanguage.googleapis.com` 的两条硬结论（`gemini-3.5-flash-lite`）：
 *
 * ① **role 必须是 `user`**，写 `function` 即 400：
 *    `Role 'function' is not supported. Please use a valid role: SYSTEM, SYSTEM_1, USER,
 *     ASSISTANT, DEVELOPER, CONTEXT, USER_CONTEXT, MODEL, USER.`
 *
 * ② **functionResponse.name 必须是函数名**（如 `get_weather`），不能拿调用 id（如 `call_43493`）充数，
 *    空名即 400：`GenerateContentRequest.contents[2].parts[0].function_response.name: Name cannot be empty.`
 *
 * 同批实测还确认了两件正面事实（见 `GeminiThoughtSignatureTest` 与本文件）：
 *  - 带**真签名**回传 → 200（正确形态）；
 *  - 缺签名 → 400 `Function call is missing a thought_signature in functionCall parts`；
 *  - 占位值 `skip_thought_signature_validator` → **200**（兜底策略真机有效）；
 *  - 乱填非 base64 的签名 → 400 `Base64 decoding failed`（占位值必须是合法 base64 串，
 *    恰好该魔法串本身合法，故可用）。
 */
class GeminiFunctionResponseTest {

    private val provider = Provider(
        id = "p1",
        name = "测试",
        type = ProviderType.Google,
        baseUrls = emptyMap(),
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
        // 真机：role=function ⇒ 400 "Role 'function' is not supported."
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
        // 真机：name 为空 ⇒ 400；拿 id 充数同样不是函数名。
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
        // 真机接受形态：response 是对象，结果文本在 result 键下。
        val body = bodyOf(listOf(PromptMessage("tool", listOf("20C sunny"), toolName = "get_weather")))
        val fr = contentsOf(body)[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["functionResponse"]!!.jsonObject
        assertEquals("20C sunny", fr["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)
    }

    @Test
    fun `toolName 缺失时退化为空串而非崩溃`() {
        // 兜底：历史消息可能没有 toolName（旧数据 / 非工具来源）；空名会被服务端拒，
        // 但客户端不得因此崩溃——报错交给服务端文案。
        val body = bodyOf(listOf(PromptMessage("tool", listOf("x"), toolCallId = "call_1")))
        val fr = contentsOf(body)[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["functionResponse"]!!.jsonObject
        assertEquals("", fr["name"]!!.jsonPrimitive.content)
    }
}