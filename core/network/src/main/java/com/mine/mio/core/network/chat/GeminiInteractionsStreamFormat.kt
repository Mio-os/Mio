package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.DialectProfile
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ReportedTokens
import com.mine.mio.core.model.ServerStateMode
import com.mine.mio.core.model.StreamTransportKind
import com.mine.mio.core.model.SystemRoleMode
import com.mine.mio.core.model.ThinkingSummariesMode
import com.mine.mio.core.model.ThinkingWireMode
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolDefinition
import java.net.URLEncoder
import com.mine.mio.core.network.transport.Auth
import com.mine.mio.core.network.transport.Endpoint
import com.mine.mio.core.network.util.deepMerge
import com.mine.mio.core.network.util.jsonObjectOrNull
import com.mine.mio.core.network.util.jsonPrimitiveOrNull
import com.mine.mio.core.network.util.withoutReservedKeys
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// Gemini Interactions GA 基线适配器：POST {baseUrl}/interactions（x-goog-api-key + SSE event:/id: 透传）。
// 仅解析 GA steps / step.* / interaction.created / interaction.completed；完整续传与取消在 Wave 5 落地。
internal object GeminiInteractionsStreamFormat : ChatStreamFormat {

    private const val ANCHOR_BLOCK_INDEX = Int.MAX_VALUE

    override val supportsPreParsedFrame: Boolean get() = true

