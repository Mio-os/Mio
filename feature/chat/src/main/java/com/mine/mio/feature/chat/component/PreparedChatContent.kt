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
import com.mine.mio.feature.chat.message.rememberPreparedTailBodies
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMessage
import com.mine.mio.feature.chat.message.parts.richtext.cachedPreparedMessage
import com.mine.mio.feature.chat.message.parts.richtext.preheatWindowIndices
import com.mine.mio.feature.chat.message.parts.richtext.prepareMessageWithoutDisk
import kotlinx.coroutines.yield

internal data class PreparedChatContent(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val bodies: Map<String, PreparedMessage>,
    val hasOlder: Boolean,
    val newerCount: Int,
    val canLoadNewer: Boolean = true,
    val tailReady: Boolean = true,
    val sentImageSizes: Map<String, MediaImageSize> = emptyMap(),
)

internal data class CachedPreparedChat(
    val inputs: MarkdownDisplayInputs,
    val prepared: PreparedChatContent,
)

@Composable
internal fun rememberPreparedChatContent(
    cache: FinalMarkdownCache?,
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
    val hasSkin = inputs.skin?.scripts?.isNotEmpty() == true
    val useMarkdownCache = cache != null && inputs.markdown
    val needsImageSizes = !useMarkdownCache && media != null &&
        remember(source) { source.any { it.hasUnpreparedSentImage(emptyMap()) } }
    val needsSettledPipeline = useMarkdownCache || hasSkin || needsImageSizes
    if (!needsSettledPipeline) {
        val direct = PreparedChatContent(content.messages, content.versions, emptyMap(), hasOlder, newerCount)
        if (active && !loading && session != null) SideEffect { homeWindow?.displayed(session, direct, false, inputs, media) }
        return rememberPreparedTailBodies(direct, content.liveReplyId, inputs, session.orEmpty())
    }
    val live = source.lastOrNull()?.takeIf { it.id == content.liveReplyId && newerCount == 0 }
    val settled = if (live == null) source else source.dropLast(1)
    fun restoreImmediate(): PreparedChatContent? = when {
        !active || loading -> null
        session != null && returning?.session == session ->
            returning.restore(content, inputs, useMarkdownCache, saved, hasOlder, newerCount)
        else -> session?.let { sid ->
            preparedCache?.get(sid)?.takeIf {
                it.inputs.sameRenderKey(inputs) &&
                    it.prepared.messages == settled &&
                    it.prepared.versions == content.versions &&
                    it.prepared.hasOlder == hasOlder &&
                    it.prepared.newerCount == newerCount
            }?.prepared
        } ?: restoreFromMemory(
            settled, content.versions, inputs, saved, hasOlder, newerCount,
            liveOffset = if (live != null) 1 else 0, waitForSentImages = media != null,
        )
    }
    var committed by remember(session, cache) { mutableStateOf(restoreImmediate()) }
    if (committed == null && active && !loading) {
        restoreImmediate()?.let { committed = it }
    }
    // 记录本会话已在前台流式挂载过的回复 ID：原位升格成终态时直接直通最新内容，
    // 绝不冻结旧快照或等待 FinalMarkdownCache 重编才放行（历史冷消息仍走预准备）。
    val livePresentedIds = remember(session) { mutableSetOf<String>() }
    val cacheSession = session.orEmpty()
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
            if (!useMarkdownCache && !hasSkin) return
            for (index in indices) {
                val message = settled[index]
                val depth = settled.lastIndex - index + newerCount + if (live != null) 1 else 0
                val old = ready[message.id]
                if (old?.matches(message, depth, inputs) == true) continue
                ready[message.id] = if (cache != null) {
                    cache.prepare(cacheSession, message, depth, inputs)
                } else {
                    prepareMessageWithoutDisk(message, depth, inputs)
                }
            }
        }
        val firstRange = if ((useMarkdownCache || hasSkin) && committed?.messages.isNullOrEmpty() && settled.isNotEmpty()) {
            firstPreparedRange(settled, saved).takeIf { !it.isEmpty() && (cold || it.count() < settled.size) }
        } else null
        if (firstRange != null) {
            val started = if (ProbeGate.scrollTraceOn) android.os.SystemClock.elapsedRealtime() else 0L
            prepare(firstRange.reversed())
            val pendingNewer = settled.lastIndex - firstRange.last
            val initialMessages = settled.subList(firstRange.first, firstRange.last + 1)
            val initialBodies = ready.toMap()
            committed = PreparedChatContent(
                initialMessages, content.versions, initialBodies,
                hasOlder && firstRange.first == 0, newerCount + pendingNewer,
                canLoadNewer = pendingNewer == 0, tailReady = pendingNewer == 0,
                sentImageSizes = imageSizes.toMap(),
            )
            ChatScrollProbe.ev("markdown ready") { "sid=${cacheSession.takeLast(6)} messages=${firstRange.count()} ms=${android.os.SystemClock.elapsedRealtime() - started}" }
            yield()
            prepare(settled.lastIndex downTo (firstRange.last + 1))
            prepare((firstRange.first - 1) downTo 0)
        } else {
            prepare(settled.indices.reversed())
        }
        val bodies = ready.toMap()
        committed = PreparedChatContent(settled, content.versions, bodies, hasOlder, newerCount,
            sentImageSizes = imageSizes.toMap())
        if (useMarkdownCache && cacheSession.isNotBlank()) {
            cache.reportDiskUsage(cacheSession, if (firstRange != null) "restore" else "window")
        }
    }
    val page = committed ?: return null
    val rawShown = page.withPresentedTail(content, live?.id, livePresentedIds, waitForSentImages = media != null)
    val shown = rememberPreparedTailBodies(rawShown, live?.id, inputs, cacheSession)
    SideEffect {
        if (active && !loading && session != null) {
            homeWindow?.displayed(session, page, useMarkdownCache, inputs, media, shown.messages.lastOrNull())
            if (page.tailReady) preparedCache?.set(session, CachedPreparedChat(inputs, page))
        }
        val displayedLive = shown.messages.lastOrNull()?.takeIf { it.id == live?.id && it.parts.isNotEmpty() }
        if (displayedLive != null) livePresentedIds.add(displayedLive.id)
        if (livePresentedIds.any { it != live?.id }) {
            val committedIds = page.messages.mapTo(HashSet(page.messages.size)) { it.id }
            val sourceIds = content.messages.mapTo(HashSet(content.messages.size)) { it.id }
            livePresentedIds.retainAll { id -> id == live?.id || (id in sourceIds && id !in committedIds) }
        }
    }
    return shown
}

