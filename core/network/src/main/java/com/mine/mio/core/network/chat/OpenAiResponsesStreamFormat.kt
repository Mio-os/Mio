package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.DialectProfile
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PromptCacheRetention
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ReasoningSummaryMode
import com.mine.mio.core.model.ServerStateMode
import com.mine.mio.core.model.StreamTransportKind
import com.mine.mio.core.model.SystemRoleMode
import com.mine.mio.core.model.ThinkingWireMode
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.TruncationMode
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

    private const val DEFAULT_INLINE_COMPACT_THRESHOLD = 120_000
    private const val ANCHOR_BLOCK_INDEX = Int.MAX_VALUE

    override fun buildRequest(request: ChatStreamRequest): Request {
        val profile = request.effectiveProfile()
        return Request.Builder()
            .url(Endpoint.url(request.provider))
            .apply { Auth.headersForProfile(request.provider, profile).forEach { (k, v) -> addHeader(k, v) } }
            .apply { request.extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) header(k, v) } }
            .addHeader("Content-Type", "application/json")
            .post(bodyObject(request, profile).toString().toRequestBody(jsonMediaType()))
            .build()
    }

    internal fun buildCompactRequest(
        provider: Provider,
        modelId: String,
        inputItems: List<JsonObject>,
        instructions: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Request {
        val profile = DialectProfile.resolve(provider)
        val url = "${Endpoint.baseUrl(provider).trimEnd('/')}${Endpoint.path(provider).trimEnd('/')}/compact"
        val body = buildJsonObject {
            put("model", modelId)
            put("input", buildJsonArray { inputItems.forEach(::add) })
            instructions?.trim()?.takeIf { it.isNotEmpty() }?.let { put("instructions", it) }
        }
        return Request.Builder()
            .url(url)
            .apply { Auth.headersForProfile(provider, profile).forEach { (k, v) -> addHeader(k, v) } }
            .apply { extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) header(k, v) } }
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMediaType()))
            .build()
    }

    internal fun buildWsResponseCreateFrame(request: ChatStreamRequest): JsonObject {
        val merged = bodyObject(request, request.effectiveProfile()).toMutableMap()
        merged.remove("stream")
        merged.remove("background")
        merged["type"] = JsonPrimitive("response.create")
        return JsonObject(merged)
    }

    private fun bodyObject(request: ChatStreamRequest, profile: DialectProfile): JsonObject {
        val useServerState = profile.supportsServerState && profile.serverStateMode == ServerStateMode.ChainedIfEligible
        val base = buildJsonObject {
            put("model", request.modelId)
            if (profile.transport != StreamTransportKind.WebSocket) put("stream", request.stream)
            put("store", useServerState)
            if (profile.includeEncryptedReasoning) {
                put("include", buildJsonArray { add(JsonPrimitive("reasoning.encrypted_content")) })
            }
            put("truncation", if (profile.truncationMode == TruncationMode.Auto) "auto" else "disabled")
            when (profile.promptCacheRetention) {
                PromptCacheRetention.InMemory -> put("prompt_cache_retention", "in_memory")
                PromptCacheRetention.Extended24h -> put("prompt_cache_retention", "24h")
                PromptCacheRetention.Default, PromptCacheRetention.Disabled -> Unit
            }
            profile.promptCacheKey?.trim()?.takeIf { it.isNotEmpty() }?.let { put("prompt_cache_key", it) }
            if (profile.enableServerCompaction) {
                put("context_management", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "compaction")
                        put("compact_threshold", DEFAULT_INLINE_COMPACT_THRESHOLD)
                    })
                })
            }
            if (profile.reasoningSummary != ReasoningSummaryMode.Omit &&
                profile.thinkingWireMode != ThinkingWireMode.Omit &&
                profile.thinkingWireMode != ThinkingWireMode.ExplicitDisabled
            ) {
                val summary = when (profile.reasoningSummary) {
                    ReasoningSummaryMode.Auto -> "auto"
                    ReasoningSummaryMode.Concise -> "concise"
                    ReasoningSummaryMode.Detailed -> "detailed"
                    ReasoningSummaryMode.Omit -> ""
                }
                if (summary.isNotEmpty()) put("reasoning", buildJsonObject { put("summary", summary) })
            }
            request.maxTokens?.let { put("max_output_tokens", it) }
            request.temperature?.let { put("temperature", it) }
            request.topP?.let { put("top_p", it) }
            val search = request.nativeWebSearch == NativeWebSearch.OPENAI
            if (request.tools.isNotEmpty() || search) {
                put("tools", buildJsonArray {
                    if (search) add(buildJsonObject { put("type", "web_search") })
                    request.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("type", "function")
                            put("name", tool.name)
                            put("description", tool.description)
                            put("parameters", tool.inputSchema)
                        })
                    }
                })
                if (request.disableToolCalls) put("tool_choice", "none")
            }
            val resume = request.serverStateResume?.takeIf { useServerState }
            if (resume != null) {
                val partitioned = partitionLeadingSystem(request.messages)
                if (partitioned.leadingSystem.isNotEmpty()) put("instructions", partitioned.leadingSystem)
                put("previous_response_id", resume.previousId)
                val deltaStart = request.messages.indexOfLast { it.role == "assistant" }.let { if (it >= 0) it + 1 else 0 }
                put("input", buildJsonArray {
                    request.messages.drop(deltaStart).forEach { m ->
                        if (m.role != "system" && m.role != "developer") addInputItem(this, m, profile.systemRoleMode)
                    }
                })
            } else {
                put("input", buildJsonArray {
                    request.messages.forEach { addInputItem(this, it, profile.systemRoleMode) }
                })
            }
        }.deepMerge(request.extraBody?.withoutReservedKeys())
        val cleaned = base.toMutableMap()
        if (profile.thinkingWireMode == ThinkingWireMode.Omit && profile.presetId != null) {
            cleaned.remove("reasoning")
        } else if (profile.thinkingWireMode == ThinkingWireMode.ExplicitDisabled) {
            cleaned["reasoning"] = buildJsonObject { put("effort", "none") }
        }
        return JsonObject(cleaned)
    }

    // 一条扁平提示消息 → Responses input[] 的 0..N 个项（assistant + 工具调用会拆成多个项）
    private fun addInputItem(arr: JsonArrayBuilder, message: PromptMessage, systemRoleMode: SystemRoleMode) {
        val wireRole = if (message.role == "system" && systemRoleMode == SystemRoleMode.Developer) "developer" else message.role
        when (message.role) {
            "tool" -> arr.add(
                buildJsonObject {
                    put("type", "function_call_output")
                    put("call_id", message.toolCallId.orEmpty())
                    put("output", message.texts.joinToString("\n"))
                },
            )
            "assistant" -> {
                message.nativeBlocks
                    .filter { it.protocol == ProviderType.OpenAIResponses && it.payload["kind"]?.jsonPrimitiveOrNull?.contentOrNull != "server_state_anchor" }
                    .forEach { arr.add(it.payload) }
                if (message.texts.isNotEmpty()) arr.add(textMessage("assistant", message.texts.joinToString("\n")))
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
                    arr.add(textMessage(wireRole, message.texts.firstOrNull().orEmpty()))
                } else {
                    arr.add(
                        buildJsonObject {
                            put("role", wireRole)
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
        if (frame.string("type") == "response.completed") {
            val respId = frame["response"]?.jsonObjectOrNull?.string("id")?.takeIf { it.isNotBlank() } ?: return
            val slot = acc.getOrPut(ANCHOR_BLOCK_INDEX) { NativeBlockAcc() }
            slot.type = "server_state_anchor"
            slot.signature = buildJsonObject {
                put("kind", "server_state_anchor")
                put("remoteId", respId)
            }.toString()
            return
        }
        if (frame.string("type") != "response.output_item.done") return
        val index = frame["output_index"]?.jsonPrimitiveOrNull?.intOrNull ?: return
        val item = frame["item"]?.jsonObjectOrNull ?: return
        if (item.string("type") == "compaction") {
            val slot = acc.getOrPut(index) { NativeBlockAcc() }
            slot.type = "compaction"
            slot.signature = item.toString()
            return
        }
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
        if (acc.type != "reasoning" && acc.type != "compaction" && acc.type != "server_state_anchor") return null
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
            "response.output_text.delta", "response.refusal.delta" ->
                frame.string("delta")?.takeIf { it.isNotEmpty() }?.let { listOf(ChatStreamEvent.TextDelta(it)) }.orEmpty()

            "response.completed" -> listOf(ChatStreamEvent.Done())
            "response.cancelled" -> listOf(incompleteStream("response.cancelled"))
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
        val reasoningTokens = usage["output_tokens_details"]?.jsonObjectOrNull
            ?.get("reasoning_tokens")?.jsonPrimitiveOrNull?.intOrNull
        return com.mine.mio.core.model.ReportedTokens(
            input = usage["input_tokens"]?.jsonPrimitiveOrNull?.intOrNull,
            output = usage["output_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: reasoningTokens,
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
