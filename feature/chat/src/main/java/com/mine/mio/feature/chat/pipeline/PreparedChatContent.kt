package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.viewstate.SavedScroll

internal data class PreparedChatContent(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val bodies: Map<String, PreparedMessage>,
    val hasOlder: Boolean,
    val newerCount: Int,
    val canLoadNewer: Boolean = true,
    val tailReady: Boolean = true,
    val sentImageSizes: Map<String, MediaImageSize> = emptyMap(),
    val lookedUpImageRefs: Set<String> = emptySet(),
    // 单调发布版本号：供 Compose 列表 O(1) 判等与热路径短路，彻底消灭大集合 List/Map.equals。
    val revision: Long = 0L,
)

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
            if (waitForSentImages && message.hasUnpreparedSentImage(sentImageSizes, lookedUpImageRefs)) break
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

internal fun ChatMessage.hasUnpreparedSentImage(
    sizes: Map<String, MediaImageSize>,
    lookedUp: Set<String> = emptySet(),
): Boolean = parts.any { it is ChatMessagePart.Image && it.url !in sizes && it.url !in lookedUp }

internal fun sentImageReferences(
    messages: List<ChatMessage>,
    indices: Iterable<Int>,
    seen: MutableSet<String>,
): Set<String> = buildSet {
    for (index in indices) {
        val message = messages[index]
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

internal fun restoreFromMemory(
    settled: List<ChatMessage>,
    versions: Map<String, List<String>>,
    inputs: MarkdownDisplayInputs,
    saved: SavedScroll?,
    hasOlder: Boolean,
    newerCount: Int,
    liveOffset: Int,
    waitForSentImages: Boolean,
    hasUnpreparedContent: ((ChatMessage) -> Boolean)? = null,
): PreparedChatContent? {
    if (settled.isEmpty()) return PreparedChatContent(emptyList(), versions, emptyMap(), hasOlder, newerCount)
    val range = firstPreparedRange(settled, saved)
    if (range.isEmpty()) return null
    val bodies = HashMap<String, PreparedMessage>(range.count())
    for (index in range) {
        val message = settled[index]
        if (waitForSentImages && message.hasUnpreparedSentImage(emptyMap())) return null
        if (hasUnpreparedContent?.invoke(message) == true) return null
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
