package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ToolCall
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// OpenAI Responses 无状态加密推理项往返回归：include 声明、流尾收块、下一轮先于工具调用原样回放、异协议隔离。
class OpenAiResponsesReasoningReplayTest {

    private val provider = Provider(
        id = "p1",
        name = "OpenAI Responses",
        type = ProviderType.OpenAIResponses,
        apiKey = "k",
    )

    private fun bodyOf(messages: List<PromptMessage>): JsonObject {
        val raw = OpenAiResponsesStreamFormat.buildRequest(
            ChatStreamRequest(messages = messages, modelId = "gpt-5", provider = provider),
        ).body!!.let { b ->
            val buf = Buffer()
            b.writeTo(buf)
            buf.readUtf8()
        }
        return streamJson.parseToJsonElement(raw).jsonObject
    }

    @Test
    fun `无状态请求默认包含 reasoning_encrypted_content`() {
        val body = bodyOf(listOf(PromptMessage("user", listOf("算一下"))))
        val include = body["include"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("reasoning.encrypted_content"), include)
    }

    @Test
    fun `流式收块与下一轮回放完整保真`() {
        val acc = mutableMapOf<Int, NativeBlockAcc>()
        OpenAiResponsesStreamFormat.accumulateNativeBlocks(
            """{"type":"response.output_item.done","output_index":0,"item":{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"思路"}],"encrypted_content":"ENC_BLOB_123"}}""",
            acc,
        )
        val block = OpenAiResponsesStreamFormat.buildNativeBlock(acc.getValue(0))!!
        assertEquals(ProviderType.OpenAIResponses, block.protocol)
        assertEquals("ENC_BLOB_123", block.payload["encrypted_content"]!!.jsonPrimitive.content)

        val foreign = NativeBlock(
            ProviderType.Claude,
            buildJsonObject { put("type", "thinking"); put("thinking", "x"); put("signature", "s") },
        )
        val body = bodyOf(
            listOf(
                PromptMessage(
                    role = "assistant",
                    texts = listOf("查一下"),
                    toolCalls = listOf(ToolCall("c1", "lookup", buildJsonObject { })),
                    nativeBlocks = listOf(foreign, block),
                ),
            ),
        )
        val items = body["input"]!!.jsonArray
        assertEquals(3, items.size)
        assertEquals("reasoning", items[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("ENC_BLOB_123", items[0].jsonObject["encrypted_content"]!!.jsonPrimitive.content)
        assertEquals("assistant", items[1].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("function_call", items[2].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `缺少 encrypted_content 的 reasoning 项不产生专有块`() {
        val acc = mutableMapOf<Int, NativeBlockAcc>()
        OpenAiResponsesStreamFormat.accumulateNativeBlocks(
            """{"type":"response.output_item.done","output_index":0,"item":{"type":"reasoning","id":"rs_2","summary":[]}}""",
            acc,
        )
        assertTrue(acc.isEmpty())
        assertNull(OpenAiResponsesStreamFormat.buildNativeBlock(NativeBlockAcc().apply { type = "reasoning" }))
    }
}
