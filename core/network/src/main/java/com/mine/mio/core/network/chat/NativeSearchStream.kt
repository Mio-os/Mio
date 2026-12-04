package com.mine.mio.core.network.chat

import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.WebCitation
import com.mine.mio.core.network.util.jsonObjectOrNull
import com.mine.mio.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class NativeSearchStream(private val channel: NativeWebSearch) {
    private var used = false
    private var error: String? = null
    private var suggestionsHtml: String? = null
    private val citations = linkedSetOf<WebCitation>()
    private val claude = if (channel == NativeWebSearch.CLAUDE) ClaudeSearchBlocks() else null
    private val geminiParts = mutableListOf<JsonObject>()
    private var pendingGeminiText: StringBuilder? = null
    private var hasGeminiServerTool = false
    var hasSearchActivity = false
        private set
    val paused: Boolean get() = claude?.paused == true

    fun accept(payload: String) {
        val frame = runCatching { streamJson.parseToJsonElement(payload).jsonObjectOrNull }.getOrNull() ?: return
        accept(frame)
    }

    fun accept(frame: JsonObject) {
        if (frame.string("type")?.startsWith("response.web_search_call.") == true) hasSearchActivity = true
        when (channel) {
            NativeWebSearch.OPENAI -> acceptResponses(frame)
            NativeWebSearch.GEMINI -> acceptGemini(frame)
            NativeWebSearch.CLAUDE -> claude?.let {
                it.accept(frame)
                hasSearchActivity = it.used
            }
        }
    }

    fun report(): NativeSearchReport {
        claude?.let { blocks ->
            used = blocks.used
            error = blocks.error
            citations.addAll(blocks.citations())
        }
        return NativeSearchReport(
            channel, used || hasSearchActivity || citations.isNotEmpty(), citations.take(40), suggestionsHtml, error,
        )
    }

    fun nativeBlocks(): List<NativeBlock> = when (channel) {
        NativeWebSearch.CLAUDE -> claude?.completed().orEmpty().map { NativeBlock(ProviderType.Claude, it) }
        NativeWebSearch.GEMINI -> if (hasGeminiServerTool) {
            flushPendingGeminiText()
            geminiParts.map { NativeBlock(ProviderType.Google, it) }
        } else {
            emptyList()
        }
        NativeWebSearch.OPENAI -> emptyList()
    }

    private fun acceptResponses(frame: JsonObject) {
        when (frame.string("type")) {
            "response.output_item.done" -> frame.obj("item")?.let(::responsesItem)
            "response.completed", "response.incomplete" -> frame.obj("response")?.objects("output")?.forEach(::responsesItem)
        }
    }

    private fun responsesItem(item: JsonObject) {
        when (item.string("type")) {
            "web_search_call" -> {
                used = true
                if (item.string("status") == "failed") error = "OpenAI 网页搜索失败"
            }
            "message" -> item.objects("content").forEach { content ->
                val text = content.string("text").orEmpty()
                content.objects("annotations").filter { it.string("type") == "url_citation" }.forEach { cite ->
                    val start = cite.int("start_index")
                    val end = cite.int("end_index")
                    addCitation(cite, start = start, end = end, quote = text.unicodeSlice(start, end))
                }
            }
        }
    }

    private fun acceptGemini(frame: JsonObject) {
        val candidate = frame.objects("candidates").firstOrNull() ?: return
        candidate.obj("content")?.objects("parts").orEmpty().forEach { part ->
            recordGeminiPart(part)
            if (part.obj("toolCall") != null || part.obj("toolResponse") != null) {
                hasSearchActivity = true
                used = true
                hasGeminiServerTool = true
            }
        }
        val grounding = candidate.obj("groundingMetadata") ?: return
        val chunks = grounding.objects("groundingChunks")
        used = used || chunks.isNotEmpty() || (grounding["webSearchQueries"] as? JsonArray)?.isNotEmpty() == true
        grounding.obj("searchEntryPoint")?.string("renderedContent")?.takeIf { it.length <= 60_000 }?.let { suggestionsHtml = it }
        val referenced = mutableSetOf<Int>()
        grounding.objects("groundingSupports").forEach { support ->
            val segment = support.obj("segment")
            val indices = support["groundingChunkIndices"] as? JsonArray ?: return@forEach
            indices.forEach indexLoop@{ item ->
                val index = item.jsonPrimitiveOrNull?.intOrNull ?: return@indexLoop
                val web = chunks.getOrNull(index)?.obj("web") ?: return@indexLoop
                referenced += index
                addCitation(web, "uri", segment?.string("text"), segment?.int("startIndex"), segment?.int("endIndex"))
            }
        }
        chunks.forEachIndexed { index, chunk ->
            if (index !in referenced) chunk.obj("web")?.let { addCitation(it, "uri") }
        }
    }

    private fun flushPendingGeminiText() {
        val pending = pendingGeminiText ?: return
        pendingGeminiText = null
        if (pending.isNotEmpty()) {
            geminiParts += JsonObject(mapOf("text" to JsonPrimitive(pending.toString())))
        }
    }

    private fun recordGeminiPart(part: JsonObject) {
        if (isUnsignedGeminiThought(part)) return
        if (part.keys == setOf("text")) {
            val text = part.string("text").orEmpty()
            if (text.isEmpty()) return
            val sb = pendingGeminiText ?: StringBuilder().also { pendingGeminiText = it }
            sb.append(text)
            return
        }
        if (part.keys == setOf("text", "thoughtSignature")) {
            val pending = pendingGeminiText
            if (pending != null) {
                pendingGeminiText = null
                pending.append(part.string("text").orEmpty())
                geminiParts += JsonObject(mapOf(
                    "text" to JsonPrimitive(pending.toString()),
                    "thoughtSignature" to part.getValue("thoughtSignature"),
                ))
                return
            }
        }
        flushPendingGeminiText()
        geminiParts += part
    }

    private fun isUnsignedGeminiThought(part: JsonObject): Boolean {
        if (part.containsKey("thoughtSignature")) return false
        if (part.obj("toolCall") != null || part.obj("toolResponse") != null || part.obj("functionCall") != null) return false
        val thought = part["thought"]?.jsonPrimitiveOrNull ?: return false
        return thought.booleanOrNull == true || thought.contentOrNull?.isNotBlank() == true
    }

    private fun addCitation(cite: JsonObject, urlKey: String = "url", quote: String? = null, start: Int? = null, end: Int? = null) {
        if (citations.size < 40) citation(cite, urlKey, quote, start, end)?.let(citations::add)
    }
}

internal fun citation(
    cite: JsonObject,
    urlKey: String = "url",
    quote: String? = null,
    start: Int? = null,
    end: Int? = null,
): WebCitation? {
    val url = cite.string(urlKey)?.toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    return WebCitation(url.toString(), cite.string("title")?.take(250) ?: url.host, quote?.take(1_000), start, end)
}

private fun String.unicodeSlice(start: Int?, end: Int?): String? {
    if (start == null || end == null || start < 0 || start >= end || end > codePointCount(0, length)) return null
    return substring(offsetByCodePoints(0, start), offsetByCodePoints(0, end))
}


internal fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitiveOrNull?.intOrNull
internal fun JsonObject.obj(key: String): JsonObject? = this[key]?.jsonObjectOrNull
internal fun JsonObject.objects(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.mapNotNull { it.jsonObjectOrNull }.orEmpty()
