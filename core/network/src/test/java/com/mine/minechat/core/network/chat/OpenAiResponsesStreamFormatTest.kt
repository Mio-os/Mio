package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * OpenAI **Responses** 格式契约（纯 JVM）。
 *
 * 这里钉的是「协议形状」而不是网络：请求体字段位置、`input[]` 项类型、工具调用分片归并、
 * 语义事件解析、用量字段名——每一处写错都不会抛异常，只会表现为对端 400 或**静默无输出**。
 */
class OpenAiResponsesStreamFormatTest {

    private val provider = Provider(
        id = "p1",
        name = "OpenAI Responses",
        type = ProviderType.OpenAIResponses,
        apiKey = " k ",
    )

    private fun request(
        messages: List<PromptMessage>,
        extraBody: JsonObject? = null,
        tools: List<ToolDefinition> = emptyList(),
    ) = ChatStreamRequest(
        messages = messages,
        modelId = "gpt-5",
        provider = provider,
        tools = tools,
        maxTokens = 256,
        temperature = 0.7f,
        topP = 0.9f,
        extraBody = extraBody,
    )

    private fun bodyOf(
        messages: List<PromptMessage> = listOf(PromptMessage("user", listOf("你好"))),
        extraBody: JsonObject? = null,
        tools: List<ToolDefinition> = emptyList(),
    ): JsonObject {
        val raw = OpenAiResponsesStreamFormat.buildRequest(request(messages, extraBody, tools))
            .body!!.let { b ->
                val buf = okio.Buffer()
                b.writeTo(buf)
                buf.readUtf8()
            }
        return streamJson.parseToJsonElement(raw).jsonObject
    }

    // ---- 请求 ----

    @Test
    fun `请求打到 responses 端点并带 Bearer 鉴权`() {
        val req = OpenAiResponsesStreamFormat.buildRequest(request(emptyList()))
        assertEquals("https://api.openai.com/v1/responses", req.url.toString())
        // 密钥两端空白必须被 trim（用户粘贴常带换行，不 trim 即 401）
        assertEquals("Bearer k", req.header("Authorization"))
        assertEquals("POST", req.method)
    }

