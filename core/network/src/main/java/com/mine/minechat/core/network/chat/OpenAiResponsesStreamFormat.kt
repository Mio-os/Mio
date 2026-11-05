package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import com.mine.minechat.core.network.util.deepMerge
import com.mine.minechat.core.network.util.jsonArrayOrNull
import com.mine.minechat.core.network.util.jsonObjectOrNull
import com.mine.minechat.core.network.util.jsonPrimitiveOrNull
import com.mine.minechat.core.network.util.withoutReservedKeys
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// OpenAI Responses API（POST {base}/responses，SSE，语义事件流，无 [DONE] 哨兵）。
// 无状态（store:false）：每轮全量回放历史，服务端不存副本；流内 error/response.failed 转 Failed
internal object OpenAiResponsesStreamFormat : ChatStreamFormat {

    override fun buildRequest(request: ChatStreamRequest): Request = Request.Builder()
        .url(Endpoint.url(request.provider))
        .apply { Auth.headers(request.provider).forEach { (k, v) -> addHeader(k, v) } }
        .addHeader("Content-Type", "application/json")
        .post(body(request).toRequestBody(jsonMediaType()))
        .build()

    private fun body(request: ChatStreamRequest): String = buildJsonObject {
        put("model", request.modelId)
        put("stream", true)
        // 无状态：历史由客端全量回放
        put("store", false)
        request.maxTokens?.let { put("max_output_tokens", it) }
        request.temperature?.let { put("temperature", it) }
        request.topP?.let { put("top_p", it) }
        if (request.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                request.tools.forEach { tool ->
                    add(buildJsonObject {
                        // Responses 的工具声明是扁平的（name 与 type 同级）
                        put("type", "function")
                        put("name", tool.name)
                        put("description", tool.description)
                        put("parameters", tool.inputSchema)
                    })
                }
            })
        }
        put("input", buildJsonArray { request.messages.forEach { addInputItem(this, it) } })
    }.deepMerge(request.extraBody?.withoutReservedKeys()).toString()

    // 一条扁平提示消息 → Responses input[] 的 0..N 个项（assistant + 工具调用会拆成多个项）
    private fun addInputItem(arr: JsonArrayBuilder, message: PromptMessage) {
        when (message.role) {
            // 工具结果：独立项，只用 call_id 关联
            "tool" -> arr.add(
                buildJsonObject {
                    put("type", "function_call_output")
                    put("call_id", message.toolCallId.orEmpty())
                    put("output", message.texts.joinToString("\n"))
                },
            )

            "assistant" -> {
                if (message.texts.isNotEmpty()) arr.add(textMessage("assistant", message.texts.joinToString("\n")))
                // 上轮模型发起的工具调用：每个调用是独立项，与 message 平级
                message.toolCalls.forEach { call ->
                    arr.add(
                        buildJsonObject {
                            put("type", "function_call")
                            put("call_id", call.id)
                            put("name", call.name)
                            put("arguments", call.arguments.toString())
                        },
                    )
                }
            }

            else -> {
                val images = encodeImages(message)
                if (images.isEmpty() && message.texts.size <= 1) {
                    arr.add(textMessage(message.role, message.texts.firstOrNull().orEmpty()))
                } else {
                    arr.add(
                        buildJsonObject {
                            put("role", message.role)
                            put("content", buildJsonArray {
                                message.texts.forEach { text ->
                                    add(buildJsonObject { put("type", "input_text"); put("text", text) })
                                }
                                images.forEach { image ->
                                    add(
                                        buildJsonObject {
                                            put("type", "input_image")
                                            put("image_url", "data:${image.mime};base64,${image.base64}")
                                        },
                                    )
                                }
                            })
                        },
                    )
                }
            }
        }
    }

    // 纯文本消息项（content 直接给字符串）
    private fun textMessage(role: String, text: String): JsonObject = buildJsonObject {
        put("role", role)
        put("content", text)
    }

    // 工具调用累积：output_item.added 给 id/name，arguments 分片拼参数，done 事件给权威整串；槽位用 output_index
    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        val obj = parse(payload) ?: return
        val type = obj.string("type") ?: return
        val index = obj["output_index"]?.jsonPrimitiveOrNull?.intOrNull ?: return
        when (type) {
            "response.output_item.added" -> {
                val item = obj["item"]?.jsonObjectOrNull ?: return
                if (item.string("type") != "function_call") return
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                item.string("call_id")?.let { slot.id = it }
                item.string("name")?.let { slot.name = it }
                item.string("arguments")?.takeIf { it.isNotEmpty() }?.let { slot.arguments.append(it) }
            }

            "response.output_item.done" -> {
                val item = obj["item"]?.jsonObjectOrNull ?: return
                if (item.string("type") != "function_call") return
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                item.string("call_id")?.let { slot.id = it }
                item.string("name")?.let { slot.name = it }
                // 整串权威值：覆盖分片累积
                item.string("arguments")?.takeIf { it.isNotEmpty() }?.let { slot.arguments.clear(); slot.arguments.append(it) }
            }

            "response.function_call_arguments.delta" -> {
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                obj.string("delta")?.let { slot.arguments.append(it) }
            }

            "response.function_call_arguments.done" -> {
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                obj.string("arguments")?.takeIf { it.isNotEmpty() }?.let { slot.arguments.clear(); slot.arguments.append(it) }
            }
        }
    }

    // 语义事件 → 归一增量：output_text.delta → 正文；reasoning*.delta → 思考；completed/incomplete → Done；error/failed → Failed
    override fun parseDelta(payload: String): List<ChatStreamEvent> {
        val obj = parse(payload) ?: return emptyList()
        return when (obj.string("type")) {
            "response.output_text.delta" ->
                obj.string("delta")?.takeIf { it.isNotEmpty() }?.let { listOf(ChatStreamEvent.TextDelta(it)) }.orEmpty()

            "response.reasoning_summary_text.delta", "response.reasoning_text.delta" ->
                obj.string("delta")?.takeIf { it.isNotEmpty() }?.let { listOf(ChatStreamEvent.ThinkingDelta(it)) }.orEmpty()

            // 无 [DONE] 哨兵：completed 就是本轮结束信号
            "response.completed", "response.incomplete" -> listOf(ChatStreamEvent.Done())

            "response.failed" -> listOf(ChatStreamEvent.Failed(failureMessage(obj) ?: "生成失败"))

            "error" -> listOf(ChatStreamEvent.Failed(failureMessage(obj) ?: "生成失败"))

            else -> emptyList()
        }
    }

    // response.usage（input_tokens / output_tokens / cached_tokens）
    override fun parseUsage(payload: String): TokenUsage? {
        val obj = parse(payload) ?: return null
        val usage = obj["response"]?.jsonObjectOrNull?.get("usage")?.jsonObjectOrNull
            ?: obj["usage"]?.jsonObjectOrNull
            ?: return null
        return TokenUsage(
            promptTokens = usage["input_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
            completionTokens = usage["output_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
            cachedTokens = usage["input_tokens_details"]?.jsonObjectOrNull
                ?.get("cached_tokens")?.jsonPrimitiveOrNull?.intOrNull ?: 0,
        )
    }

    // 错误两形态：顶层 message（error 事件）/ response.error.message（response.failed）
    private fun failureMessage(obj: JsonObject): String? =
        obj.string("message")
            ?: obj["response"]?.jsonObjectOrNull?.get("error")?.jsonObjectOrNull?.string("message")
            ?: obj["error"]?.jsonObjectOrNull?.string("message")

    private fun parse(payload: String) =
        runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitiveOrNull?.contentOrNull
}
