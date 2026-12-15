package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.VideoInputFormat
import com.mine.mio.core.model.nativeWebSearchAllowsTools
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

private val SuccessfulFinishReasons = setOf("STOP")

// 签名兜底占位值：Gemini 3 必带签名的 functionCall 缺真签名时顶上，避免 400
private const val SkipSignatureValidator = "skip_thought_signature_validator"

// 是否 Gemini 3/4 系（签名校验、functionCall.id 映射与搜索/工具混用仅对 3+ 生效）
private val Gemini3PlusPattern = Regex("gemini-[34]", RegexOption.IGNORE_CASE)

// Gemini 原生格式：POST {base}{path}/{model}:streamGenerateContent?alt=sse（流自然结束）
internal object GeminiStreamFormat : ChatStreamFormat {
    override val readsPastCompletion = true

    override fun buildRequest(request: ChatStreamRequest): Request = Request.Builder()
        // 模型名进路径段 + ?alt=sse 是协议开关，能力专有拼法留在能力侧
        .url("${Endpoint.baseUrl(request.provider)}${Endpoint.path(request.provider)}/${request.modelId.removePrefix("models/")}:streamGenerateContent?alt=sse")
        .apply { Auth.headers(request.provider).forEach { (k, v) -> addHeader(k, v) } }
        .apply { request.extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) header(k, v) } }
        .tag(NativeWebSearch::class.java, request.nativeWebSearch)
        .addHeader("Content-Type", "application/json")
        .post(body(request).toRequestBody(jsonMediaType()))
        .build()

    // 组装 Gemini 请求体（leading system→systemInstruction、尾部 system 就地保位、tools→functionDeclarations、采样→generationConfig）
    private fun body(request: ChatStreamRequest): String = buildJsonObject {
        val partitioned = partitionLeadingSystem(request.messages)
        if (partitioned.leadingSystem.isNotEmpty()) {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", partitioned.leadingSystem) }) })
            })
        }
        val useSearch = request.nativeWebSearch == NativeWebSearch.GEMINI
        val allowTools = !useSearch || request.provider.nativeWebSearchAllowsTools(request.modelId)
        val hasTools = allowTools && request.tools.isNotEmpty()
        if (useSearch || hasTools) {
            put("tools", buildJsonArray {
                if (useSearch) add(buildJsonObject { put("google_search", buildJsonObject {}) })
                if (hasTools) add(buildJsonObject {
                    put("functionDeclarations", buildJsonArray {
                        request.tools.forEach { tool ->
                            add(buildJsonObject {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("parameters", tool.inputSchema)
                            })
                        }
                    })
                })
            })
        }
        val includeServerSide = useSearch && hasTools
        val disableFc = request.disableToolCalls && (useSearch || hasTools)
        if (includeServerSide || disableFc) {
            put("toolConfig", buildJsonObject {
                if (includeServerSide) put("includeServerSideToolInvocations", true)
                if (disableFc) {
                    put("functionCallingConfig", buildJsonObject { put("mode", "NONE") })
                }
            })
        }
        val isGemini3Plus = Gemini3PlusPattern.containsMatchIn(request.modelId)
        val videos = request.encodeVideos(VideoInputFormat.GeminiInline)
        val conv = partitioned.conversation
        put("contents", buildJsonArray {
            var i = 0
            while (i < conv.size) {
                val entry = conv[i]
                val message = entry.message
                val googleBlocks = if (useSearch) {
                    message.nativeBlocks.filter { it.protocol == ProviderType.Google }
                } else {
                    emptyList()
                }
                when {
                    googleBlocks.isNotEmpty() -> add(buildJsonObject {
                        put("role", "model")
                        put("parts", buildJsonArray { googleBlocks.forEach { add(it.payload) } })
                    })
                    message.toolCalls.isNotEmpty() -> add(buildJsonObject {
                        put("role", "model")
                        // Gemini 3+ 强制：每 step 首个 functionCall 必带签名，缺真签名时顶占位值
                        val needsFallback = isGemini3Plus && message.toolCalls.first().thoughtSignature == null
                        put("parts", buildJsonArray {
                            // 模型同轮正文按原序回填在 FC 之前
                            message.texts.forEach { add(buildJsonObject { put("text", it) }) }
                            message.toolCalls.forEachIndexed { callIndex, tc ->
                                add(buildJsonObject {
                                    put("functionCall", buildJsonObject {
                                        if (isGemini3Plus && tc.id.isNotBlank() && tc.id != tc.name) put("id", tc.id)
                                        put("name", tc.name)
                                        put("args", tc.arguments)
                                    })
                                    // 签名须原样回到它当初所在的 part（并行时只有第一个带）
                                    when {
                                        tc.thoughtSignature != null -> put("thoughtSignature", tc.thoughtSignature)
                                        needsFallback && callIndex == 0 -> put("thoughtSignature", SkipSignatureValidator)
                                    }
                                })
                            }
                        })
                    })
                    message.role == "tool" -> {
                        val results = buildList {
                            while (i < conv.size && conv[i].message.role == "tool") {
                                add(conv[i].message)
                                i++
                            }
                        }
                        // 紧随 tool 之后的 user 消息（含视觉回填与尾部 system-reminder）并入同一条 user 轮，避免连续两条 role=user 触发 Gemini 400。
                        val trailingUsers = buildList {
                            while (i < conv.size && conv[i].message.role == "user" && conv[i].message.toolCalls.isEmpty()) {
                                add(conv[i].originalIndex to conv[i].message)
                                i++
                            }
                        }
                        i--
                        add(buildJsonObject {
                            // role 必须是 "user"（Gemini 不认 "function"）
                            put("role", "user")
                            put("parts", buildJsonArray {
                                results.forEach { t ->
                                    add(buildJsonObject {
                                        put("functionResponse", buildJsonObject {
                                            // name 必须是函数名（不能拿 toolCallId 充数）；Gemini 3+ 透传配对 id
                                            val name = t.toolName ?: ""
                                            val callId = t.toolCallId
                                            if (isGemini3Plus && !callId.isNullOrBlank() && callId != name) put("id", callId)
                                            put("name", name)
                                            put("response", buildJsonObject { put("result", t.texts.joinToString("\n")) })
                                        })
                                    })
                                }
                                trailingUsers.forEach { (idx, u) ->
                                    u.texts.forEach { text -> add(buildJsonObject { put("text", text) }) }
                                    videos[idx].orEmpty().forEach { data ->
                                        add(buildJsonObject {
                                            put("inlineData", buildJsonObject {
                                                put("mimeType", "video/mp4")
                                                put("data", data)
                                            })
                                        })
                                    }
                                    encodeImages(u).forEach { img ->
                                        add(buildJsonObject {
                                            put("inlineData", buildJsonObject {
                                                put("mimeType", img.mime)
                                                put("data", img.base64)
                                            })
                                        })
                                    }
                                }
                            })
                        })
                    }
                    message.role == "user" -> {
                        val users = buildList {
                            while (i < conv.size && conv[i].message.role == "user" && conv[i].message.toolCalls.isEmpty()) {
                                add(conv[i].originalIndex to conv[i].message)
                                i++
                            }
                        }
                        i--
                        add(buildJsonObject {
                            put("role", "user")
                            put("parts", buildJsonArray {
                                users.forEach { (idx, u) ->
                                    u.texts.forEach { text ->
                                        add(buildJsonObject { put("text", text) })
                                    }
                                    videos[idx].orEmpty().forEach { data ->
                                        add(buildJsonObject {
                                            put("inlineData", buildJsonObject {
                                                put("mimeType", "video/mp4")
                                                put("data", data)
                                            })
                                        })
                                    }
                                    encodeImages(u).forEach { img ->
                                        add(buildJsonObject {
                                            put("inlineData", buildJsonObject {
                                                put("mimeType", img.mime)
                                                put("data", img.base64)
                                            })
                                        })
                                    }
                                }
                            })
                        })
                    }
                    else -> add(buildJsonObject {
                        put("role", "model")
                        put("parts", buildJsonArray {
                            message.texts.forEach { text ->
                                add(buildJsonObject { put("text", text) })
                            }
                            videos[entry.originalIndex].orEmpty().forEach { data ->
                                add(buildJsonObject {
                                    put("inlineData", buildJsonObject {
                                        put("mimeType", "video/mp4")
                                        put("data", data)
                                    })
                                })
                            }
                            encodeImages(message).forEach { img ->
                                add(buildJsonObject {
                                    put("inlineData", buildJsonObject {
                                        put("mimeType", img.mime)
                                        put("data", img.base64)
                                    })
                                })
                            }
                        })
                    })
                }
                i++
            }
        })
        put("generationConfig", buildJsonObject {
            request.maxTokens?.let { put("maxOutputTokens", it) }
            request.temperature?.let { put("temperature", it) }
            request.topP?.let { put("topP", it) }
        })
    }.deepMerge(request.extraBody?.withoutReservedKeys()).toString()

    override val supportsPreParsedFrame: Boolean get() = true

    // 收 functionCall（无 id，用 name 关联）并同步收 thoughtSignature；签名可能在空 text 部件里，两遍扫描防错配
    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        accumulateToolCalls(obj, acc)
    }

    override fun accumulateToolCalls(frame: JsonObject, acc: MutableMap<Int, ToolCallAcc>) {
        val parts = frame["candidates"]?.jsonArrayOrNull?.firstOrNull()?.jsonObjectOrNull
            ?.get("content")?.jsonObjectOrNull?.get("parts")?.jsonArrayOrNull ?: return
        var orphanSignature: String? = null
        for (part in parts) {
            val p = part.jsonObjectOrNull ?: continue
            if (p["functionCall"]?.jsonObjectOrNull != null ||
                p["toolCall"]?.jsonObjectOrNull != null ||
                p["toolResponse"]?.jsonObjectOrNull != null
            ) continue
            p["thoughtSignature"]?.jsonPrimitiveOrNull?.contentOrNull?.let { orphanSignature = it }
        }
        var inlineSignatureSeen = false
        for (part in parts) {
            val p = part.jsonObjectOrNull ?: continue
            val fc = p["functionCall"]?.jsonObjectOrNull ?: continue
            val name = fc["name"]?.jsonPrimitiveOrNull?.contentOrNull ?: continue
            val slot = acc.getOrPut(acc.size) { ToolCallAcc() }
            slot.id = fc["id"]?.jsonPrimitiveOrNull?.contentOrNull?.takeIf { it.isNotBlank() } ?: name
            slot.name = name
            slot.arguments.append(fc["args"]?.jsonObjectOrNull?.toString() ?: "{}")
            p["thoughtSignature"]?.jsonPrimitiveOrNull?.contentOrNull?.let {
                slot.thoughtSignature = it
                inlineSignatureSeen = true
            }
        }
        if (orphanSignature != null && !inlineSignatureSeen) {
            acc.values.firstOrNull { it.name != null && it.thoughtSignature == null }
                ?.let { it.thoughtSignature = orphanSignature }
        }
    }

    // candidates[0].content.parts[] → part 级事件（thought/text 路由唯一权威源在 DeltaContentParsers）
    override fun parseDelta(payload: String): List<ChatStreamEvent> {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return emptyList()
        return parseDelta(obj)
    }

    override fun parseDelta(frame: JsonObject): List<ChatStreamEvent> {
        val blockReason = frame["promptFeedback"]?.jsonObjectOrNull?.get("blockReason")?.jsonPrimitiveOrNull?.contentOrNull
        if (blockReason != null) return listOf(ChatStreamEvent.Failed("内容被拦截：$blockReason"))
        frame["error"]?.jsonObjectOrNull?.let { error ->
            return listOf(ChatStreamEvent.Failed(error["message"]?.jsonPrimitiveOrNull?.contentOrNull ?: "生成失败"))
        }
        val candidates = frame["candidates"]?.jsonArrayOrNull ?: return emptyList()
        if (candidates.isEmpty()) return emptyList()
        val candidate = candidates.first().jsonObjectOrNull ?: return emptyList()
        val parts = candidate["content"]?.jsonObjectOrNull?.get("parts")?.jsonArrayOrNull
        val end = streamEnd(candidate["finishReason"]?.jsonPrimitiveOrNull?.contentOrNull, SuccessfulFinishReasons)
        val events = parts.orEmpty().flatMap { part -> part.jsonObjectOrNull?.let { geminiPartEvents(it) }.orEmpty() }
        return if (end == null) events else events + end
    }

    // usageMetadata 直接挂在 chunk 顶层
    override fun parseUsage(payload: String): TokenUsage? {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return null
        return parseUsage(obj)
    }

    override fun parseUsage(frame: JsonObject): TokenUsage? {
        val u = frame["usageMetadata"]?.jsonObjectOrNull ?: return null
        return com.mine.mio.core.model.ReportedTokens(
            input = u["promptTokenCount"]?.jsonPrimitiveOrNull?.intOrNull,
            output = u["candidatesTokenCount"]?.jsonPrimitiveOrNull?.intOrNull,
            read = u["cachedContentTokenCount"]?.jsonPrimitiveOrNull?.intOrNull,
        ).usage()
    }

}