// 历史冷消息等待 FinalMarkdownCache 预热；当前在飞或刚原位升格的前台回复直接直通最新内容（零冻结、零截留）。
internal fun PreparedChatContent.withPresentedTail(
    content: CachedContent,
    liveReplyId: String?,
    livePresentedIds: Set<String> = emptySet(),
    waitForSentImages: Boolean = false,
): PreparedChatContent {
    if (!tailReady) return this
    val source = content.messages
    val lastShown = messages.lastOrNull()
    val start = lastShown?.let { shown -> source.indexOfLast { it.id == shown.id } + 1 } ?: 0
    if (start == source.size || lastShown != null && start == 0) return this
    val immediate = buildList {
        for (index in start until source.size) {
            val message = source[index]
            if (waitForSentImages && message.hasUnpreparedSentImage(sentImageSizes)) break
            if (message.role != ChatRole.Assistant || message.id == liveReplyId || message.id in livePresentedIds) {
                add(message)
            } else {
                break
            }
        }
    }
    if (immediate.isEmpty()) return this
    return copy(messages = messages + immediate, versions = content.versions)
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
    val bodies = HashMap<String, PreparedMessage>(range.count())
    for (index in range) {
        val message = settled[index]
        if (waitForSentImages && message.hasUnpreparedSentImage(emptyMap())) return null
        val depth = settled.lastIndex - index + newerCount + liveOffset
        bodies[message.id] = cachedPreparedMessage(message, depth, inputs) ?: return null
    }
    val pendingNewer = settled.lastIndex - range.last
    return PreparedChatContent(
        settled.subList(range.first, range.last + 1), versions, bodies,
        hasOlder && range.first == 0, newerCount + pendingNewer,
        canLoadNewer = pendingNewer == 0, tailReady = pendingNewer == 0,
    )
}
