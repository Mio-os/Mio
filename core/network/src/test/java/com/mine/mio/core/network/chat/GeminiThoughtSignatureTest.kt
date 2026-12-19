package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamRequest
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Gemini thoughtSignature 往返回归：钉「收」（签名归到正确调用）与「发」（原样写回原 part）两端
class GeminiThoughtSignatureTest {

    private val provider = Provider(
        id = "p1",
        name = "测试",
        type = ProviderType.Google,
        apiKey = "k",
    )

    private fun chunk(partsJson: String): String =
        """{"candidates":[{"content":{"role":"model","parts":[$partsJson]}}]}"""

    private fun accumulate(vararg payloads: String): Map<Int, ToolCallAcc> {
        val acc = mutableMapOf<Int, ToolCallAcc>()
        payloads.forEach { GeminiStreamFormat.accumulateToolCalls(it, acc) }
        return acc
    }

    private fun callsOf(acc: Map<Int, ToolCallAcc>): List<ToolCall> = acc.entries.map { (i, a) ->
        ToolCall(
            id = a.id ?: "call_$i",
            name = a.name.orEmpty(),
            arguments = a.arguments.toString()
                .takeIf { it.isNotBlank() }
                ?.let { streamJson.parseToJsonElement(it).jsonObject }
                ?: buildJsonObject { },
            thoughtSignature = a.thoughtSignature,
        )
    }

    private fun bodyOf(messages: List<PromptMessage>, modelId: String = "gemini-3-pro"): JsonObject {
        val raw = GeminiStreamFormat.buildRequest(
            ChatStreamRequest(messages = messages, modelId = modelId, provider = provider),
        ).body!!.let { b ->
            val buf = okio.Buffer()
            b.writeTo(buf)
            buf.readUtf8()
        }
        return streamJson.parseToJsonElement(raw).jsonObject
    }

    // 取出请求体里第 [index] 条 contents 的 parts 数组
    private fun partsOf(body: JsonObject, index: Int) =
        body["contents"]!!.jsonArray[index].jsonObject["parts"]!!.jsonArray

    // ---------- 收：签名归位 ----------

    @Test
    fun `单个 functionCall 的签名被收下`() {
        val acc = accumulate(
            chunk(
                """{"functionCall":{"name":"get_weather","args":{"city":"Paris"}},"thoughtSignature":"SIG_A"}""",
            ),
        )
        val calls = callsOf(acc)
        assertEquals(1, calls.size)
        assertEquals("SIG_A", calls[0].thoughtSignature)
    }

    @Test
    fun `并行调用只有第一个带签名 第二个保持 null`() {
        // 官方：并行 FC 时签名只挂在第一个 functionCall part 上
        val acc = accumulate(
            chunk(
                """{"functionCall":{"name":"f1","args":{"a":1}},"thoughtSignature":"SIG_A"},""" +
                    """{"functionCall":{"name":"f2","args":{"b":2}}}""",
            ),
        )
        val calls = callsOf(acc)
        assertEquals(2, calls.size)
        assertEquals("SIG_A", calls[0].thoughtSignature)
        assertNull(calls[1].thoughtSignature, "并行第二个 FC 不得凭空获得签名")
    }

    @Test
    fun `签名落在空 text 部件时回填给首个缺签名的调用`() {
        // 流式且无 FC 时，签名可能出现在一个空 text 部件里
        val acc = accumulate(
            chunk("""{"functionCall":{"name":"get_weather","args":{"city":"Paris"}}}"""),
            chunk("""{"text":"","thoughtSignature":"SIG_LATE"}"""),
        )
        assertEquals("SIG_LATE", callsOf(acc)[0].thoughtSignature)
    }

    @Test
    fun `同一 chunk 内联签名优先 孤儿签名不得错配给第二个并行调用`() {
        // 内联签名已归属 FC1，孤儿签名不得再错配给 FC2
        val acc = accumulate(
            chunk(
                """{"functionCall":{"name":"f1","args":{}},"thoughtSignature":"SIG_INLINE"},""" +
                    """{"functionCall":{"name":"f2","args":{}}},""" +
                    """{"text":"","thoughtSignature":"SIG_ORPHAN"}""",
            ),
        )
        val calls = callsOf(acc)
        assertEquals("SIG_INLINE", calls[0].thoughtSignature)
        assertNull(calls[1].thoughtSignature)
    }

    @Test
    fun `顺序多步调用各自保留自己的签名`() {
        val acc = accumulate(
            chunk("""{"functionCall":{"name":"check_flight","args":{}},"thoughtSignature":"SIG_1"}"""),
            chunk("""{"functionCall":{"name":"book_taxi","args":{}},"thoughtSignature":"SIG_2"}"""),
        )
        val calls = callsOf(acc)
        assertEquals("SIG_1", calls[0].thoughtSignature)
        assertEquals("SIG_2", calls[1].thoughtSignature)
    }

