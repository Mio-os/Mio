package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.VideoInputFormat
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import com.mine.minechat.core.network.util.deepMerge
import com.mine.minechat.core.network.util.withoutReservedKeys
import com.mine.minechat.core.network.util.jsonArrayOrNull
import com.mine.minechat.core.network.util.jsonObjectOrNull
import com.mine.minechat.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// "finish_reason":"…"（非 null）出现即本轮语义结束；null 与正文转义字样不命中
private val FinishReasonPattern = Regex("\"finish_reason\"\\s*:\\s*\"")

// OpenAI / DeepSeek 及一切 OpenAI 兼容网关：POST {base}{path}（SSE，[DONE] 哨兵在主干处理）
internal object OpenAiStreamFormat : ChatStreamFormat {

    override fun buildRequest(request: ChatStreamRequest): Request = Request.Builder()
        .url(Endpoint.url(request.provider))
        .apply { Auth.headers(request.provider).forEach { (k, v) -> addHeader(k, v) } }
        .addHeader("Content-Type", "application/json")
        .post(body(request).toRequestBody(jsonMediaType()))
        .build()

    private fun body(request: ChatStreamRequest): String = buildJsonObject {
        put("model", request.modelId)
        put("stream", true)
        put("stream_options", buildJsonObject { put("include_usage", true) })
        request.maxTokens?.let { put("max_tokens", it) }
        request.temperature?.let { put("temperature", it) }
        request.topP?.let { put("top_p", it) }
        if (request.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                request.tools.forEach { tool ->
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("parameters", tool.inputSchema)
                        })
                    })
                }
            })
        }
        val videos = request.encodeVideos(VideoInputFormat.ChatVideoUrl)
        put("messages", buildJsonArray {
            request.messages.forEachIndexed { index, message ->
                add(buildJsonObject {
                    put("role", message.role)
                    when {
                        message.role == "tool" -> {
                            message.toolCallId?.let { put("tool_call_id", it) }
                            put("content", message.texts.joinToString("\n"))
                        }
                        message.toolCalls.isNotEmpty() -> {
                            // 同轮正文随工具调用一起回传（content 与 tool_calls 可并存）；
                            // reasoning_content = 思考回传（DeepSeek 系思考模式多轮/工具序列要求）
                            if (message.reasoning.isNotEmpty()) put("reasoning_content", message.reasoning)
                            if (message.texts.isNotEmpty()) put("content", message.texts.joinToString("\n"))
                            put("tool_calls", buildJsonArray {
                                message.toolCalls.forEach { tc ->
                                    add(buildJsonObject {
                                        put("id", tc.id)
                                        put("type", "function")
                                        put("function", buildJsonObject {
                                            put("name", tc.name)
                                            put("arguments", tc.arguments.toString())
                                        })
                                    })
                                }
                            })
                        }
                        else -> {
                            val images = encodeImages(message)
                            val clips = videos[index].orEmpty()
                            // 思考回传（DeepSeek 系思考模式多轮要求）：assistant 历史行带思考原文
                            if (message.reasoning.isNotEmpty()) put("reasoning_content", message.reasoning)
                            if (images.isEmpty() && clips.isEmpty() && message.texts.size == 1) {
                                put("content", message.texts[0])
                            } else {
                                put("content", buildJsonArray {
                                    message.texts.forEach { text ->
                                        add(buildJsonObject { put("type", "text"); put("text", text) })
                                    }
                                    clips.forEach { data ->
                                        add(buildJsonObject {
                                            put("type", "video_url")
                                            put("video_url", buildJsonObject { put("url", "data:video/mp4;base64,$data") })
                                        })
                                    }
                                    images.forEach { img ->
                                        add(buildJsonObject {
                                            put("type", "image_url")
                                            put("image_url", buildJsonObject { put("url", "data:${img.mime};base64,${img.base64}") })
                                        })
                                    }
                                })
                            }
                        }
                    }
                })
            }
        })
    }.deepMerge(request.extraBody?.withoutReservedKeys()).toString()

    // choices[0].delta.tool_calls[] 按 index 分片归并；兼容非标准网关（name 可分片/可顶层/分片可缺 index）
    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        val calls = obj["choices"]?.jsonArrayOrNull?.firstOrNull()?.jsonObjectOrNull
            ?.get("delta")?.jsonObjectOrNull?.get("tool_calls")?.jsonArrayOrNull ?: return
        calls.forEachIndexed { fallbackIndex, elem ->
            val e = elem.jsonObjectOrNull ?: return@forEachIndexed
            val index = e["index"]?.jsonPrimitiveOrNull?.intOrNull
                ?: if (calls.size == 1 && acc.size == 1) acc.keys.first() else fallbackIndex
            val slot = acc.getOrPut(index) { ToolCallAcc() }
            e["id"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.id = it }
            // name：function 包装内优先，顶层兜底；空/null 分片跳过；已有名字时追加（分片流式 name）
            val fn = e["function"]?.jsonObjectOrNull
            val name = fn?.get("name")?.jsonPrimitiveOrNull?.contentOrNull
                ?: e["name"]?.jsonPrimitiveOrNull?.contentOrNull
            if (!name.isNullOrEmpty()) {
                slot.name = if (slot.name.isNullOrEmpty()) name else slot.name + name
            }
            fn?.get("arguments")?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.arguments.append(it) }
            e["arguments"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.arguments.append(it) }
        }
    }

    // choices[0].delta → 归一事件（内容路由唯一权威源在 DeltaContentParsers）
    override fun parseDelta(payload: String): List<ChatStreamEvent> {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return emptyList()
        val delta = obj["choices"]?.jsonArrayOrNull?.firstOrNull()?.jsonObjectOrNull?.get("delta")?.jsonObjectOrNull
            ?: return emptyList()
        return openAiDeltaEvents(delta)
    }

    // usage 直接在 chunk 顶层（include_usage 开启后出现在流尾）
    override fun parseUsage(payload: String): TokenUsage? {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return null
        val u = obj["usage"]?.jsonObjectOrNull ?: return null
        return TokenUsage(
            promptTokens = u["prompt_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
            completionTokens = u["completion_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
            cachedTokens = u["prompt_tokens_details"]?.jsonObjectOrNull?.get("cached_tokens")?.jsonPrimitiveOrNull?.intOrNull ?: 0,
        )
    }

    // choices[].finish_reason 非空 = 本轮语义结束（字符串匹配，避免多一次 JSON 解析）
    override fun marksStreamEnd(payload: String): Boolean = FinishReasonPattern.containsMatchIn(payload)
}