    @Test
    fun `请求体骨架 responses 专有字段`() {
        val body = bodyOf()
        assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        assertFalse(body["store"]!!.jsonPrimitive.boolean, "无状态：不落服务端副本")
        assertEquals(256, body["max_output_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals(0.7f, body["temperature"]!!.jsonPrimitive.content.toFloat())
        // 关键差异：不是 messages，是 input
        assertFalse(body.containsKey("messages"), "Responses 没有 messages 字段")
        assertTrue(body.containsKey("input"))
    }

    @Test
    fun `纯文本用户消息映射成 role + content 字符串项`() {
        val first = bodyOf()["input"]!!.jsonArray.first().jsonObject
        assertEquals("user", first["role"]!!.jsonPrimitive.content)
        assertEquals("你好", first["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun `system 消息作为 input 项保留而不是丢掉`() {
        val body = bodyOf(
            listOf(
                PromptMessage("system", listOf("你是助手")),
                PromptMessage("user", listOf("你好")),
            ),
        )
        val items = body["input"]!!.jsonArray
        assertEquals("system", items[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("user", items[1].jsonObject["role"]!!.jsonPrimitive.content)
    }

    @Test
    fun `assistant 文本与工具调用拆成消息项 + function_call 项`() {
        val body = bodyOf(
            listOf(
                PromptMessage(
                    role = "assistant",
                    texts = listOf("我先查一下"),
                    toolCalls = listOf(
                        ToolCall(id = "call_1", name = "get_weather", arguments = JsonObject(mapOf("city" to JsonPrimitive("北京")))),
                    ),
                ),
            ),
        )
        val items = body["input"]!!.jsonArray
        assertEquals(2, items.size, "一轮 assistant = 文本消息项 + 工具调用项")
        assertEquals("assistant", items[0].jsonObject["role"]!!.jsonPrimitive.content)
        val call = items[1].jsonObject
        assertEquals("function_call", call["type"]!!.jsonPrimitive.content)
        assertEquals("call_1", call["call_id"]!!.jsonPrimitive.content)
        assertEquals("get_weather", call["name"]!!.jsonPrimitive.content)
        assertEquals("{\"city\":\"北京\"}", call["arguments"]!!.jsonPrimitive.content)
    }

    @Test
    fun `工具结果映射成 function_call_output 项`() {
        val body = bodyOf(
            listOf(
                PromptMessage(role = "tool", texts = listOf("晴 25 度"), toolCallId = "call_1", toolName = "get_weather"),
            ),
        )
        val item = body["input"]!!.jsonArray.first().jsonObject
        assertEquals("function_call_output", item["type"]!!.jsonPrimitive.content)
        assertEquals("call_1", item["call_id"]!!.jsonPrimitive.content)
        assertEquals("晴 25 度", item["output"]!!.jsonPrimitive.content)
    }

    @Test
    fun `工具声明是扁平结构`() {
        val body = bodyOf(
            tools = listOf(
                ToolDefinition(
                    name = "get_weather",
                    description = "查天气",
                    inputSchema = JsonObject(mapOf("type" to JsonPrimitive("object"))),
                    source = ToolSource.LOCAL,
                ),
            ),
        )
        val tool = body["tools"]!!.jsonArray.first().jsonObject
        assertEquals("function", tool["type"]!!.jsonPrimitive.content)
        assertEquals("get_weather", tool["name"]!!.jsonPrimitive.content, "name 与 type 同级，不套 function{}")
        assertFalse(tool.containsKey("function"))
    }

    @Test
    fun `思考模板合并进 reasoning 且默认档整键摘除`() {
        val high = bodyOf(extraBody = JsonObject(mapOf(
            "reasoning" to JsonObject(mapOf("effort" to JsonPrimitive("high"))),
        )))
        assertEquals("high", high["reasoning"]!!.jsonObject["effort"]!!.jsonPrimitive.content)

        // 默认档：模板渲染成 null → 递归摘键 → 连空父对象一起消失（非推理模型收到 reasoning 会 400）
        val none = bodyOf(extraBody = JsonObject(mapOf(
            "reasoning" to JsonObject(mapOf("effort" to kotlinx.serialization.json.JsonNull)),
        )))
        assertFalse(none.containsKey("reasoning"), "空 reasoning 必须整键摘除")
    }

    // ---- 流式解析 ----

    @Test
    fun `正文增量走 output_text_delta 语义事件`() {
        val events = OpenAiResponsesStreamFormat.parseDelta(
            """{"type":"response.output_text.delta","delta":"你好","output_index":0,"content_index":0}""",
        )
        assertEquals(listOf(ChatStreamEvent.TextDelta("你好")), events)
    }

    @Test
    fun `思考摘要增量映射成 ThinkingDelta`() {
        val events = OpenAiResponsesStreamFormat.parseDelta(
            """{"type":"response.reasoning_summary_text.delta","delta":"先想一下"}""",
        )
        assertEquals(listOf(ChatStreamEvent.ThinkingDelta("先想一下")), events)
    }

    @Test
    fun `completed 即本轮结束（无 DONE 哨兵）`() {
        assertInstanceOf(
            ChatStreamEvent.Done::class.java,
            OpenAiResponsesStreamFormat.parseDelta("""{"type":"response.completed","response":{"id":"r1"}}""").single(),
        )
    }

    @Test
    fun `错误事件两种形态都转 Failed`() {
        val top = OpenAiResponsesStreamFormat.parseDelta("""{"type":"error","message":"配额不足"}""").single()
        assertEquals("配额不足", (top as ChatStreamEvent.Failed).message)

        val nested = OpenAiResponsesStreamFormat.parseDelta(
            """{"type":"response.failed","response":{"error":{"message":"服务端炸了"}}}""",
        ).single()
        assertEquals("服务端炸了", (nested as ChatStreamEvent.Failed).message)
    }

    @Test
    fun `用量字段是 input_tokens 与 output_tokens`() {
        val usage = OpenAiResponsesStreamFormat.parseUsage(
            """{"type":"response.completed","response":{"usage":{"input_tokens":12,"output_tokens":34,"input_tokens_details":{"cached_tokens":5}}}}""",
        )!!
        assertEquals(12, usage.promptTokens)
        assertEquals(34, usage.completionTokens)
        assertEquals(5, usage.cachedTokens)
    }

    @Test
    fun `工具调用按 output_index 归并 id 名与参数分片`() {
        val acc = mutableMapOf<Int, ToolCallAcc>()
        OpenAiResponsesStreamFormat.accumulateToolCalls(
            """{"type":"response.output_item.added","output_index":0,"item":{"type":"function_call","call_id":"call_9","name":"get_weather","arguments":""}}""",
            acc,
        )
        OpenAiResponsesStreamFormat.accumulateToolCalls(
            """{"type":"response.function_call_arguments.delta","output_index":0,"delta":"{\"city\":"}""",
            acc,
        )
        OpenAiResponsesStreamFormat.accumulateToolCalls(
            """{"type":"response.function_call_arguments.delta","output_index":0,"delta":"\"北京\"}"}""",
            acc,
        )
        assertEquals("call_9", acc[0]!!.id)
        assertEquals("get_weather", acc[0]!!.name)
        assertEquals("""{"city":"北京"}""", acc[0]!!.arguments.toString())
    }

    @Test
    fun `参数 done 事件给权威整串，覆盖分片累积`() {
        val acc = mutableMapOf<Int, ToolCallAcc>()
        OpenAiResponsesStreamFormat.accumulateToolCalls(
            """{"type":"response.output_item.added","output_index":0,"item":{"type":"function_call","call_id":"c","name":"f"}}""",
            acc,
        )
        OpenAiResponsesStreamFormat.accumulateToolCalls(
            """{"type":"response.function_call_arguments.delta","output_index":0,"delta":"{\"a\":"}""",
            acc,
        )
        OpenAiResponsesStreamFormat.accumulateToolCalls(
            """{"type":"response.function_call_arguments.done","output_index":0,"arguments":"{\"a\":1}"}""",
            acc,
        )
        assertEquals("""{"a":1}""", acc[0]!!.arguments.toString(), "分片丢了也不能出错，以 done 整串为准")
    }
}
