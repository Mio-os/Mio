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
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.message.ChatScrollProbe
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMarkdown
import com.mine.mio.feature.chat.message.parts.richtext.cachedPreparedMarkdown
import com.mine.mio.feature.chat.message.parts.richtext.preheatWindowIndices
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import kotlinx.coroutines.yield

internal data class PreparedChatContent(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val bodies: Map<String, PreparedMarkdown>,
    val hasOlder: Boolean,
    val newerCount: Int,
    val canLoadNewer: Boolean = true,
    val tailReady: Boolean = true,
    val finishingReplies: Set<String> = emptySet(),
    val sentImageSizes: Map<String, MediaImageSize> = emptyMap(),
)

internal data class CachedPreparedChat(
    val inputs: MarkdownDisplayInputs,
    val prepared: PreparedChatContent,
)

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
    val source = content.messages
    val needsImageSizes = cache == null && media != null &&
        remember(source) { source.any { it.hasUnpreparedSentImage(emptyMap()) } }
    if (session == null || cache == null && !needsImageSizes) {
        val direct = PreparedChatContent(content.messages, content.versions, emptyMap(), hasOlder, newerCount)
        if (active && !loading && session != null) SideEffect { homeWindow?.displayed(session, direct, false, inputs, media) }
        return direct
    }
    val live = source.lastOrNull()?.takeIf { it.id == content.liveReplyId && newerCount == 0 }
    val settled = if (live == null) source else source.dropLast(1)
    fun restoreImmediate(): PreparedChatContent? = when {
        !active || loading -> null
        returning?.session == session -> returning.restore(content, inputs, cache != null, saved, hasOlder, newerCount)
        else -> preparedCache?.get(session)?.takeIf {
            it.inputs.sameRenderKey(inputs) &&
                it.prepared.messages == settled &&
                it.prepared.versions == content.versions &&
                it.prepared.hasOlder == hasOlder &&
                it.prepared.newerCount == newerCount
        }?.prepared ?: restoreFromMemory(
            settled, content.versions, inputs, saved, hasOlder, newerCount,
            liveOffset = if (live != null) 1 else 0, waitForSentImages = media != null,
        )
    }
    var committed by remember(session, cache) { mutableStateOf(restoreImmediate()) }
    if (committed == null && active && !loading) {
        restoreImmediate()?.let { committed = it }
    }
    val shownReplies = remember(session) { ShownReplies() }
    LaunchedEffect(cache, media, session, settled, content.versions, inputs, hasOlder, newerCount, loading, active, live != null) {
        if (loading || !active) return@LaunchedEffect
        val ready = committed?.bodies.orEmpty().toMutableMap()
        ready.keys.retainAll(settled.mapTo(mutableSetOf()) { it.id })
        val imageSizes = committed?.sentImageSizes.orEmpty().toMutableMap()
        val lookedUpImages = mutableSetOf<String>()
        suspend fun prepare(indices: Iterable<Int>) {
            if (media != null) {
                val references = sentImageReferences(settled, indices, lookedUpImages)
                if (references.isNotEmpty()) imageSizes.putAll(media.savedImageSizes(references))
            }
            if (cache == null) return
            for (index in indices) {
                val message = settled[index]
                val depth = settled.lastIndex - index + newerCount + if (live != null) 1 else 0
                val old = ready[message.id]
                if (old?.matches(message, depth, inputs) == true) continue
                ready[message.id] = cache.prepare(session, message, depth, inputs)
            }
        }
        val firstRange = if (cache != null && committed?.messages.isNullOrEmpty() && settled.isNotEmpty()) {
            firstPreparedRange(settled, saved).takeIf { !it.isEmpty() && (cold || it.count() < settled.size) }
        } else null
        if (firstRange != null) {
            val started = if (ProbeGate.ON) android.os.SystemClock.elapsedRealtime() else 0L
            prepare(firstRange.reversed())
            val pendingNewer = settled.lastIndex - firstRange.last
            val initialMessages = settled.subList(firstRange.first, firstRange.last + 1)
            val initialBodies = ready.toMap()
            richPreheat?.preheatPrepared(initialMessages, initialBodies, saved?.dataIndexOf(initialMessages))
            committed = PreparedChatContent(
                initialMessages, content.versions, initialBodies,
                hasOlder && firstRange.first == 0, newerCount + pendingNewer,
                canLoadNewer = pendingNewer == 0, tailReady = pendingNewer == 0,
                sentImageSizes = imageSizes.toMap(),
            )
            ChatScrollProbe.ev("markdown ready") { "sid=${session.takeLast(6)} messages=${firstRange.count()} ms=${android.os.SystemClock.elapsedRealtime() - started}" }
            yield()
            prepare(settled.lastIndex downTo (firstRange.last + 1))
            prepare((firstRange.first - 1) downTo 0)
        } else {
            prepare(settled.indices.reversed())
        }
        val bodies = ready.toMap()
        val previous = committed
        if (cache != null && richPreheat != null && firstRange == null && previous?.messages != settled) {
            val added = settled.filter { it.id !in previous?.bodies.orEmpty() }
            richPreheat.preheatPrepared(added, bodies, if (previous?.messages?.firstOrNull() != settled.firstOrNull()) null else 0)
        }
        committed = PreparedChatContent(settled, content.versions, bodies, hasOlder, newerCount,
            sentImageSizes = imageSizes.toMap())
        cache?.reportDiskUsage(session, if (firstRange != null) "restore" else "window")
    }
    val page = committed ?: return null
    val shown = page.withPresentedTail(content, live?.id, generating, shownReplies.messages, waitForSentImages = media != null)
    SideEffect {
        if (active && !loading) {
            homeWindow?.displayed(session, page, cache != null, inputs, media, shown.messages.lastOrNull())
            if (page.tailReady) preparedCache?.set(session, CachedPreparedChat(inputs, page))
        }
        val displayedLive = shown.messages.lastOrNull()?.takeIf { it.id == live?.id && it.parts.isNotEmpty() }
        shownReplies.messages.keys.removeAll { it != displayedLive?.id && it !in shown.finishingReplies }
        if (displayedLive != null) shownReplies.messages[displayedLive.id] = displayedLive
        if (ProbeGate.ON && shownReplies.finishing != shown.finishingReplies) {
            val added = shown.finishingReplies - shownReplies.finishing
            val removed = shownReplies.finishing - shown.finishingReplies
            for (id in added) ChatScrollProbe.ev("reply handoff hold") { "id=${id.takeLast(6)}" }
            for (id in removed) {
                val prepared = page.bodies.containsKey(id)
                ChatScrollProbe.ev("reply handoff end") { "id=${id.takeLast(6)} prepared=$prepared" }
            }
            shownReplies.finishing = shown.finishingReplies
        }
    }
    return shown
}

