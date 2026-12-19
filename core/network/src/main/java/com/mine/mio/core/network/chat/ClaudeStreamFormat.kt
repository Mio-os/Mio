package com.mine.mio.core.network.chat

import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.DialectProfile
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PromptCacheTtl
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ThinkingDisplayMode
import com.mine.mio.core.model.ThinkingWireMode
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.network.transport.Auth
import com.mine.mio.core.network.transport.Endpoint
import com.mine.mio.core.network.util.deepMerge
import com.mine.mio.core.network.util.withoutReservedKeys
import com.mine.mio.core.network.util.jsonArrayOrNull
import com.mine.mio.core.network.util.jsonObjectOrNull
import com.mine.mio.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private val SuccessfulStopReasons = setOf("end_turn", "stop_sequence", "tool_use", "pause_turn", "compaction")

// Claude 原生格式：POST {base}{path}（默认 /messages，SSE，message_stop 结束）
internal object ClaudeStreamFormat : ChatStreamFormat {

    // Anthropic max_tokens 必填：合并链全都没给时的最后兜底（对齐 docs/specs/agent-limits.md）
    private const val FALLBACK_MAX_TOKENS = 16_384

    override fun wrapStream(
        request: ChatStreamRequest,
        executeOnce: (ChatStreamRequest) -> kotlinx.coroutines.flow.Flow<ChatStreamEvent>,
    ): kotlinx.coroutines.flow.Flow<ChatStreamEvent> =
        if (request.nativeWebSearch == NativeWebSearch.CLAUDE) continueClaudeSearch(request, executeOnce)
        else executeOnce(request)

    override fun suppressDefaultNativeBlocks(request: ChatStreamRequest): Boolean =
        request.nativeWebSearch == NativeWebSearch.CLAUDE

    override fun buildRequest(request: ChatStreamRequest): Request {
        val profile = request.effectiveProfile()
        val finalBody = buildBodyObject(request, profile)
        val extraBetas = buildList {
            request.extraHeaders.entries
                .firstOrNull { it.key.equals("anthropic-beta", ignoreCase = true) }
                ?.value?.split(',')?.forEach { add(it) }
            ClaudeBetaHeaders.of(request.extraBody)?.split(',')?.forEach { add(it) }
            finalBody["context_management"]?.jsonObjectOrNull?.get("edits")?.jsonArrayOrNull?.forEach { ed ->
                when (ed.jsonObjectOrNull?.get("type")?.jsonPrimitiveOrNull?.contentOrNull) {
                    "compact_20260112" -> add("compact-2026-01-12")
                    "compact_20260904" -> add("compact-2026-09-04")
                    "clear_tool_uses_20250919", "clear_thinking_20251015" -> add("context-management-2025-06-27")
                }
            }
        }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(",")
        return Request.Builder()
            .url(Endpoint.url(request.provider))
            .apply { Auth.headersForProfile(request.provider, profile).forEach { (k, v) -> addHeader(k, v) } }
            .apply { request.extraHeaders.forEach { (k, v) -> if (k.isNotBlank() && !k.equals("anthropic-beta", ignoreCase = true)) header(k, v) } }
            .apply { if (extraBetas.isNotEmpty()) header("anthropic-beta", extraBetas) }
            .addHeader("Content-Type", "application/json")
            .post(finalBody.toString().toRequestBody(jsonMediaType()))
            .build()
    }

