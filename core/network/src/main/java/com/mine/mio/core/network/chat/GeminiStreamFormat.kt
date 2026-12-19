package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.DialectProfile
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ProviderCatalogGenerated
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ThinkingWireMode
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.VideoInputFormat
import com.mine.mio.core.model.nativeWebSearchAllowsTools
import com.mine.mio.core.network.transport.Auth
import com.mine.mio.core.network.transport.Endpoint
import com.mine.mio.core.network.util.deepMerge
import com.mine.mio.core.network.util.withoutReservedKeys
import com.mine.mio.core.network.util.jsonArrayOrNull
import com.mine.mio.core.network.util.jsonObjectOrNull
import com.mine.mio.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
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

// 是否 Gemini 3+ 系（签名校验、functionCall.id 映射由单源目录 advisory geminiGeneration 驱动）
internal fun isGemini3PlusModel(modelId: String): Boolean =
    ProviderCatalogGenerated.lookupAdvisoryModelCapability(ProviderType.Google, modelId)
        .geminiGeneration == "3+"

// Gemini 原生格式：POST {base}{path}/{model}:streamGenerateContent?alt=sse（流自然结束）
internal object GeminiStreamFormat : ChatStreamFormat {
    override val readsPastCompletion = true

    override fun buildRequest(request: ChatStreamRequest): Request {
        val profile = request.effectiveProfile()
        return Request.Builder()
            .url("${Endpoint.baseUrl(request.provider)}${Endpoint.path(request.provider)}/${request.modelId.removePrefix("models/")}:streamGenerateContent?alt=sse")
            .apply { Auth.headersForProfile(request.provider, profile).forEach { (k, v) -> addHeader(k, v) } }
            .apply { request.extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) header(k, v) } }
            .tag(NativeWebSearch::class.java, request.nativeWebSearch)
            .addHeader("Content-Type", "application/json")
            .post(body(request, profile).toRequestBody(jsonMediaType()))
            .build()
    }

    // 组装 Gemini 请求体（leading system→systemInstruction、尾部 system 就地保位、tools→functionDeclarations、采样→generationConfig）
    private fun body(request: ChatStreamRequest, profile: DialectProfile): String {
        val isGemini3Plus = isGemini3PlusModel(request.modelId)
        val merged = buildJsonObject {
            val partitioned = partitionLeadingSystem(request.messages)
            if (partitioned.leadingSystem.isNotEmpty()) {
                put("systemInstruction", buildSystemInstruction(partitioned.leadingSystem))
            }
            val useSearch = request.nativeWebSearch == NativeWebSearch.GEMINI
            val allowTools = !useSearch || request.provider.nativeWebSearchAllowsTools(request.modelId)
            val hasTools = allowTools && request.tools.isNotEmpty()
            val useUrlCtx = profile.enableUrlContext
            val useCodeExec = profile.enableCodeExecution
            if (useSearch || hasTools || useUrlCtx || useCodeExec) {
                put("tools", buildToolsArray(useSearch, useUrlCtx, useCodeExec, hasTools, request.tools))
            }
            val includeServerSide = useSearch && hasTools
            val disableFc = request.disableToolCalls && (useSearch || hasTools)
            if (includeServerSide || disableFc) {
                put("toolConfig", buildToolConfig(includeServerSide, disableFc))
            }
            val videos = request.encodeVideos(VideoInputFormat.GeminiInline)
            put("contents", buildContentsArray(partitioned.conversation, useSearch, isGemini3Plus, videos))
            put("generationConfig", buildGenerationConfig(request))
        }.deepMerge(request.extraBody?.withoutReservedKeys())
        return enforceThinkingXor(merged, profile, isGemini3Plus).toString()
    }

    private fun enforceThinkingXor(obj: JsonObject, profile: DialectProfile, isGemini3Plus: Boolean): JsonObject {
        val genCfg = obj["generationConfig"]?.jsonObjectOrNull ?: return obj
        val genMut = genCfg.toMutableMap()
        val explicitOmit = profile.thinkingWireMode == ThinkingWireMode.Omit && profile.presetId != null
        when (profile.thinkingWireMode) {
            ThinkingWireMode.Omit -> if (explicitOmit) {
                genMut.remove("thinkingConfig")
                return JsonObject(obj.toMutableMap().apply { put("generationConfig", JsonObject(genMut)) })
            }
            ThinkingWireMode.ExplicitDisabled -> {
                genMut["thinkingConfig"] = buildJsonObject {
                    if (isGemini3Plus) put("thinkingLevel", "minimal") else put("thinkingBudget", 0)
                    put("includeThoughts", false)
                }
                return JsonObject(obj.toMutableMap().apply { put("generationConfig", JsonObject(genMut)) })
            }
            else -> Unit
        }
        val tc = genMut["thinkingConfig"]?.jsonObjectOrNull
        if (tc == null) {
            if (profile.thinkingWireMode == ThinkingWireMode.LegacyBudget && profile.thinkingBudgetTokens != null) {
                genMut["thinkingConfig"] = buildJsonObject {
                    put("thinkingBudget", profile.thinkingBudgetTokens)
                    put("includeThoughts", true)
                }
                return JsonObject(obj.toMutableMap().apply { put("generationConfig", JsonObject(genMut)) })
            }
            return obj
        }
        val tcMut = tc.toMutableMap()
        when (profile.thinkingWireMode) {
            ThinkingWireMode.LegacyBudget -> {
                tcMut.remove("thinkingLevel")
                if (!tcMut.containsKey("thinkingBudget") && profile.thinkingBudgetTokens != null) {
                    tcMut["thinkingBudget"] = kotlinx.serialization.json.JsonPrimitive(profile.thinkingBudgetTokens)
                }
            }
            ThinkingWireMode.Level -> tcMut.remove("thinkingBudget")
            else -> if (tcMut.containsKey("thinkingLevel") && tcMut.containsKey("thinkingBudget")) {
                if (isGemini3Plus) tcMut.remove("thinkingBudget") else tcMut.remove("thinkingLevel")
            }
        }
        val onlyBareIncludeThoughts =
            tcMut.size == 1 && tcMut.containsKey("includeThoughts") && profile.presetId != null
        if (tcMut.isEmpty() || onlyBareIncludeThoughts) {
            genMut.remove("thinkingConfig")
        } else {
            genMut["thinkingConfig"] = JsonObject(tcMut)
        }
        return JsonObject(obj.toMutableMap().apply { put("generationConfig", JsonObject(genMut)) })
    }

    private fun buildSystemInstruction(leadingSystem: String): JsonObject = buildJsonObject {
        put("parts", buildJsonArray { add(textPart(leadingSystem)) })
    }

    private fun buildToolsArray(
        useSearch: Boolean,
        useUrlContext: Boolean,
        useCodeExecution: Boolean,
        hasTools: Boolean,
        tools: List<ToolDefinition>,
    ): JsonArray = buildJsonArray {
        if (useSearch) add(buildJsonObject { put("google_search", buildJsonObject {}) })
        if (useUrlContext) add(buildJsonObject { put("url_context", buildJsonObject {}) })
        if (useCodeExecution) add(buildJsonObject { put("code_execution", buildJsonObject {}) })
        if (hasTools) add(buildFunctionDeclarationsEntry(tools))
    }

    private fun buildFunctionDeclarationsEntry(tools: List<ToolDefinition>): JsonObject = buildJsonObject {
        put("functionDeclarations", buildJsonArray {
            tools.forEach { add(buildFunctionDeclaration(it)) }
        })
    }

    private fun buildFunctionDeclaration(tool: ToolDefinition): JsonObject = buildJsonObject {
        put("name", tool.name)
        put("description", tool.description)
        put("parameters", tool.inputSchema)
    }

    private fun buildToolConfig(includeServerSide: Boolean, disableFc: Boolean): JsonObject = buildJsonObject {
        if (includeServerSide) put("includeServerSideToolInvocations", true)
        if (disableFc) put("functionCallingConfig", buildJsonObject { put("mode", "NONE") })
    }

    private fun buildGenerationConfig(request: ChatStreamRequest): JsonObject = buildJsonObject {
        request.maxTokens?.let { put("maxOutputTokens", it) }
        request.temperature?.let { put("temperature", it) }
        request.topP?.let { put("topP", it) }
    }

    private fun buildContentsArray(
        conv: List<IndexedPromptMessage>,
        useSearch: Boolean,
        isGemini3Plus: Boolean,
        videos: Map<Int, List<String>>,
    ): JsonArray = buildJsonArray {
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
                googleBlocks.isNotEmpty() -> {
                    add(buildNativeBlocksTurn(googleBlocks))
                    i++
                }
                message.toolCalls.isNotEmpty() -> {
                    add(buildModelToolCallsTurn(message, isGemini3Plus))
                    i++
                }
                message.role == "tool" -> {
                    val (results, nextAfterTools) = collectConsecutiveToolResults(conv, i)
                    // 紧随 tool 之后的 user 消息（含视觉回填与尾部 system-reminder）并入同一条 user 轮，避免连续两条 role=user 触发 Gemini 400。
                    val (trailingUsers, nextAfterUsers) = collectConsecutivePlainUsers(conv, nextAfterTools)
                    add(buildToolResponsesTurn(results, trailingUsers, isGemini3Plus, videos))
                    i = nextAfterUsers
                }
                message.role == "user" -> {
                    val (users, nextIdx) = collectConsecutivePlainUsers(conv, i)
                    add(buildUserTurn(users, videos))
                    i = nextIdx
                }
                else -> {
                    add(buildModelTextTurn(entry.originalIndex, message, videos))
                    i++
                }
            }
        }
    }

    private fun collectConsecutiveToolResults(
        conv: List<IndexedPromptMessage>,
        start: Int,
    ): Pair<List<PromptMessage>, Int> {
        var i = start
        val out = mutableListOf<PromptMessage>()
        while (i < conv.size && conv[i].message.role == "tool") {
            out += conv[i].message
            i++
        }
        return out to i
    }

    private fun collectConsecutivePlainUsers(
        conv: List<IndexedPromptMessage>,
        start: Int,
    ): Pair<List<Pair<Int, PromptMessage>>, Int> {
        var i = start
        val out = mutableListOf<Pair<Int, PromptMessage>>()
        while (i < conv.size && conv[i].message.role == "user" && conv[i].message.toolCalls.isEmpty()) {
            out += conv[i].originalIndex to conv[i].message
            i++
        }
        return out to i
    }

    private fun buildNativeBlocksTurn(blocks: List<NativeBlock>): JsonObject = buildJsonObject {
        put("role", "model")
        put("parts", buildJsonArray { blocks.forEach { add(it.payload) } })
    }

    private fun buildModelToolCallsTurn(message: PromptMessage, isGemini3Plus: Boolean): JsonObject {
        // Gemini 3+ 强制：每 step 首个 functionCall 必带签名，缺真签名时顶占位值
        val needsFallback = isGemini3Plus && message.toolCalls.first().thoughtSignature == null
        val parts = buildJsonArray {
            // 模型同轮正文按原序回填在 FC 之前
            message.texts.forEach { add(textPart(it)) }
            message.toolCalls.forEachIndexed { callIndex, tc ->
                val signature = tc.thoughtSignature ?: SkipSignatureValidator.takeIf { needsFallback && callIndex == 0 }
                add(buildFunctionCallPart(tc, isGemini3Plus, signature))
            }
        }
        return buildJsonObject {
            put("role", "model")
            put("parts", parts)
        }
    }

    private fun buildFunctionCallPart(
        tc: ToolCall,
        isGemini3Plus: Boolean,
        thoughtSignature: String?,
    ): JsonObject = buildJsonObject {
        put("functionCall", buildJsonObject {
            if (isGemini3Plus && tc.id.isNotBlank() && tc.id != tc.name) put("id", tc.id)
            put("name", tc.name)
            put("args", tc.arguments)
        })
        // 签名须原样回到它当初所在的 part（并行时只有第一个带）
        thoughtSignature?.let { put("thoughtSignature", it) }
    }

    private fun buildToolResponsesTurn(
        results: List<PromptMessage>,
        trailingUsers: List<Pair<Int, PromptMessage>>,
        isGemini3Plus: Boolean,
        videos: Map<Int, List<String>>,
    ): JsonObject = buildJsonObject {
        // role 必须是 "user"（Gemini 不认 "function"）
        put("role", "user")
        put("parts", buildJsonArray {
            results.forEach { add(buildFunctionResponsePart(it, isGemini3Plus)) }
            trailingUsers.forEach { (idx, u) -> appendMediaParts(this, idx, u, videos) }
        })
    }

    private fun buildFunctionResponsePart(message: PromptMessage, isGemini3Plus: Boolean): JsonObject = buildJsonObject {
        put("functionResponse", buildJsonObject {
            // name 必须是函数名（不能拿 toolCallId 充数）；Gemini 3+ 透传配对 id
            val name = message.toolName ?: ""
            val callId = message.toolCallId
            if (isGemini3Plus && !callId.isNullOrBlank() && callId != name) put("id", callId)
            put("name", name)
            put("response", buildJsonObject { put("result", message.texts.joinToString("\n")) })
        })
    }

    private fun buildUserTurn(
        users: List<Pair<Int, PromptMessage>>,
        videos: Map<Int, List<String>>,
    ): JsonObject = buildJsonObject {
        put("role", "user")
        put("parts", buildJsonArray {
            users.forEach { (idx, u) -> appendMediaParts(this, idx, u, videos) }
        })
    }

    private fun buildModelTextTurn(
        originalIndex: Int,
        message: PromptMessage,
        videos: Map<Int, List<String>>,
    ): JsonObject = buildJsonObject {
        put("role", "model")
        put("parts", buildJsonArray { appendMediaParts(this, originalIndex, message, videos) })
    }

    private fun appendMediaParts(
        builder: JsonArrayBuilder,
        originalIndex: Int,
        message: PromptMessage,
        videos: Map<Int, List<String>>,
    ) {
        message.texts.forEach { builder.add(textPart(it)) }
        videos[originalIndex].orEmpty().forEach { data -> builder.add(inlineDataPart("video/mp4", data)) }
        encodeImages(message).forEach { img -> builder.add(inlineDataPart(img.mime, img.base64)) }
    }

    private fun textPart(text: String): JsonObject = buildJsonObject { put("text", text) }

    private fun inlineDataPart(mimeType: String, data: String): JsonObject = buildJsonObject {
        put("inlineData", buildJsonObject {
            put("mimeType", mimeType)
            put("data", data)
        })
    }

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
        val candidates = u["candidatesTokenCount"]?.jsonPrimitiveOrNull?.intOrNull
        val thoughts = u["thoughtsTokenCount"]?.jsonPrimitiveOrNull?.intOrNull
        val output = when {
            candidates != null && thoughts != null ->
                (candidates.toLong() + thoughts.toLong()).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
            candidates != null -> candidates
            thoughts != null -> thoughts
            else -> null
        }
        return com.mine.mio.core.model.ReportedTokens(
            input = u["promptTokenCount"]?.jsonPrimitiveOrNull?.intOrNull,
            output = output,
            read = u["cachedContentTokenCount"]?.jsonPrimitiveOrNull?.intOrNull,
        ).usage()
    }

}