    @Test
    fun `非 Gemini 网关不带签名时不产生字段`() {
        val acc = accumulate(chunk("""{"functionCall":{"name":"f1","args":{}}}"""))
        assertNull(callsOf(acc)[0].thoughtSignature)
    }

    // ---------- 发：签名原样回到那个 part ----------

    @Test
    fun `签名被写回 model 消息的 functionCall part`() {
        val calls = callsOf(
            accumulate(
                chunk("""{"functionCall":{"name":"get_weather","args":{"city":"Paris"}},"thoughtSignature":"SIG_A"}"""),
            ),
        )
        val parts = partsOf(bodyOf(listOf(PromptMessage("assistant", emptyList(), toolCalls = calls))), 0)
        assertEquals("SIG_A", parts[0].jsonObject["thoughtSignature"]!!.jsonPrimitive.content)
        assertEquals("get_weather", parts[0].jsonObject["functionCall"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `并行调用回传时只有第一个 part 带签名键`() {
        val calls = callsOf(
            accumulate(
                chunk(
                    """{"functionCall":{"name":"f1","args":{}},"thoughtSignature":"SIG_A"},""" +
                        """{"functionCall":{"name":"f2","args":{}}}""",
                ),
            ),
        )
        val parts = partsOf(bodyOf(listOf(PromptMessage("assistant", emptyList(), toolCalls = calls))), 0)
        assertTrue(parts[0].jsonObject.containsKey("thoughtSignature"))
        assertFalse(parts[1].jsonObject.containsKey("thoughtSignature"), "无签名的并行 FC 不得写出该键")
    }

    @Test
    fun `Gemini 3 缺真签名时首个 FC 补占位值 后续并行 FC 不补`() {
        // 真机实证：缺签名 400，占位值 200；并行时占位值只补首个 FC
        val calls = callsOf(
            accumulate(
                chunk(
                    """{"functionCall":{"name":"f1","args":{}}},""" +
                        """{"functionCall":{"name":"f2","args":{}}}""",
                ),
            ),
        )
        val parts = partsOf(bodyOf(listOf(PromptMessage("assistant", emptyList(), toolCalls = calls))), 0)
        assertEquals("skip_thought_signature_validator", parts[0].jsonObject["thoughtSignature"]!!.jsonPrimitive.content)
        assertFalse(parts[1].jsonObject.containsKey("thoughtSignature"))
    }

    @Test
    fun `Gemini 3 有真签名时不覆盖成占位值`() {
        val calls = callsOf(
            accumulate(chunk("""{"functionCall":{"name":"f1","args":{}},"thoughtSignature":"SIG_REAL"}""")),
        )
        val parts = partsOf(bodyOf(listOf(PromptMessage("assistant", emptyList(), toolCalls = calls))), 0)
        assertEquals("SIG_REAL", parts[0].jsonObject["thoughtSignature"]!!.jsonPrimitive.content)
    }

    @Test
    fun `Gemini 2_5 缺签名时不注入占位值`() {
        // 2.5 系签名可选，无谓注入只添噪声
        val calls = callsOf(accumulate(chunk("""{"functionCall":{"name":"f1","args":{}}}""")))
        val parts = partsOf(
            bodyOf(listOf(PromptMessage("assistant", emptyList(), toolCalls = calls)), modelId = "gemini-2.5-flash"),
            0,
        )
        assertFalse(parts[0].jsonObject.containsKey("thoughtSignature"))
    }

    @Test
    fun `非 Gemini 模型名缺签名时不注入占位值`() {
        // 兼容网关可能填任意模型名；非 gemini-3 一律不注入
        val calls = callsOf(accumulate(chunk("""{"functionCall":{"name":"f1","args":{}}}""")))
        val parts = partsOf(
            bodyOf(listOf(PromptMessage("assistant", emptyList(), toolCalls = calls)), modelId = "gemini-pro"),
            0,
        )
        assertFalse(parts[0].jsonObject.containsKey("thoughtSignature"))
    }

    @Test
    fun `纯文本消息不受影响`() {
        val parts = partsOf(bodyOf(listOf(PromptMessage("user", listOf("你好")))), 0)
        assertEquals("你好", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertFalse(parts[0].jsonObject.containsKey("thoughtSignature"))
    }

    @Test
    fun `isGemini3PlusModel 按单源目录识别 3+ 系列及 models 前缀并安全排除旧版与未登记未来模型`() {
        assertTrue(isGemini3PlusModel("gemini-3-pro"))
        assertTrue(isGemini3PlusModel("models/gemini-3.5-flash-lite"))
        assertTrue(isGemini3PlusModel("gemini-4-carbon"))
        assertFalse(isGemini3PlusModel("gemini-2.5-flash"))
        assertFalse(isGemini3PlusModel("gemini-1.5-pro"))
        assertFalse(isGemini3PlusModel("gemini-pro"))
        assertFalse(isGemini3PlusModel("gemini-30-pro"))
        // Day-0 未登记模型优雅回落，不靠正则硬猜
        assertFalse(isGemini3PlusModel("gemini-5-pro"))
    }
}