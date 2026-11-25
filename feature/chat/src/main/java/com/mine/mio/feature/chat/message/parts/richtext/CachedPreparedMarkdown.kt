package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.parts.withInlineSearchCitations
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import com.mine.mio.feature.chat.message.skinnedPartsIfCached

/** Rebuilds a row only from render products already in memory. */
internal fun cachedPreparedMarkdown(session: String, message: ChatMessage, depth: Int, inputs: MarkdownDisplayInputs): PreparedMarkdown? {
    val skin = inputs.skin
    val parts = if (skin == null || skin.scripts.isEmpty()) message.parts else {
        val hit = skinnedPartsIfCached(message.role, message.parts, depth, skin.scriptsStamp, inputs.macroStamp,
            includeThinking = true)
        if (hit.missing != 0) return null
        hit.parts
    }
    val displayed = if (message.role == ChatRole.Assistant) parts.withInlineSearchCitations() else parts
    val documents = buildMap {
        for ((index, entry) in PartKeyMapper.map(message.parts).withIndex()) {
            val key = entry.first
            val part = displayed[index]
            val text = part.markdownSource()?.takeIf(String::isNotBlank) ?: continue
            val cached = ChatPresentationProjector.Shared.getCached(text, inputs.options) ?: return null
            put(key, cached.copy(id = DocumentId(session, message.id, key)))
        }
    }
    return PreparedMarkdown(message, displayed, documents, depth, inputs)
}
