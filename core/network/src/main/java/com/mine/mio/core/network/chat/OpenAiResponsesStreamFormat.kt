package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.network.transport.Auth
import com.mine.mio.core.network.transport.Endpoint
import com.mine.mio.core.network.util.deepMerge
import com.mine.mio.core.network.util.jsonArrayOrNull
import com.mine.mio.core.network.util.jsonObjectOrNull
import com.mine.mio.core.network.util.jsonPrimitiveOrNull
import com.mine.mio.core.network.util.withoutReservedKeys
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
        .apply { request.extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) header(k, v) } }
        .addHeader("Content-Type", "application/json")
        .post(body(request).toRequestBody(jsonMediaType()))
        .build()

    private fun body(request: ChatStreamRequest): String = buildJsonObject {
        put("model", request.modelId)
        put("stream", true)
        // 无状态：历史由客端全量回放，请求返回加密推理项供多轮/工具回环原样回传
        put("store", false)
        put("include", buildJsonArray { add(JsonPrimitive("reasoning.encrypted_content")) })
        request.maxTokens?.let { put("max_output_tokens", it) }
        request.temperature?.let { put("temperature", it) }
        request.topP?.let { put("top_p", it) }
        val search = request.nativeWebSearch == NativeWebSearch.OPENAI
        if (request.tools.isNotEmpty() || search) {
            put("tools", buildJsonArray {
                if (search) add(buildJsonObject { put("type", "web_search") })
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
            if (request.disableToolCalls) {
                put("tool_choice", "none")
            }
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
                // 无状态加密推理项原样回放（先于正文与工具调用，保持推理链连续）
                message.nativeBlocks
                    .filter { it.protocol == ProviderType.OpenAIResponses }
                    .forEach { arr.add(it.payload) }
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
                val images = imageUrls(message)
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
                                            put("image_url", image)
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

    override val supportsPreParsedFrame: Boolean get() = true

    // 工具调用累积：output_item.added 给 id/name，arguments 分片拼参数，done 事件给权威整串；槽位用 output_index
    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        val obj = parse(payload) ?: return
        accumulateToolCalls(obj, acc)
    }

    override fun accumulateToolCalls(frame: JsonObject, acc: MutableMap<Int, ToolCallAcc>) {
        val type = frame.string("type") ?: return
        val index = frame["output_index"]?.jsonPrimitiveOrNull?.intOrNull ?: return
        when (type) {
            "response.output_item.added" -> {
                val item = frame["item"]?.jsonObjectOrNull ?: return
                if (item.string("type") != "function_call") return
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                item.string("call_id")?.let { slot.id = it }
                item.string("name")?.let { slot.name = it }
                item.string("arguments")?.takeIf { it.isNotEmpty() }?.let { slot.arguments.append(it) }
            }

            "response.output_item.done" -> {
                val item = frame["item"]?.jsonObjectOrNull ?: return
                if (item.string("type") != "function_call") return
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                item.string("call_id")?.let { slot.id = it }
                item.string("name")?.let { slot.name = it }
                item.string("arguments")?.takeIf { it.isNotEmpty() }?.let { slot.arguments.clear(); slot.arguments.append(it) }
            }

            "response.function_call_arguments.delta" -> {
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                frame.string("delta")?.let { slot.arguments.append(it) }
            }

            "response.function_call_arguments.done" -> {
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                frame.string("arguments")?.takeIf { it.isNotEmpty() }?.let { slot.arguments.clear(); slot.arguments.append(it) }
            }
        }
    }

    // 无状态推理项收集：捕获 response.output_item.done 中含 encrypted_content 的 reasoning 项
    override fun accumulateNativeBlocks(payload: String, acc: MutableMap<Int, NativeBlockAcc>) {
        val obj = parse(payload) ?: return
        accumulateNativeBlocks(obj, acc)
    }

    override fun accumulateNativeBlocks(frame: JsonObject, acc: MutableMap<Int, NativeBlockAcc>) {
        if (frame.string("type") != "response.output_item.done") return
        val index = frame["output_index"]?.jsonPrimitiveOrNull?.intOrNull ?: return
        val item = frame["item"]?.jsonObjectOrNull ?: return
        if (item.string("type") != "reasoning") return
        val encrypted = item.string("encrypted_content")?.takeIf { it.isNotBlank() } ?: return
        val slot = acc.getOrPut(index) { NativeBlockAcc() }
        slot.type = "reasoning"
        slot.signature = buildJsonObject {
            put("type", "reasoning")
            item.string("id")?.let { put("id", it) }
            put("summary", item["summary"]?.jsonArrayOrNull ?: buildJsonArray {})
            put("encrypted_content", encrypted)
        }.toString()
    }

    override fun buildNativeBlock(acc: NativeBlockAcc): NativeBlock? {
        if (acc.type != "reasoning") return null
        val raw = acc.signature?.takeIf { it.isNotBlank() } ?: return null
        val payload = runCatching { streamJson.parseToJsonElement(raw).jsonObjectOrNull }.getOrNull() ?: return null
        return NativeBlock(ProviderType.OpenAIResponses, payload)
    }

    // 语义事件 → 归一增量：思考事件先走 DeltaContentParsers，其余在此分派
    override fun parseDelta(payload: String): List<ChatStreamEvent> {
        val obj = parse(payload) ?: return emptyList()
        return parseDelta(obj)
    }

    override fun parseDelta(frame: JsonObject): List<ChatStreamEvent> {
        openAiResponsesThinkingDelta(frame)?.let { return it }
        return when (frame.string("type")) {
            "response.output_text.delta" ->
                frame.string("delta")?.takeIf { it.isNotEmpty() }?.let { listOf(ChatStreamEvent.TextDelta(it)) }.orEmpty()

            "response.completed" -> listOf(ChatStreamEvent.Done())
            "response.incomplete" -> listOf(incompleteStream(
                frame["response"]?.jsonObjectOrNull?.get("incomplete_details")?.jsonObjectOrNull?.string("reason")
                    ?: "response.incomplete",
            ))

            "response.failed" -> listOf(ChatStreamEvent.Failed(failureMessage(frame) ?: "生成失败"))

            "error" -> listOf(ChatStreamEvent.Failed(failureMessage(frame) ?: "生成失败"))

            else -> emptyList()
        }
    }

    // response.usage（input_tokens / output_tokens / cached_tokens）
    override fun parseUsage(payload: String): TokenUsage? {
        val obj = parse(payload) ?: return null
        return parseUsage(obj)
    }

    override fun parseUsage(frame: JsonObject): TokenUsage? {
        val usage = frame["response"]?.jsonObjectOrNull?.get("usage")?.jsonObjectOrNull
            ?: frame["usage"]?.jsonObjectOrNull
            ?: return null
        return com.mine.mio.core.model.ReportedTokens(
            input = usage["input_tokens"]?.jsonPrimitiveOrNull?.intOrNull,
            output = usage["output_tokens"]?.jsonPrimitiveOrNull?.intOrNull,
            read = usage["input_tokens_details"]?.jsonObjectOrNull
                ?.get("cached_tokens")?.jsonPrimitiveOrNull?.intOrNull,
        ).usage()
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
