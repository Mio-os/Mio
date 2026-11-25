package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.PartKeyMapper

/** Logical identity is assigned before display-only rewriting can blank a body. Display
 * transforms preserve the part slots; they may change text but never renumber the source. */
internal fun timelinePartKeys(messages: List<ChatMessage>): Map<String, List<PartKey>> =
    messages.associate { it.id to PartKeyMapper.map(it.parts).map { part -> part.first } }

internal fun ChatMessage.timelineParts(keys: Map<String, List<PartKey>>): List<Pair<PartKey, ChatMessagePart>> {
    val identity = keys[id] ?: return PartKeyMapper.map(parts)
    require(identity.size == parts.size) { "Display projection changed source part slots" }
    return identity.zip(parts)
}
