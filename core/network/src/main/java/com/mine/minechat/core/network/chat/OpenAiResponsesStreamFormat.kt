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

/**
 * OpenAI **Responses API**（`POST {base}/responses`，SSE）。
 *
 * ## 与 [OpenAiStreamFormat]（Chat Completions）的实质差异
 *
 * | | Chat Completions | Responses |
 * |---|---|---|
 * | 历史 | `messages[]`（role + content） | `input[]`（消息项 + 工具项平铺） |
 * | 正文增量 | `choices[0].delta.content` | 语义事件 `response.output_text.delta` |
 * | 结束 | `choices[].finish_reason` + `[DONE]` | `response.completed`（**无 `[DONE]` 哨兵**） |
 * | 工具声明 | `tools[].function{name,…}` | `tools[].{type:"function", name, …}`（扁平） |
 * | 工具调用 | `delta.tool_calls[]` | `output_item.added(type=function_call)` + `function_call_arguments.delta` |
 * | 工具结果 | `role:"tool"` + `tool_call_id` | `{type:"function_call_output", call_id, output}` |
 * | 用量 | `usage.prompt_tokens` | `response.usage.input_tokens` |
 * | 思考 | 顶层 `reasoning_effort` | 顶层 `reasoning:{effort}`（模板注入，见 ThinkingConfig） |
 *
 * ## 无状态（`store:false`）
 *
 * 我们不使用服务端的 `previous_response_id` 会话存储：每轮把完整历史全量回放，
 * 不在 OpenAI 侧留对话副本（隐私口径与「历史真相只在本地库」一致）。
 *
 * ⚠ 代价：推理模型的 reasoning item 不回传（需 `include:["reasoning.encrypted_content"]` 并把
 * `encrypted_content` 原样放回 input）。当前版本**刻意不做**——它只在「工具回环跨轮保留推理」时才需要，
 * 而本项目的工具回环是单轮内完成；没有 encrypted_content 时模型照常工作，只是丢一点上下文。
 * 将来要接：走 [com.mine.minechat.core.model.NativeBlock]（Claude thinking 同款机制）。
 *
 * ## 错误
 *
 * 流内错误两种形态：`{"type":"error", "message":…}` 与 `{"type":"response.failed","response":{"error":…}}`，
 * 都转 [ChatStreamEvent.Failed]（主干据此报错，不会静默当成功）。
 * `response.incomplete`（如 `max_output_tokens` 截断）按正常结束处理——已生成的内容有效，
 * 与 Chat Completions 的 `finish_reason:"length"` 同口径。
 */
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
        // 无状态：历史由客端全量回放，服务端不存副本（见 KDoc）
        put("store", false)
        request.maxTokens?.let { put("max_output_tokens", it) }
        request.temperature?.let { put("temperature", it) }
        request.topP?.let { put("top_p", it) }
        if (request.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                request.tools.forEach { tool ->
                    add(buildJsonObject {
                        // Responses 的工具声明是扁平的（name 与 type 同级），不像 chat/completions 套 function{}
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

    /** 一条扁平提示消息 → Responses `input[]` 的 0..N 个项（assistant + 工具调用会拆成多个项）。 */
    private fun addInputItem(arr: JsonArrayBuilder, message: PromptMessage) {
        when (message.role) {
            // 工具结果：独立项，不回传函数名（Responses 只用 call_id 关联）
            "tool" -> arr.add(
                buildJsonObject {
                    put("type", "function_call_output")
                    put("call_id", message.toolCallId.orEmpty())
                    put("output", message.texts.joinToString("\n"))
                },
            )

            "assistant" -> {
                if (message.texts.isNotEmpty()) arr.add(textMessage("assistant", message.texts.joinToString("\n")))
                // 上轮模型发起的工具调用：每个调用是**独立项**，与 message 平级（不是 message 的字段）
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

    /** 纯文本消息项（`content` 直接给字符串，省掉一层 content 数组）。 */
    private fun textMessage(role: String, text: String): JsonObject = buildJsonObject {
        put("role", role)
        put("content", text)
    }

    /**
     * 工具调用：`output_item.added` 给 id/name，`function_call_arguments.delta` 分片拼参数，
     * `output_item.done` / `function_call_arguments.done` 给**权威整串**（到达即覆盖累积分片）。
     * 用 `output_index` 作槽位——同一轮并行调用时它是协议原生位次。
     */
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
                // 整串权威值：覆盖分片累积（分片丢失/乱序时靠它兜底）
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

    /**
     * 语义事件 → 归一增量：
     * - `response.output_text.delta` → 正文
     * - `response.reasoning_summary_text.delta` / `response.reasoning_text.delta` → 思考
     * - `response.completed` / `response.incomplete` → Done（用量已由 [parseUsage] 先取）
     * - `error` / `response.failed` → Failed
     */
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

    /** `response.usage`（input_tokens / output_tokens / input_tokens_details.cached_tokens）。 */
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

    /** 错误两形态：顶层 `message`（error 事件） / `response.error.message`（response.failed）。 */
    private fun failureMessage(obj: JsonObject): String? =
        obj.string("message")
            ?: obj["response"]?.jsonObjectOrNull?.get("error")?.jsonObjectOrNull?.string("message")
            ?: obj["error"]?.jsonObjectOrNull?.string("message")

    private fun parse(payload: String) =
        runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitiveOrNull?.contentOrNull
}
