package com.mine.mio.feature.chat.message

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.PartKeyMapper

// One source-compatibility rule for read checkpoints and delivered Home targets. Logical parts
// survive terminal blank-slot removal; progress decorations are not edits to readable source.
internal fun isMessageSourceContinuation(before: ChatMessage, after: ChatMessage): Boolean {
    if (before.id != after.id || before.role != after.role) return false
    if (before.parts === after.parts) return true
    val old = PartKeyMapper.map(before.parts).filterNot { it.first is PartKey.TransientBlank }
    val current = PartKeyMapper.map(after.parts).filterNot { it.first is PartKey.TransientBlank }
    var index = 0
    for ((key, part) in old) {
        while (index < current.size && current[index].first != key) index++
        val next = current.getOrNull(index++)?.second ?: return false
        if (!sourceContinues(part, next)) return false
    }
    return true
}

private fun sourceContinues(before: ChatMessagePart, after: ChatMessagePart): Boolean = when (before) {
    is ChatMessagePart.Text -> after is ChatMessagePart.Text && after.content.startsWith(before.content)
    is ChatMessagePart.Thinking -> after is ChatMessagePart.Thinking && after.content.startsWith(before.content)
    is ChatMessagePart.Tool -> after is ChatMessagePart.Tool && after.name == before.name &&
        after.arguments.startsWith(before.arguments) && after.content.startsWith(before.content)
    is ChatMessagePart.A2ui -> after is ChatMessagePart.A2ui && after.raw.startsWith(before.raw)
    is ChatMessagePart.WebSearch -> after is ChatMessagePart.WebSearch && after.report.channel == before.report.channel &&
        after.report.answer.startsWith(before.report.answer) &&
        after.report.citations.take(before.report.citations.size) == before.report.citations
    is ChatMessagePart.McpApp -> after is ChatMessagePart.McpApp && after.serverId == before.serverId &&
        after.resourceUri == before.resourceUri && after.toolName == before.toolName &&
        after.arguments.startsWith(before.arguments) && after.resultJson.startsWith(before.resultJson)
    is ChatMessagePart.Image, is ChatMessagePart.Document, is ChatMessagePart.Deliverable,
    is ChatMessagePart.Summary -> after == before
}
