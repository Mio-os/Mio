package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.MaxTokensField
import com.mine.mio.core.model.SystemRoleMode
import com.mine.mio.core.model.ThinkingWireMode
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.VideoInputFormat
import com.mine.mio.core.network.transport.Auth
import com.mine.mio.core.network.transport.Endpoint
import com.mine.mio.core.network.util.deepMerge
import com.mine.mio.core.network.util.withoutReservedKeys
import com.mine.mio.core.network.util.jsonArrayOrNull
import com.mine.mio.core.network.util.jsonObjectOrNull
import com.mine.mio.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private val SuccessfulFinishReasons = setOf("stop", "tool_calls", "function_call")

// OpenAI / DeepSeek 及一切 OpenAI 兼容网关：POST {base}{path}（SSE，[DONE] 哨兵在主干处理）
internal object OpenAiStreamFormat : ChatStreamFormat {
    override val readsPastCompletion = true

    override fun buildRequest(request: ChatStreamRequest): Request {
        val profile = request.effectiveProfile()
        return Request.Builder()
            .url(Endpoint.url(request.provider))
            .apply { Auth.headersForProfile(request.provider, profile).forEach { (k, v) -> addHeader(k, v) } }
            .apply { request.extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) header(k, v) } }
            .addHeader("Content-Type", "application/json")
            .post(body(request).toRequestBody(jsonMediaType()))
            .build()
    }

    private fun body(request: ChatStreamRequest): String {
        val profile = request.effectiveProfile()
        val base = buildJsonObject {
            put("model", request.modelId)
            put("stream", request.stream)
            if (request.stream && profile.sendStreamOptions) {
                put("stream_options", buildJsonObject { put("include_usage", true) })
            }
            request.maxTokens?.let {
                val maxKey = if (profile.maxTokensField == MaxTokensField.MaxCompletionTokens) "max_completion_tokens" else "max_tokens"
                put(maxKey, it)
            }
            request.temperature?.let { put("temperature", it) }
            request.topP?.let { put("top_p", it) }
            profile.promptCacheKey?.trim()?.takeIf { it.isNotEmpty() }?.let { put("prompt_cache_key", it) }
            if (profile.thinkingWireMode == ThinkingWireMode.ExplicitDisabled) {
                put("reasoning_effort", "none")
            }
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
                if (request.disableToolCalls) {
                    put("tool_choice", "none")
                }
            }
            val videos = request.encodeVideos(VideoInputFormat.ChatVideoUrl)
            put("messages", buildJsonArray {
                request.messages.forEachIndexed { index, message ->
                    val wireRole = if (message.role == "system" && profile.systemRoleMode == SystemRoleMode.Developer) "developer" else message.role
                    add(buildJsonObject {
                        put("role", wireRole)
                        when {
                            message.role == "tool" -> {
                                message.toolCallId?.let { put("tool_call_id", it) }
                                put("content", message.texts.joinToString("\n"))
                            }
                            message.toolCalls.isNotEmpty() -> {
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
                                val images = imageUrls(message)
                                val clips = videos[index].orEmpty()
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
                                                put("image_url", buildJsonObject { put("url", img) })
                                            })
                                        }
                                    })
                                }
                            }
                        }
                    })
                }
            })
        }.deepMerge(request.extraBody?.withoutReservedKeys())
        val cleaned = base.toMutableMap()
        if (!request.stream) cleaned.remove("stream_options")
        if (profile.thinkingWireMode == ThinkingWireMode.Omit && profile.presetId != null) {
            cleaned.remove("reasoning_effort")
        }
        return JsonObject(cleaned).toString()
    }

    override val supportsPreParsedFrame: Boolean get() = true

    // choices[0].delta.tool_calls[] 按 index 分片归并；兼容非标准网关（name 可分片/可顶层/分片可缺 index）
    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        accumulateToolCalls(obj, acc)
    }

    override fun accumulateToolCalls(frame: JsonObject, acc: MutableMap<Int, ToolCallAcc>) {
        val calls = frame["choices"]?.jsonArrayOrNull?.firstOrNull()?.jsonObjectOrNull
            ?.get("delta")?.jsonObjectOrNull?.get("tool_calls")?.jsonArrayOrNull ?: return
        calls.forEachIndexed { fallbackIndex, elem ->
            val e = elem.jsonObjectOrNull ?: return@forEachIndexed
            val index = e["index"]?.jsonPrimitiveOrNull?.intOrNull
                ?: if (calls.size == 1 && acc.size == 1) acc.keys.first() else fallbackIndex
            val slot = acc.getOrPut(index) { ToolCallAcc() }
            e["id"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.id = it }
            val fn = e["function"]?.jsonObjectOrNull
            val name = fn?.get("name")?.jsonPrimitiveOrNull?.contentOrNull
                ?: e["name"]?.jsonPrimitiveOrNull?.contentOrNull
            if (!name.isNullOrEmpty() && slot.name != name) {
                slot.name = if (slot.name.isNullOrEmpty()) name else slot.name + name
            }
            fn?.get("arguments")?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.arguments.append(it) }
            e["arguments"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.arguments.append(it) }
        }
    }

    // choices[0].delta → 归一事件（内容路由唯一权威源在 DeltaContentParsers）
    override fun parseDelta(payload: String): List<ChatStreamEvent> {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return emptyList()
        return parseDelta(obj)
    }

    override fun parseDelta(frame: JsonObject): List<ChatStreamEvent> {
        frame["error"]?.jsonObjectOrNull?.let { error ->
            return listOf(ChatStreamEvent.Failed(error["message"]?.jsonPrimitiveOrNull?.contentOrNull ?: "生成失败"))
        }
        val choice = frame["choices"]?.jsonArrayOrNull?.firstOrNull()?.jsonObjectOrNull ?: return emptyList()
        val delta = choice["delta"]?.jsonObjectOrNull
        val end = streamEnd(choice["finish_reason"]?.jsonPrimitiveOrNull?.contentOrNull, SuccessfulFinishReasons)
        val events = delta?.let(::openAiDeltaEvents).orEmpty()
        return if (end == null) events else events + end
    }

    // usage 直接在 chunk 顶层（include_usage 开启后出现在流尾）
    override fun parseUsage(payload: String): TokenUsage? {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return null
        return parseUsage(obj)
    }

    override fun parseUsage(frame: JsonObject): TokenUsage? {
        val u = frame["usage"]?.jsonObjectOrNull ?: return null
        val reasoningTokens = u["completion_tokens_details"]?.jsonObjectOrNull
            ?.get("reasoning_tokens")?.jsonPrimitiveOrNull?.intOrNull
        return com.mine.mio.core.model.ReportedTokens(
            input = u["prompt_tokens"]?.jsonPrimitiveOrNull?.intOrNull,
            output = u["completion_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: reasoningTokens,
            read = u["prompt_tokens_details"]?.jsonObjectOrNull?.get("cached_tokens")?.jsonPrimitiveOrNull?.intOrNull,
        ).usage()
    }

}