    override fun buildRequest(request: ChatStreamRequest): Request {
        val profile = request.effectiveProfile()
        return Request.Builder()
            .url(Endpoint.url(request.provider))
            .apply { Auth.headersForProfile(request.provider, profile).forEach { (k, v) -> addHeader(k, v) } }
            .apply { request.extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) header(k, v) } }
            .tag(NativeWebSearch::class.java, request.nativeWebSearch)
            .addHeader("Accept", "text/event-stream")
            .addHeader("Content-Type", "application/json")
            .post(body(request, profile).toRequestBody(jsonMediaType()))
            .build()
    }

    internal fun buildResumeStreamRequest(
        provider: Provider,
        profile: DialectProfile,
        interactionId: String,
        lastEventId: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Request {
        val base = Endpoint.url(provider).trimEnd('/')
        val idEnc = URLEncoder.encode(interactionId.trim(), "UTF-8")
        val evEnc = URLEncoder.encode(lastEventId.trim(), "UTF-8")
        val url = if (evEnc.isEmpty()) "$base/$idEnc?stream=true" else "$base/$idEnc?stream=true&last_event_id=$evEnc"
        return Request.Builder()
            .url(url)
            .apply { Auth.headersForProfile(provider, profile).forEach { (k, v) -> addHeader(k, v) } }
            .apply { extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) header(k, v) } }
            .addHeader("Accept", "text/event-stream")
            .get()
            .build()
    }

    internal fun buildCancelRequest(
        provider: Provider,
        profile: DialectProfile,
        interactionId: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Request {
        val base = Endpoint.url(provider).trimEnd('/')
        val idEnc = URLEncoder.encode(interactionId.trim(), "UTF-8")
        return Request.Builder()
            .url("$base/$idEnc/cancel")
            .apply { Auth.headersForProfile(provider, profile).forEach { (k, v) -> addHeader(k, v) } }
            .apply { extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) header(k, v) } }
            .addHeader("Content-Type", "application/json")
            .post("{}".toRequestBody(jsonMediaType()))
            .build()
    }

    private fun body(request: ChatStreamRequest, profile: DialectProfile): String {
        val partitioned = partitionLeadingSystem(request.messages)
        val useSearch = request.nativeWebSearch == NativeWebSearch.GEMINI
        val useServerState = profile.supportsServerState && profile.serverStateMode == ServerStateMode.ChainedIfEligible
        val resume = request.serverStateResume?.takeIf { useServerState }
        val convSlice = if (resume != null) {
            val deltaStart = partitioned.conversation.indexOfLast { it.message.role == "assistant" }
                .let { if (it >= 0) it + 1 else 0 }
            partitioned.conversation.drop(deltaStart)
        } else {
            partitioned.conversation
        }
        return buildJsonObject {
            put("model", request.modelId.removePrefix("models/"))
            if (profile.transport != StreamTransportKind.WebSocket) put("stream", request.stream)
            put("store", useServerState)
            if (resume != null) put("previous_interaction_id", resume.previousId)
            if (partitioned.leadingSystem.isNotEmpty()) {
                val sysKey = if (profile.systemRoleMode == SystemRoleMode.SystemInstruction) "system_instruction" else "system_input"
                put(sysKey, partitioned.leadingSystem)
            }
            put("input", buildInputArray(convSlice))
            val useUrlCtx = profile.enableUrlContext
            val useCodeExec = profile.enableCodeExecution
            if (useSearch || useUrlCtx || useCodeExec || request.tools.isNotEmpty()) {
                put("tools", buildToolsArray(useSearch, useUrlCtx, useCodeExec, request.tools))
            }
            val genCfg = buildJsonObject {
                request.maxTokens?.let { put("max_output_tokens", it) }
                request.temperature?.let { put("temperature", it) }
                request.topP?.let { put("top_p", it) }
                if (profile.thinkingWireMode != ThinkingWireMode.Omit && profile.thinkingWireMode != ThinkingWireMode.ExplicitDisabled) {
                    put("thinking_summaries", if (profile.thinkingSummaries == ThinkingSummariesMode.Auto) "auto" else "none")
                } else if (profile.thinkingWireMode == ThinkingWireMode.ExplicitDisabled) {
                    put("thinking_level", "minimal")
                    put("thinking_summaries", "none")
                }
            }
            if (genCfg.isNotEmpty()) put("generation_config", genCfg)
        }.deepMerge(request.extraBody?.withoutReservedKeys()).toString()
    }

    private fun buildToolsArray(
        useSearch: Boolean,
        useUrlContext: Boolean,
        useCodeExecution: Boolean,
        tools: List<ToolDefinition>,
    ): JsonArray = buildJsonArray {
        if (useSearch) add(buildJsonObject { put("type", "google_search") })
        if (useUrlContext) add(buildJsonObject { put("type", "url_context") })
        if (useCodeExecution) add(buildJsonObject { put("type", "code_execution") })
        tools.forEach { tool ->
            add(buildJsonObject {
                put("type", "function"); put("name", tool.name)
                put("description", tool.description); put("parameters", tool.inputSchema)
            })
        }
    }

    private fun buildInputArray(conv: List<IndexedPromptMessage>): JsonArray = buildJsonArray {
        conv.forEach { entry ->
            val m = entry.message
            val content = buildContentParts(m)
            if (content.isNotEmpty()) {
                add(buildJsonObject {
                    put("role", if (m.role == "assistant") "model" else "user")
                    put("content", content)
                })
            }
        }
    }

    private fun buildContentParts(message: PromptMessage): JsonArray = buildJsonArray {
        if (message.role == "tool") {
            add(buildJsonObject {
                put("type", "function_result"); put("call_id", message.toolCallId.orEmpty())
                put("name", message.toolName.orEmpty()); put("result", message.texts.joinToString("\n"))
            })
            return@buildJsonArray
        }
        message.texts.forEach { add(buildJsonObject { put("type", "text"); put("text", it) }) }
        encodeImages(message).forEach { img ->
            add(buildJsonObject { put("type", "image"); put("mime_type", img.mime); put("data", img.base64) })
        }
        message.toolCalls.forEach { tc ->
            add(buildJsonObject {
                put("type", "function_call"); put("id", tc.id); put("name", tc.name); put("arguments", tc.arguments)
                tc.thoughtSignature?.takeIf { it.isNotBlank() }?.let { put("thought_signature", it) }
            })
        }
    }

    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        parseObject(payload)?.let { accumulateToolCalls(it, acc) }
    }

    override fun accumulateToolCalls(frame: JsonObject, acc: MutableMap<Int, ToolCallAcc>) {
        val item = frame.obj("delta") ?: frame.obj("step")
        if (item != null && item.string("type") == "function_call") {
            val slot = acc.getOrPut(frame.int("index") ?: frame.int("step_index") ?: acc.size) { ToolCallAcc() }
            (item.string("id") ?: item.string("call_id"))?.takeIf { it.isNotBlank() }?.let { slot.id = it }
            item.string("name")?.takeIf { it.isNotBlank() }?.let { slot.name = it }
            (item.string("thought_signature") ?: item.string("signature"))?.takeIf { it.isNotBlank() }?.let { slot.thoughtSignature = it }
            applyToolArguments(item, slot)
            return
        }
        val steps = frame.obj("interaction")?.objects("steps").orEmpty().ifEmpty { frame.objects("steps") }
        steps.filter { it.string("type") == "function_call" }.forEach { step ->
            val name = step.string("name")?.takeIf { it.isNotBlank() } ?: return@forEach
            val id = (step.string("id") ?: step.string("call_id"))?.takeIf { it.isNotBlank() }
            if (id != null && acc.values.any { it.id == id }) return@forEach
            val slot = acc.getOrPut(acc.size) { ToolCallAcc() }
            slot.id = id ?: name; slot.name = name
            applyToolArguments(step, slot)
        }
    }

    private fun applyToolArguments(item: JsonObject, slot: ToolCallAcc) {
        val argsObj = item["arguments"]?.jsonObjectOrNull
        if (argsObj != null) {
            slot.arguments.clear(); slot.arguments.append(argsObj.toString()); return
        }
        val argsText = item["arguments_delta"]?.jsonPrimitiveOrNull?.contentOrNull
            ?: item["arguments"]?.jsonPrimitiveOrNull?.contentOrNull
        if (!argsText.isNullOrEmpty()) slot.arguments.append(argsText)
    }

    override fun accumulateNativeBlocks(payload: String, acc: MutableMap<Int, NativeBlockAcc>) {
        parseObject(payload)?.let { accumulateNativeBlocks(it, acc) }
    }

    override fun accumulateNativeBlocks(frame: JsonObject, acc: MutableMap<Int, NativeBlockAcc>) {
        val interactionId = (frame.obj("interaction")?.string("id") ?: frame.string("interaction_id"))
            ?.takeIf { it.isNotBlank() }
        if (interactionId != null) {
            val slot = acc.getOrPut(ANCHOR_BLOCK_INDEX) { NativeBlockAcc() }
            slot.type = "server_state_anchor"
            slot.signature = buildJsonObject {
                put("kind", "server_state_anchor")
                put("remoteId", interactionId)
            }.toString()
        }
    }

    override fun buildNativeBlock(acc: NativeBlockAcc): NativeBlock? {
        if (acc.type != "server_state_anchor") return null
        val raw = acc.signature?.takeIf { it.isNotBlank() } ?: return null
        val payload = parseObject(raw) ?: return null
        return NativeBlock(ProviderType.GeminiInteractions, payload)
    }

    override fun parseDelta(payload: String): List<ChatStreamEvent> =
        parseObject(payload)?.let { parseSseFrame(null, null, it) }.orEmpty()

    override fun parseDelta(frame: JsonObject): List<ChatStreamEvent> = parseSseFrame(null, null, frame)

    override fun parseSseFrame(eventType: String?, eventId: String?, payload: String): List<ChatStreamEvent> =
        parseObject(payload)?.let { parseSseFrame(eventType, eventId, it) }.orEmpty()

    override fun parseSseFrame(eventType: String?, eventId: String?, frame: JsonObject): List<ChatStreamEvent> {
        val kind = eventType?.trim()?.takeIf { it.isNotEmpty() && it != "message" }
            ?: frame.string("event_type")?.trim()?.takeIf { it.isNotEmpty() }
            ?: frame.string("type")?.trim()?.takeIf { it.isNotEmpty() }
        return when (kind) {
            "interaction.created", "interaction.start", "interaction.status_update" ->
                parseStatusEvents(frame, terminal = false)
            "step.start", "step.stop" -> emptyList()
            "step.delta" -> (frame.obj("delta") ?: frame.obj("step"))?.let(::stepPartEvents).orEmpty()
            "interaction.completed", "interaction.complete" -> parseStatusEvents(frame, terminal = true)
            "interaction.cancelled" -> listOf(ChatStreamEvent.Failed("生成已取消"))
            "interaction.incomplete" -> listOf(
                incompleteStream(
                    frame.obj("interaction")?.string("incomplete_reason")
                        ?: frame.string("incomplete_reason")
                        ?: "incomplete",
                ),
            )
            "interaction.failed", "error" ->
                listOf(ChatStreamEvent.Failed(extractErrorMessage(frame) ?: "Gemini Interactions 流式错误"))
            null -> if (frame.obj("error") != null) {
                listOf(ChatStreamEvent.Failed(extractErrorMessage(frame) ?: "Gemini Interactions 流式错误"))
            } else {
                frame.objects("steps").flatMap(::stepPartEvents)
            }
            else -> emptyList()
        }
    }

    private fun parseStatusEvents(frame: JsonObject, terminal: Boolean): List<ChatStreamEvent> {
        val interaction = frame.obj("interaction")
        return when (val status = interaction?.string("status") ?: frame.string("status")) {
            "failed" -> listOf(ChatStreamEvent.Failed(extractErrorMessage(frame) ?: "Gemini Interactions 生成失败"))
            "cancelled" -> listOf(ChatStreamEvent.Failed("生成已取消"))
            "incomplete" -> listOf(incompleteStream(interaction?.string("incomplete_reason") ?: status))
            else -> if (terminal) listOf(ChatStreamEvent.Done()) else emptyList()
        }
    }

    private fun stepPartEvents(part: JsonObject): List<ChatStreamEvent> = when (part.string("type")) {
        "text", null -> part.string("text")?.takeIf { it.isNotEmpty() }
            ?.let { listOf(ChatStreamEvent.TextDelta(it)) }.orEmpty()
        "thought", "thought_summary" -> (part.string("text") ?: part.string("thought") ?: part.string("summary"))
            ?.takeIf { it.isNotEmpty() }
            ?.let { listOf(ChatStreamEvent.ThinkingDelta(it)) }.orEmpty()
        else -> emptyList()
    }

    override fun parseUsage(payload: String): TokenUsage? = parseObject(payload)?.let(::parseUsage)

    override fun parseUsage(frame: JsonObject): TokenUsage? {
        val u = frame.obj("interaction")?.obj("usage") ?: frame.obj("usage") ?: return null
        val input = u.int("total_input_tokens") ?: u.int("input_tokens")
        val totalOut = u.int("total_output_tokens")
        val rawOut = u.int("output_tokens")
        val thoughts = u.int("total_thought_tokens") ?: u.int("thought_tokens")
        val output = when {
            totalOut != null -> totalOut
            rawOut != null && thoughts != null ->
                (rawOut.toLong() + thoughts.toLong()).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
            rawOut != null -> rawOut
            else -> thoughts
        }
        return ReportedTokens(input = input, output = output, read = u.int("total_cached_tokens") ?: u.int("cached_tokens")).usage()
    }

    private fun extractErrorMessage(frame: JsonObject): String? =
        frame.obj("error")?.string("message")
            ?: frame.obj("interaction")?.obj("error")?.string("message")
            ?: frame.string("message")

    private fun parseObject(payload: String): JsonObject? =
        runCatching { streamJson.parseToJsonElement(payload).jsonObjectOrNull }.getOrNull()
}
