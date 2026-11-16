package com.mine.minechat.feature.chat.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.feature.chat.message.ChatScrollProbe
import com.mine.minechat.feature.chat.message.SavedScroll
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.minechat.feature.chat.message.parts.richtext.PreparedMarkdown
import com.mine.minechat.feature.chat.message.parts.richtext.preheatWindowIndices
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import kotlinx.coroutines.yield

internal data class PreparedChatContent(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val bodies: Map<String, PreparedMarkdown>,
    val hasOlder: Boolean,
    val newerCount: Int,
    val canLoadNewer: Boolean = true,
    val tailReady: Boolean = true,
)

@Composable
internal fun rememberPreparedChatContent(
    cache: FinalMarkdownCache?,
    richPreheat: RichContentPreheat,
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
): PreparedChatContent? {
    if (cache == null || session == null) {
        return PreparedChatContent(content.messages, content.versions, emptyMap(), hasOlder, newerCount)
    }
    var committed by remember(session) { mutableStateOf<PreparedChatContent?>(null) }
    val source = content.messages
    val live = source.lastOrNull()?.takeIf { generating && newerCount == 0 && it.role == ChatRole.Assistant }
    val settled = if (live == null) source else source.dropLast(1)
    DisposableEffect(cache, session, inputs, active) {
        if (active) cache.show(session, inputs)
        onDispose { if (active) cache.hide(session, inputs) }
    }
    LaunchedEffect(cache, session, settled, content.versions, inputs, hasOlder, newerCount, loading, active, live != null) {
        if (loading || !active) return@LaunchedEffect
        val ready = committed?.bodies.orEmpty().toMutableMap()
        ready.keys.retainAll(settled.mapTo(mutableSetOf()) { it.id })
        suspend fun prepare(indices: Iterable<Int>) {
            for (index in indices) {
                val message = settled[index]
                val depth = settled.lastIndex - index + newerCount + if (live != null) 1 else 0
                val old = ready[message.id]
                if (old?.message?.parts == message.parts && old.inputs == inputs &&
                    (inputs.skin?.scripts.isNullOrEmpty() || old.depth == depth)
                ) continue
                ready[message.id] = cache.prepare(session, message, depth, inputs)
            }
        }
        val first = committed?.messages.isNullOrEmpty() && cold && settled.isNotEmpty()
        if (first) {
            val range = firstPreparedRange(settled, saved)
            val started = android.os.SystemClock.elapsedRealtime()
            prepare(range.reversed())
            val pendingNewer = settled.lastIndex - range.last
            val initialMessages = settled.subList(range.first, range.last + 1)
            val initialBodies = ready.toMap()
            richPreheat.preheatPrepared(initialMessages, initialBodies, saved?.dataIndexOf(initialMessages))
            committed = PreparedChatContent(
                initialMessages, content.versions, initialBodies,
                hasOlder && range.first == 0, newerCount + pendingNewer,
                canLoadNewer = pendingNewer == 0, tailReady = pendingNewer == 0,
            )
            ChatScrollProbe.ev("markdown ready", "sid=${session.takeLast(6)} messages=${range.count()} ms=${android.os.SystemClock.elapsedRealtime() - started}")
            yield()
        }
        prepare(settled.indices.reversed())
        val bodies = ready.toMap()
        val previous = committed
        if (!first && previous?.messages != settled) {
            val added = settled.filter { it.id !in previous?.bodies.orEmpty() }
            richPreheat.preheatPrepared(added, bodies, if (previous?.messages?.firstOrNull() != settled.firstOrNull()) null else 0)
        }
        committed = PreparedChatContent(settled, content.versions, bodies, hasOlder, newerCount)
        cache.reportWindow(session, if (first) "restore" else "window")
    }
    val page = committed ?: return null
    if (!page.tailReady) return page
    // A sent/streaming tail can be shown immediately after the last committed row. A fetched
    // history page or an edited ancestor must finish preparation before the list is replaced.
    val lastShown = page.messages.lastOrNull()
    val start = lastShown?.let { shown -> source.indexOfLast { it.id == shown.id } + 1 } ?: 0
    val immediate = source.takeLast(source.size - start).takeWhile { it.role != ChatRole.Assistant || it.id == live?.id }
    if (immediate.isEmpty() || lastShown != null && start == 0) return page
    return page.copy(messages = page.messages + immediate, versions = content.versions)
}

internal fun firstPreparedRange(messages: List<ChatMessage>, saved: SavedScroll?): IntRange {
    val anchor = saved?.dataIndexOf(messages)
    val desired = preheatWindowIndices(messages.size, anchor)
    if (desired.isEmpty()) return IntRange.EMPTY
    val rememberedEnd = saved?.lastVisibleId?.let { id -> messages.indexOfFirst { it.id == id } } ?: -1
    return desired.min()..maxOf(desired.max(), rememberedEnd)
}
