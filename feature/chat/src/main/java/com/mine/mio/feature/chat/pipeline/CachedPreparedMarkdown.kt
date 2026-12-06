package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.message.skinnedPartsIfCached
import com.mine.mio.feature.chat.message.transformPartsCached
import kotlinx.coroutines.withContext

/** Rebuilds a prepared message purely from render products already in memory. */
internal fun cachedPreparedMessage(message: ChatMessage, depth: Int, inputs: MarkdownDisplayInputs): PreparedMessage? {
    val skin = inputs.skin
    val parts = if (skin == null || skin.scripts.isEmpty()) message.parts else {
        val effectiveDepth = skin.canonicalDepth(depth)
        val hit = skinnedPartsIfCached(
            message.role, message.parts, effectiveDepth, skin.scriptsStamp, inputs.macroStamp,
            includeThinking = true,
        )
        if (hit.missing != 0) return null
        hit.parts
    }
    val displayed = displayedMessageParts(message.role, parts, inputs.markdown)
    val artifacts = if (!inputs.markdown) emptyMap() else buildMap {
        displayed.forEachIndexed { index, part ->
            val text = part.markdownSource()?.takeIf(String::isNotBlank) ?: return@forEachIndexed
            put(index, MarkdownParseCache.get(text, inputs.latex) ?: return null)
        }
    }
    return PreparedMessage(message, displayed, artifacts, depth, inputs)
}

/** Prepares a message without disk .mdpack persistence (e.g. plain-text mode with display regex skin). */
internal suspend fun prepareMessageWithoutDisk(
    message: ChatMessage,
    depth: Int,
    inputs: MarkdownDisplayInputs,
): PreparedMessage = withContext(com.mine.mio.core.contentui.ContentPreparationDispatcher) {
    val skin = inputs.skin
    val transformed = if (skin == null || skin.scripts.isEmpty()) null else transformPartsCached(
        message.role, message.parts, depth, skin.scripts, skin.scriptsStamp, inputs.macroStamp,
        inputs.macro, includeThinking = true,
    )
    val skinned = transformed?.parts ?: message.parts
    if (transformed != null && skin != null) {
        skin.recordSettled(message.id, message.role, skin.canonicalDepth(depth), inputs.macroStamp, message.parts, transformed.fresh)
    }
    val displayed = displayedMessageParts(message.role, skinned, inputs.markdown)
    PreparedMessage(message, displayed, emptyMap(), depth, inputs)
}