private class ShownReplies {
    val messages = mutableMapOf<String, ChatMessage>()
    var finishing = emptySet<String>()
}

// An assistant can bypass preparation only while live or when its previous UI snapshot already
// occupied this row. Once the prepared page includes the reply, it owns both message and artifact.
internal fun PreparedChatContent.withPresentedTail(
    content: CachedContent,
    liveReplyId: String?,
    generating: Boolean,
    shownReplies: Map<String, ChatMessage>,
    waitForSentImages: Boolean = false,
): PreparedChatContent {
    if (!tailReady) return this
    val source = content.messages
    val lastShown = messages.lastOrNull()
    val start = lastShown?.let { shown -> source.indexOfLast { it.id == shown.id } + 1 } ?: 0
    if (start == source.size || lastShown != null && start == 0) return this
    val finishing = mutableSetOf<String>()
    val immediate = buildList {
        for (index in start until source.size) {
            val message = source[index]
            if (waitForSentImages && message.hasUnpreparedSentImage(sentImageSizes)) break
            val previous = shownReplies[message.id]
            if (message.role != ChatRole.Assistant || message.id == liveReplyId && (generating || previous == null)) {
                add(message)
            } else {
                if (previous == null) break
                finishing.add(message.id)
                add(previous)
            }
        }
    }
    if (immediate.isEmpty()) return this
    return copy(messages = messages + immediate, versions = content.versions, finishingReplies = finishing)
}

private fun ChatMessage.hasUnpreparedSentImage(sizes: Map<String, MediaImageSize>): Boolean =
    role == ChatRole.User && parts.any { it is ChatMessagePart.Image && it.url !in sizes }

private fun sentImageReferences(
    messages: List<ChatMessage>,
    indices: Iterable<Int>,
    seen: MutableSet<String>,
): Set<String> = buildSet {
    for (index in indices) {
        val message = messages[index]
        if (message.role != ChatRole.User) continue
        for (part in message.parts) {
            if (part is ChatMessagePart.Image && seen.add(part.url)) add(part.url)
        }
    }
}

internal fun firstPreparedRange(messages: List<ChatMessage>, saved: SavedScroll?): IntRange {
    val anchor = saved?.dataIndexOf(messages)
    val desired = preheatWindowIndices(messages.size, anchor)
    if (desired.isEmpty()) return IntRange.EMPTY
    val rememberedEnd = saved?.lastVisibleId?.let { id -> messages.indexOfFirst { it.id == id } } ?: -1
    return desired.min()..maxOf(desired.max(), rememberedEnd)
}

private fun restoreFromMemory(
    settled: List<ChatMessage>,
    versions: Map<String, List<String>>,
    inputs: MarkdownDisplayInputs,
    saved: SavedScroll?,
    hasOlder: Boolean,
    newerCount: Int,
    liveOffset: Int,
    waitForSentImages: Boolean,
): PreparedChatContent? {
    if (settled.isEmpty()) return PreparedChatContent(emptyList(), versions, emptyMap(), hasOlder, newerCount)
    val range = firstPreparedRange(settled, saved)
    if (range.isEmpty()) return null
    val bodies = HashMap<String, PreparedMarkdown>(range.count())
    for (index in range) {
        val message = settled[index]
        if (waitForSentImages && message.hasUnpreparedSentImage(emptyMap())) return null
        val depth = settled.lastIndex - index + newerCount + liveOffset
        bodies[message.id] = cachedPreparedMarkdown(message, depth, inputs) ?: return null
    }
    val pendingNewer = settled.lastIndex - range.last
    return PreparedChatContent(
        settled.subList(range.first, range.last + 1), versions, bodies,
        hasOlder && range.first == 0, newerCount + pendingNewer,
        canLoadNewer = pendingNewer == 0, tailReady = pendingNewer == 0,
    )
}
