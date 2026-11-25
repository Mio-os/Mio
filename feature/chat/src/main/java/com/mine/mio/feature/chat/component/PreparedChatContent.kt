package com.mine.mio.feature.chat.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMarkdown
import com.mine.mio.feature.chat.message.parts.richtext.cachedPreparedMarkdown
import com.mine.mio.feature.chat.message.parts.richtext.preheatWindowIndices
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentPreheat

internal data class PreparedChatContent(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val bodies: Map<String, PreparedMarkdown>,
    val hasOlder: Boolean,
    val newerCount: Int,
    val sentImageSizes: Map<String, MediaImageSize> = emptyMap(),
)

internal data class CachedPreparedChat(val inputs: MarkdownDisplayInputs, val prepared: PreparedChatContent)

/** Preparation supplies reusable semantic products, never a second owner of visible messages.
 * TimelineDocuments alone retains the previous readable face while compiling a new source. */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun rememberPreparedChatContent(
    cache: FinalMarkdownCache?,
    richPreheat: RichContentPreheat?,
    session: String?,
    content: CachedContent,
    inputs: MarkdownDisplayInputs,
    saved: SavedScroll?,
    generating: Boolean,
    cold: Boolean,
    loading: Boolean,
    active: Boolean,
    hasOlder: Boolean,
    newerCount: Int,
    media: MediaRepository? = null,
    homeWindow: HomeChatWindow? = null,
    returning: HomeChatWindow.Window? = null,
    preparedCache: LruMap<String, CachedPreparedChat>? = null,
): PreparedChatContent? {
    val cached = returning?.takeIf { it.session == session }?.page
        ?: preparedCache?.get(session.orEmpty())?.takeIf { it.inputs.sameRenderKey(inputs) }?.prepared
    var products by remember(session, cache) {
        mutableStateOf(cached ?: PreparedChatContent(emptyList(), emptyMap(), emptyMap(), false, 0))
    }
    val source = content.messages
    val live = source.lastOrNull()?.takeIf { it.id == content.liveReplyId && newerCount == 0 }
    val settled = if (live == null) source else source.dropLast(1)
    val images = source.sentImageReferences()
    val bodies = remember(source, products.bodies, inputs, newerCount, cache) {
        if (cache == null) emptyMap() else buildMap {
            source.forEachIndexed { index, message ->
                val depth = source.lastIndex - index + newerCount
                val ready = products.bodies[message.id]?.takeIf { it.matches(message, depth, inputs) }
                    ?: session?.let { cachedPreparedMarkdown(it, message, depth, inputs) }
                if (ready != null) put(message.id, ready)
            }
        }
    }
    LaunchedEffect(session, cache, settled, inputs, images, media, newerCount, loading, active) {
        if (session == null || loading || !active) return@LaunchedEffect
        val sizes = products.sentImageSizes.filterKeys { it in images }.toMutableMap()
        val missing = images - sizes.keys
        if (media != null && missing.isNotEmpty()) sizes.putAll(media.savedImageSizes(missing))
        // Sent-image catalogue dimensions are the only page prerequisite: first visible media
        // must have its real aspect. No network image or Markdown compilation is awaited here.
        products = products.copy(sentImageSizes = sizes)
        if (cache == null) return@LaunchedEffect
        val ready = bodies.filterKeys { id -> settled.any { it.id == id } }.toMutableMap()
        val order = preheatWindowIndices(settled.size, saved?.dataIndexOf(settled))
        for (index in (order + settled.indices.reversed()).distinct()) {
            val message = settled[index]
            val depth = source.lastIndex - index + newerCount
            if (ready[message.id]?.matches(message, depth, inputs) != true) {
                ready[message.id] = cache.prepare(session, message, depth, inputs)
                products = products.copy(bodies = ready.toMap())
            }
        }
        richPreheat?.preheatPrepared(settled, ready, saved?.dataIndexOf(settled))
    }
    if (media != null && images.any { it !in products.sentImageSizes }) return null
    val page = PreparedChatContent(source, content.versions, bodies, hasOlder, newerCount,
        sentImageSizes = products.sentImageSizes.filterKeys { it in images })
    SideEffect {
        if (session != null && active && !loading) {
            homeWindow?.displayed(session, page, cache != null, inputs, media)
            preparedCache?.set(session, CachedPreparedChat(inputs, page))
        }
    }
    return page
}

private fun List<ChatMessage>.sentImageReferences(): Set<String> = asSequence()
    .filter { it.role == ChatRole.User }
    .flatMap { it.parts.asSequence().filterIsInstance<ChatMessagePart.Image>() }
    .map { it.url }.toSet()

internal fun firstPreparedRange(messages: List<ChatMessage>, saved: SavedScroll?): IntRange {
    val desired = preheatWindowIndices(messages.size, saved?.dataIndexOf(messages))
    if (desired.isEmpty()) return IntRange.EMPTY
    val rememberedEnd = saved?.lastVisibleId?.let { id -> messages.indexOfFirst { it.id == id } } ?: -1
    return desired.min()..maxOf(desired.max(), rememberedEnd)
}