    private fun buildBodyObject(request: ChatStreamRequest, profile: DialectProfile): JsonObject {
        val fallbackMax = profile.fallbackMaxTokens ?: FALLBACK_MAX_TOKENS
        val cacheCtrl = when (profile.promptCacheTtl) {
            PromptCacheTtl.Disabled -> null
            PromptCacheTtl.Ephemeral5m -> buildJsonObject { put("type", "ephemeral"); put("ttl", "5m") }
            PromptCacheTtl.Ephemeral1h -> buildJsonObject { put("type", "ephemeral"); put("ttl", "1h") }
        }
        val base = buildJsonObject {
            put("model", request.modelId)
            put("max_tokens", request.maxTokens ?: fallbackMax)
            put("stream", request.stream)
            if (cacheCtrl != null && !profile.promptCacheBlockFallback) {
                put("cache_control", cacheCtrl)
            }
            if (!profile.strictClaude202610) {
                request.temperature?.let { put("temperature", it) }
                request.topP?.let { put("top_p", it) }
            }
            val partitioned = partitionLeadingSystem(request.messages)
            if (partitioned.leadingSystem.isNotEmpty()) {
                if (profile.promptCacheBlockFallback) {
                    put("system", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", partitioned.leadingSystem)
                            if (cacheCtrl != null) put("cache_control", cacheCtrl)
                        })
                    })
                } else {
                    put("system", partitioned.leadingSystem)
                }
            }
            val search = request.nativeWebSearch == NativeWebSearch.CLAUDE
            if (request.tools.isNotEmpty() || search) {
                val toolsList = buildList {
                    if (search) add(buildJsonObject {
                        put("type", profile.claudeWebSearchVersion.wireToolType())
                        put("name", "web_search")
                        put("max_uses", 3)
                    })
                    request.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("input_schema", tool.inputSchema)
                        })
                    }
                }
                put("tools", buildJsonArray {
                    toolsList.forEachIndexed { idx, tObj ->
                        if (profile.promptCacheBlockFallback && cacheCtrl != null && idx == toolsList.lastIndex) {
                            add(JsonObject(tObj.toMutableMap().apply { put("cache_control", cacheCtrl) }))
                        } else {
                            add(tObj)
                        }
                    }
                })
                if (request.disableToolCalls) {
                    put("tool_choice", buildJsonObject { put("type", "none") })
                }
            }
            val messages = partitioned.conversation.map { it.message }
            val rawMsgs = messagesJson(if (search) messages else messages.map(::withoutSearchReplay))
            put("messages", if (profile.strictClaude202610) sanitizeStrict202610(rawMsgs) else rawMsgs)
            if (profile.enableServerCompaction) {
                put("context_management", buildJsonObject {
                    put("edits", buildJsonArray { add(buildJsonObject { put("type", "compact_20260112") }) })
                })
            }
            when (val mode = profile.thinkingWireMode) {
                ThinkingWireMode.ExplicitDisabled -> put("thinking", buildJsonObject { put("type", "disabled") })
                is ThinkingWireMode.Adaptive -> put("thinking", buildJsonObject {
                    put("type", "adaptive")
                    put("display", if (mode.display == ThinkingDisplayMode.Omitted) "omitted" else "summarized")
                })
                ThinkingWireMode.LegacyBudget -> put("thinking", buildJsonObject {
                    put("type", "enabled")
                    put("budget_tokens", profile.thinkingBudgetTokens ?: 10_240)
                })
                else -> Unit
            }
        }.deepMerge(request.extraBody?.withoutReservedKeys())
        return sanitizeThinkingParams(base, request.modelId, profile, fallbackMax)
    }

    private fun claudeGeneration(modelId: String): Pair<Int, Int>? {
        val low = modelId.lowercase()
        for (minor in 9 downTo 0) {
            if (low.contains("4-$minor") || low.contains("4.$minor")) return 4 to minor
        }
        if (low.contains("claude-5") || low.contains("opus-5") || low.contains("sonnet-5") || low.contains("haiku-5")) {
            return 5 to 0
        }
        if (low.contains("claude-3")) return 3 to 7
        return null
    }

    private fun sanitizeStrict202610(msgs: JsonArray): JsonArray = buildJsonArray {
        msgs.forEach { elem ->
            val obj = elem.jsonObjectOrNull ?: run { add(elem); return@forEach }
            val role = obj["role"]?.jsonPrimitiveOrNull?.contentOrNull.orEmpty()
            val arr = obj["content"]?.jsonArrayOrNull ?: run { add(obj); return@forEach }
            val cleaned = buildJsonArray {
                arr.forEach { blk ->
                    val bObj = blk.jsonObjectOrNull ?: run { add(blk); return@forEach }
                    if (role == "assistant" && bObj["type"]?.jsonPrimitiveOrNull?.contentOrNull == "document") {
                        val title = bObj["title"]?.jsonPrimitiveOrNull?.contentOrNull ?: "document"
                        add(buildJsonObject { put("type", "text"); put("text", "[document: $title]") })
                    } else if (role == "user" && !bObj["citations"]?.jsonArrayOrNull.isNullOrEmpty()) {
                        add(JsonObject(bObj.toMutableMap().apply { remove("citations") }))
                    } else {
                        add(bObj)
                    }
                }
            }
            add(JsonObject(obj.toMutableMap().apply { put("content", cleaned) }))
        }
    }

    // Claude 2026-10-21 严检 + <=4.5 / 4.7+ / 5+ 思考 400 矩阵 + 预算自动抬升（+4096）
    private fun sanitizeThinkingParams(
        obj: JsonObject,
        modelId: String,
        profile: DialectProfile,
        fallbackMax: Int,
    ): JsonObject {
        val mutable = obj.toMutableMap()
        if (profile.strictClaude202610) {
            mutable.remove("temperature")
            mutable.remove("top_p")
            mutable.remove("top_k")
        }
        if (profile.thinkingWireMode == ThinkingWireMode.Omit && profile.presetId != null) {
            mutable.remove("thinking")
            return JsonObject(mutable)
        }
        val gen = claudeGeneration(modelId)
        val rawThinking = mutable["thinking"]?.jsonObjectOrNull
        if (rawThinking != null) {
            val mode = rawThinking["type"]?.jsonPrimitiveOrNull?.contentOrNull?.lowercase().orEmpty()
            if (mode == "adaptive" && gen != null && (gen.first == 3 || (gen.first == 4 && gen.second <= 5))) {
                mutable["thinking"] = buildJsonObject {
                    put("type", "enabled")
                    put("budget_tokens", profile.thinkingBudgetTokens ?: 10_240)
                }
            } else if (mode == "enabled" && gen != null && ((gen.first == 4 && gen.second >= 7) || gen.first >= 5)) {
                val disp = if ((profile.thinkingWireMode as? ThinkingWireMode.Adaptive)?.display == ThinkingDisplayMode.Omitted) "omitted" else "summarized"
                mutable["thinking"] = buildJsonObject {
                    put("type", "adaptive")
                    put("display", disp)
                }
            }
        }
        val thinking = mutable["thinking"]?.jsonObjectOrNull ?: return JsonObject(mutable)
        val tType = thinking["type"]?.jsonPrimitiveOrNull?.contentOrNull?.lowercase().orEmpty()
        if (tType == "disabled") {
            mutable["output_config"]?.jsonObjectOrNull?.let { oc ->
                val ocMut = oc.toMutableMap()
                ocMut.remove("effort")
                if (ocMut.isEmpty()) mutable.remove("output_config") else mutable["output_config"] = JsonObject(ocMut)
            }
            return JsonObject(mutable)
        }
        if (tType != "enabled" && tType != "adaptive") return JsonObject(mutable)
        mutable.remove("temperature")
        mutable.remove("top_p")
        mutable.remove("top_k")
        val budget = thinking["budget_tokens"]?.jsonPrimitiveOrNull?.intOrNull
        val curMax = mutable["max_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: fallbackMax
        if (budget != null && budget >= curMax) {
            mutable["max_tokens"] = JsonPrimitive(budget + 4096)
        }
        return JsonObject(mutable)
    }

    // 归一消息 → Claude 消息数组（工具调用转 tool_use 块、连续 tool 结果合并成 tool_result 块）
    private fun messagesJson(messages: List<PromptMessage>): JsonArray = buildJsonArray {
        var i = 0
        while (i < messages.size) {
            val m = messages[i]
            when {
                m.toolCalls.isNotEmpty() -> add(buildJsonObject {
                    put("role", "assistant")
                    put("content", assistantContent(m))
                })
                m.role == "tool" -> {
                    val results = buildList {
                        while (i < messages.size && messages[i].role == "tool") { add(messages[i]); i++ }
                    }
                    // 紧随 tool 之后的 user 消息（如工具视觉通道图片回填）并入同一条 role="user"，避免连续两条 user 触发 Claude 400。
                    val trailingUsers = buildList {
                        while (i < messages.size && messages[i].role == "user") { add(messages[i]); i++ }
                    }
                    i--
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", buildJsonArray {
                            results.forEach { t ->
                                add(buildJsonObject {
                                    put("type", "tool_result")
                                    put("tool_use_id", t.toolCallId ?: "")
                                    put("content", t.texts.joinToString("\n"))
                                })
                            }
                            trailingUsers.forEach { u ->
                                u.texts.forEach { text ->
                                    add(buildJsonObject { put("type", "text"); put("text", text) })
                                }
                                encodeImages(u).forEach { img ->
                                    add(buildJsonObject {
                                        put("type", "image")
                                        put("source", buildJsonObject {
                                            put("type", "base64")
                                            put("media_type", img.mime)
                                            put("data", img.base64)
                                        })
                                    })
                                }
                            }
                        })
                    })
                }
                m.role == "user" -> {
                    val users = buildList {
                        while (i < messages.size && messages[i].role == "user" && messages[i].toolCalls.isEmpty()) {
                            add(messages[i])
                            i++
                        }
                    }
                    i--
                    if (users.size == 1) {
                        add(textMessage(users[0]))
                    } else {
                        add(buildJsonObject {
                            put("role", "user")
                            put("content", buildJsonArray {
                                users.forEach { u ->
                                    u.texts.forEach { text ->
                                        add(buildJsonObject { put("type", "text"); put("text", text) })
                                    }
                                    encodeImages(u).forEach { img ->
                                        add(buildJsonObject {
                                            put("type", "image")
                                            put("source", buildJsonObject {
                                                put("type", "base64")
                                                put("media_type", img.mime)
                                                put("data", img.base64)
                                            })
                                        })
                                    }
                                }
                            })
                        })
                    }
                }
                else -> add(textMessage(m))
            }
            i++
        }
    }

    // assistant content 数组：按 blockOrder 原样回放块序列（实现见 claudeAssistantContent）
    private fun assistantContent(m: PromptMessage): JsonArray = claudeAssistantContent(m)

    // Claude 纯文本/图片消息（单文本走字符串 content，否则 content 数组）
    private fun textMessage(m: PromptMessage): JsonObject = buildJsonObject {
        put("role", m.role)
        val images = encodeImages(m)
        val natives = m.nativeBlocks.filter { it.protocol == ProviderType.Claude }
        // 有专有块时走数组形态并按原序回放（官方不得重排）
        if (images.isEmpty() && natives.isEmpty() && m.texts.size == 1) {
            put("content", m.texts[0])
        } else {
            put("content", buildJsonArray {
                // 带块的 assistant 走原序回放；user 消息正文在前、图片在后
                if (natives.isEmpty()) {
                    m.texts.forEach { text ->
                        add(buildJsonObject { put("type", "text"); put("text", text) })
                    }
                } else {
                    addAll(assistantContent(m))
                }
                images.forEach { img ->
                    add(buildJsonObject {
                        put("type", "image")
                        put("source", buildJsonObject {
                            put("type", "base64")
                            put("media_type", img.mime)
                            put("data", img.base64)
                        })
                    })
                }
            })
        }
    }

    override val supportsPreParsedFrame: Boolean get() = true

    // 记录内容块原始顺序：content_block_start 的 index 即块位次（Claude 块序不得重排）
    override fun accumulateBlockOrder(payload: String, order: MutableMap<Int, BlockKind>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        accumulateBlockOrder(obj, order)
    }

    override fun accumulateBlockOrder(frame: JsonObject, order: MutableMap<Int, BlockKind>) {
        if (frame["type"]?.jsonPrimitiveOrNull?.contentOrNull != "content_block_start") return
        val index = frame["index"]?.jsonPrimitiveOrNull?.intOrNull ?: return
        val block = frame["content_block"]?.jsonObjectOrNull ?: return
        when (block["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
            "thinking", "redacted_thinking" -> order[index] = BlockKind.NATIVE
            "tool_use" -> order[index] = BlockKind.TOOL
            "text" -> order[index] = BlockKind.TEXT
        }
    }

    // content_block_start(tool_use 给 id/name) + content_block_delta(input_json_delta 拼 arguments)
    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        accumulateToolCalls(obj, acc)
    }

    override fun accumulateToolCalls(frame: JsonObject, acc: MutableMap<Int, ToolCallAcc>) {
        val index = frame["index"]?.jsonPrimitiveOrNull?.intOrNull ?: return
        when (frame["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
            "content_block_start" -> {
                val block = frame["content_block"]?.jsonObjectOrNull ?: return
                if (block["type"]?.jsonPrimitiveOrNull?.contentOrNull != "tool_use") return
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                block["id"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.id = it }
                block["name"]?.jsonPrimitiveOrNull?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { slot.name = it }
            }
            "content_block_delta" -> {
                val delta = frame["delta"]?.jsonObjectOrNull ?: return
                if (delta["type"]?.jsonPrimitiveOrNull?.contentOrNull != "input_json_delta") return
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                delta["partial_json"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.arguments.append(it) }
            }
        }
    }

    // Claude thinking 块三段式累积（start 起块 → thinking_delta 拼文本 → signature_delta 给签名），流尾封块回传
    override fun accumulateNativeBlocks(payload: String, acc: MutableMap<Int, NativeBlockAcc>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        accumulateNativeBlocks(obj, acc)
    }

    override fun accumulateNativeBlocks(frame: JsonObject, acc: MutableMap<Int, NativeBlockAcc>) {
        val index = frame["index"]?.jsonPrimitiveOrNull?.intOrNull ?: return
        when (frame["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
            "content_block_start" -> {
                val block = frame["content_block"]?.jsonObjectOrNull ?: return
                val type = block["type"]?.jsonPrimitiveOrNull?.contentOrNull ?: return
                if (type != "thinking" && type != "redacted_thinking") return
                val slot = acc.getOrPut(index) { NativeBlockAcc() }
                slot.type = type
                block["data"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.signature = it }
                block["thinking"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.text.append(it) }
                block["signature"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.signature = it }
            }
            "content_block_delta" -> {
                val delta = frame["delta"]?.jsonObjectOrNull ?: return
                val dt = delta["type"]?.jsonPrimitiveOrNull?.contentOrNull
                if (dt != "thinking_delta" && dt != "signature_delta") return
                val slot = acc.getOrPut(index) { NativeBlockAcc() }
                when (dt) {
                    "thinking_delta" -> delta["thinking"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.text.append(it) }
                    "signature_delta" -> delta["signature"]?.jsonPrimitiveOrNull?.contentOrNull?.let { sig ->
                        slot.signature = (slot.signature ?: "") + sig
                    }
                }
            }
        }
    }

    override fun buildNativeBlock(acc: NativeBlockAcc) = claudeNativeBlockOf(acc)

    // message_delta 先判截断/拒绝；成功原因等待 message_stop，不把 EOF 当正常收口。
    override fun parseDelta(payload: String): List<ChatStreamEvent> {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return emptyList()
        return parseDelta(obj)
    }

    override fun parseDelta(frame: JsonObject): List<ChatStreamEvent> {
        return when (frame["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
            "content_block_delta" -> {
                val delta = frame["delta"]?.jsonObjectOrNull ?: return emptyList()
                when (delta["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
                    "text_delta" -> delta["text"]?.jsonPrimitiveOrNull?.contentOrNull
                        ?.let { listOf(ChatStreamEvent.TextDelta(it)) } ?: emptyList()
                    "thinking_delta" -> delta["thinking"]?.jsonPrimitiveOrNull?.contentOrNull
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { listOf(ChatStreamEvent.ThinkingDelta(it)) } ?: emptyList()
                    else -> emptyList()
                }
            }
            "message_delta" -> {
                val reason = frame["delta"]?.jsonObjectOrNull?.get("stop_reason")?.jsonPrimitiveOrNull?.contentOrNull
                when (reason) {
                    "refusal" -> listOf(ChatStreamEvent.Failed("模型拒绝回答 (refusal)"))
                    "model_context_window_exceeded" -> listOf(ChatStreamEvent.Failed("model_context_window_exceeded"))
                    else -> listOfNotNull(streamEnd(reason, SuccessfulStopReasons) as? ChatStreamEvent.Failed)
                }
            }
            "message_stop" -> listOf(ChatStreamEvent.Done())
            "error" -> listOf(
                ChatStreamEvent.Failed(
                    frame["error"]?.jsonObjectOrNull?.get("message")?.jsonPrimitiveOrNull?.contentOrNull ?: "Claude 流式错误",
                ),
            )
            else -> emptyList()
        }
    }

    // usage 只在 message_delta 事件里携带
    override fun parseUsage(payload: String): TokenUsage? {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return null
        return parseUsage(obj)
    }

    override fun parseUsage(frame: JsonObject): TokenUsage? {
        val u = when (frame["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
            "message_start" -> frame["message"]?.jsonObjectOrNull?.get("usage")
            "message_delta" -> frame["usage"]
            else -> null
        }?.jsonObjectOrNull ?: return null
        return com.mine.mio.core.model.ReportedTokens(
            input = u["input_tokens"]?.jsonPrimitiveOrNull?.intOrNull,
            output = u["output_tokens"]?.jsonPrimitiveOrNull?.intOrNull,
            read = u["cache_read_input_tokens"]?.jsonPrimitiveOrNull?.intOrNull,
            write = u["cache_creation_input_tokens"]?.jsonPrimitiveOrNull?.intOrNull,
            exclusiveInput = true,
        ).usage()
    }
}
