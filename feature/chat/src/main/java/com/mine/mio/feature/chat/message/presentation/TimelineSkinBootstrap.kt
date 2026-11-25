package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.component.HomeChatWindow
import com.mine.mio.feature.chat.message.isMessageSourceContinuation
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.skinnedPartsIfCached

// Seed the same skin commit slot from existing products, never synchronous regex
// work or a second cache. A Home snapshot is usable only inside its own source and
// render identity; exact L2 hits keep the normal cache's complete key checks.
internal fun bootstrapTimelineSkin(
    window: HomeChatWindow.Window?, sessionId: String, messages: List<ChatMessage>,
    baseline: List<ChatMessage>, newerCount: Int, inputs: MarkdownDisplayInputs,
): TimelineSkinSnapshot? {
    val skin = inputs.skin?.takeIf { it.scripts.isNotEmpty() } ?: return null
    val home = window?.takeIf { it.session == sessionId && it.display.sameRenderKey(inputs) }
    val depths = messages.mapIndexed { index, message -> message.id to messages.lastIndex - index + newerCount }.toMap()
    fun exact(source: List<ChatMessage>): List<ChatMessage>? {
        return source.mapIndexed { index, message ->
            val depth = depths[message.id] ?: (source.lastIndex - index + newerCount)
            val prepared = home?.page?.bodies?.get(message.id)?.takeIf { it.matches(message, depth, inputs) }
            val parts = prepared?.parts ?: skinnedPartsIfCached(message.role, message.parts, depth,
                skin.scriptsStamp, inputs.macroStamp, includeThinking = true).takeIf { it.missing == 0 }?.parts ?: return null
            message.copy(parts = parts)
        }
    }
    val current = messages.associateBy { it.id }
    val snapshot = home?.presentation?.takeIf { snapshot ->
        snapshot.rawSources.all { before -> current[before.id]?.let { isMessageSourceContinuation(before, it) } == true } &&
            snapshot.timeline.messages.all { face -> snapshot.rawSources.any { it.id == face.id } }
    }
    val raw = snapshot?.rawSources.orEmpty().associateBy { it.id }
    val faces = snapshot?.timeline?.messages.orEmpty()
    val baselineFaces = exact(baseline) ?: baseline.mapNotNull { requested ->
        val before = raw[requested.id]?.takeIf { it.role == requested.role && it.parts == requested.parts }
        before?.let { faces.firstOrNull { face -> face.id == requested.id } }
    }
    exact(messages)?.takeIf { baselineFaces.size == baseline.size }?.let {
        return TimelineSkinSnapshot(it, baselineFaces, messages, baseline)
    }
    snapshot ?: return null
    return TimelineSkinSnapshot(faces, baselineFaces, snapshot.rawSources, baseline)
}
