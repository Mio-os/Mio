package com.mine.mio.core.network.chat

import com.mine.mio.core.model.WebCitation
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class ClaudeSearchBlocks {
    private val blocks = sortedMapOf<Int, Block>()
    var paused = false
        private set
    var used = false
        private set
    var error: String? = null
        private set

    fun accept(frame: JsonObject) {
        val index = frame.int("index")
        when (frame.string("type")) {
            "content_block_start" -> {
                val raw = frame.obj("content_block") ?: return
                if (index == null) return
                blocks[index] = Block(raw)
                when (raw.string("type")) {
                    "server_tool_use" -> if (raw.string("name") == "web_search") used = true
                    "web_search_tool_result" -> {
                        used = true
                        raw.obj("content")?.string("error_code")?.let { error = "Claude 网页搜索失败（$it）" }
                    }
                }
            }
            "content_block_delta" -> blocks[index]?.applyDelta(frame.obj("delta") ?: return)
            "content_block_stop" -> blocks[index]?.complete = true
            "message_delta" -> paused = frame.obj("delta")?.string("stop_reason") == "pause_turn"
        }
    }

    fun completed(): List<JsonObject> = blocks.values.filter { it.complete }.map { it.content() }

    fun citations(): List<WebCitation> = blocks.values.flatMap { block ->
        block.recordedCitations().mapNotNull { citation(it, quote = it.string("cited_text")) }
    }

    private class Block(private val raw: JsonObject) {
        private val text = StringBuilder(raw.string("text").orEmpty())
        private val thinking = StringBuilder(raw.string("thinking").orEmpty())
        private val input = StringBuilder()
        private var signature = raw.string("signature")
        private val citations = raw.objects("citations").toMutableList()
        var complete = false

        fun applyDelta(delta: JsonObject) {
            when (delta.string("type")) {
                "text_delta" -> delta.string("text")?.let(text::append)
                "thinking_delta" -> delta.string("thinking")?.let(thinking::append)
                "input_json_delta" -> delta.string("partial_json")?.let(input::append)
                "signature_delta" -> delta.string("signature")
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { chunk -> signature = (signature ?: "") + chunk }
                "citations_delta" -> delta.obj("citation")?.let(citations::add)
            }
        }

        fun recordedCitations(): List<JsonObject> = citations

        fun content(): JsonObject = JsonObject(raw.toMutableMap().apply {
            when (raw.string("type")) {
                "text" -> {
                    put("text", JsonPrimitive(text.toString()))
                    if (citations.isNotEmpty()) put("citations", JsonArray(citations))
                }
                "thinking" -> {
                    put("thinking", JsonPrimitive(thinking.toString()))
                    signature?.let { put("signature", JsonPrimitive(it)) }
                }
                "tool_use", "server_tool_use" -> if (input.isNotEmpty()) {
                    runCatching { streamJson.parseToJsonElement(input.toString()) }.getOrNull()?.let { put("input", it) }
                }
            }
        })
    }
}
