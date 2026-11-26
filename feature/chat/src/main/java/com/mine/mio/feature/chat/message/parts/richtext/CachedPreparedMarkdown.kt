package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.parts.withInlineSearchCitations
import com.mine.mio.feature.chat.message.skinnedPartsIfCached

/** Rebuilds a row only from render products already in memory. */
internal fun cachedPreparedMarkdown(message: ChatMessage, depth: Int, inputs: MarkdownDisplayInputs): PreparedMarkdown? {
    val skin = inputs.skin
    val parts = if (skin == null || skin.scripts.isEmpty()) message.parts else {
        val hit = skinnedPartsIfCached(message.role, message.parts, depth, skin.scriptsStamp, inputs.macroStamp,
            includeThinking = false)
        if (hit.missing != 0) return null
        hit.parts
    }
    val displayed = if (message.role == ChatRole.Assistant) parts.withInlineSearchCitations() else parts
    val artifacts = buildMap {
        displayed.forEachIndexed { index, part ->
            val text = part.markdownSource()?.takeIf(String::isNotBlank) ?: return@forEachIndexed
            put(index, MarkdownParseCache.get(text, inputs.latex) ?: return null)
        }
    }
    return PreparedMarkdown(message, displayed, artifacts, depth, inputs)
}
