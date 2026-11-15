package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ToolCall
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Replays each completed search step, with the corresponding client results immediately after it. */
internal fun claudeSearchHistory(parts: List<ChatMessagePart>, thinkingPassback: Boolean): List<HistorySegment>? {
    val reports = parts.withIndex().filter { (_, part) ->
        part is ChatMessagePart.WebSearch && part.report.claudeReplay.isNotEmpty()
    }
    if (reports.isEmpty()) return null
    val output = mutableListOf<HistorySegment>()
    var start = 0
    for ((index, part) in reports) {
        val replay = (part as ChatMessagePart.WebSearch).report.claudeReplay
        val calls = replay.filter { it.value("type") == "tool_use" }.mapNotNull { block ->
            ToolCall(
                block.value("id") ?: return null,
                block.value("name") ?: return null,
                block["input"] as? JsonObject ?: return null,
            )
        }
        val between = parts.subList(start, index)
        val toolParts = between.filterIsInstance<ChatMessagePart.Tool>()
        if (toolParts.any { result -> calls.none { it.id == result.toolCallId } }) return null
        val results = calls.map { call -> toolParts.singleOrNull { it.toolCallId == call.id } ?: return null }
        val text = replay.filter { it.value("type") == "text" }.mapNotNull { it.value("text") }.joinToString("")
        val native = replay.filter { thinkingPassback || it.value("type") !in setOf("thinking", "redacted_thinking") }
        output += HistorySegment(
            role = "assistant",
            text = text,
            toolCalls = calls,
            nativeBlocks = native.map { NativeBlock(ProviderType.Claude, it) },
        )
        results.forEach { result ->
            output += HistorySegment(role = "tool", text = result.content, toolCallId = result.toolCallId, toolName = result.name)
        }
        start = index + 1
    }
    // A cancellation may leave an unfinished step after the last completed search.
    if (parts.drop(start).any { it is ChatMessagePart.Text || it is ChatMessagePart.Tool || it is ChatMessagePart.A2ui }) return null
    return output
}

private fun JsonObject.value(key: String): String? = (this[key] as? JsonPrimitive)?.content
