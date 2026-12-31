package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.domain.session.HistoryPage
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.MonotonicTextStamps
import com.mine.mio.feature.chat.viewstate.SavedScroll
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel

// 转场快照：某会话的消息 + 版本，供 AnimatedContent 旧槽在退出动画期间渲染旧内容
internal data class CachedContent(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val liveReplyId: String? = null,
)

internal data class PresentationRequest(
    val sessionId: String?,
    val content: CachedContent,
    val inputs: MarkdownDisplayInputs,
    val saved: SavedScroll?,
    val generating: Boolean,
    val cold: Boolean,
    val loading: Boolean,
    val hasOlder: Boolean,
    val newerCount: Int,
)

internal data class SettledSignature(
    val settled: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val inputs: MarkdownDisplayInputs,
    val hasOlder: Boolean,
    val newerCount: Int,
    val hasLive: Boolean,
)

internal class TailSkinRecord {
    var raw: List<ChatMessagePart>? = null
    var parts: List<ChatMessagePart>? = null
    var effectiveDepth: Int = -1
    var scriptsStamp: String = ""
    var macroStamp: String = ""
}

internal data class LiveArtifactRecord(
    val latex: Boolean,
    val artifacts: Map<String, MarkdownArtifact>,
)

internal data class StreamEpoch(
    val messageId: String,
    val text: String,
    val chainId: Long,
    val version: Long,
    val epoch: Long,
)

internal data class TailWorkItem(
    val message: ChatMessage,
    val depth: Int,
    val effectiveDepth: Int,
    val isLive: Boolean,
    val inputs: MarkdownDisplayInputs,
    val initialSkinnedParts: List<ChatMessagePart>,
    val needsSkin: Boolean,
)

internal class SessionSlot(val key: String) {
    var settled: PreparedChatContent? = null
    var published: PreparedChatContent? = null
    var lastRequest: PresentationRequest? = null
    var lastSettledSignature: SettledSignature? = null
    var settledGeneration: Long = 0L
    var settledFallback: Boolean = false
    var settledJob: Job? = null
    var tailJob: Job? = null
    val tailChannel = Channel<PresentationRequest>(Channel.CONFLATED)
    val livePresentedIds = mutableSetOf<String>()
    val tailSkinRecords = HashMap<String, TailSkinRecord>()
    val tailDrafts = HashMap<String, Pair<Int, DisplayRegexDraft>>()
    val liveArtifacts = HashMap<String, LiveArtifactRecord>()
    val streamEpochs = HashMap<String, StreamEpoch>()

    // 增量缓存槽位字节权重：避免每次 submit/trim 重走全部 12 会话的 messages×parts。
    private var settledRef: PreparedChatContent? = null
    private var settledWeightBytes: Long = 0L
    private var publishedRef: PreparedChatContent? = null
    private var publishedExtraWeightBytes: Long = 0L
    var cachedWeightBytes: Long = 1024L
        private set

    fun refreshWeightLocked() {
        val curSettled = settled
        if (curSettled !== settledRef) {
            settledRef = curSettled
            settledWeightBytes = curSettled?.let(::estimatePreparedChatContentBytes) ?: 0L
            // settled 变化后强制重算 published 增量
            publishedRef = null
        }
        val curPublished = published
        if (curPublished !== publishedRef) {
            publishedRef = curPublished
            publishedExtraWeightBytes = when {
                curPublished == null -> 0L
                curSettled == null -> estimatePreparedChatContentBytes(curPublished)
                curPublished === curSettled -> 0L
                else -> estimatePreparedChatContentDeltaBytes(curSettled, curPublished)
            }
        }
        cachedWeightBytes = 1024L +
            liveArtifacts.size * 4096L +
            tailSkinRecords.size * 1024L +
            settledWeightBytes +
            publishedExtraWeightBytes
    }

    fun pruneToVisibleIds(visibleIds: Set<String>) {
        tailSkinRecords.keys.retainAll(visibleIds)
        tailDrafts.keys.retainAll(visibleIds)
        liveArtifacts.keys.retainAll(visibleIds)
        streamEpochs.entries.removeAll { (_, epoch) -> epoch.messageId !in visibleIds }
    }

    fun cancel() {
        settledGeneration++
        settledJob?.cancel()
        tailJob?.cancel()
        tailChannel.close()
    }
}

internal fun SessionSlot.buildPublishedLocked(
    rawShown: PreparedChatContent,
    liveReplyId: String?,
    inputs: MarkdownDisplayInputs,
): Pair<PreparedChatContent, Boolean> {
    val skin = inputs.skin?.takeIf { it.scripts.isNotEmpty() }
    var additions: MutableMap<String, PreparedMessage>? = null
    var needsTailWork = false
    val last = rawShown.messages.lastIndex
    for (index in rawShown.messages.indices) {
        val message = rawShown.messages[index]
        val depth = last - index + rawShown.newerCount
        val existing = rawShown.bodies[message.id]
        if (existing != null && existing.matches(message, depth, inputs)) continue
        val isLive = message.id == liveReplyId && rawShown.newerCount == 0
        val (skinnedParts, missingSkin) = resolveTailSkinLocked(message, depth, skin, inputs.macroStamp)
        if (missingSkin) needsTailWork = true
        val displayed = displayedMessageParts(message.role, skinnedParts, inputs.markdown)
        val (artifacts, missingMd) = resolveLiveArtifactsLocked(message.id, displayed, isLive, inputs)
        if (missingMd) needsTailWork = true
        if (additions == null) additions = LinkedHashMap(4)
        additions[message.id] = PreparedMessage(message, displayed, artifacts, depth, inputs)
    }
    val merged = if (additions == null) rawShown else rawShown.copy(bodies = rawShown.bodies + additions)
    return merged to needsTailWork
}

internal fun SessionSlot.collectTailWorkLocked(
    rawShown: PreparedChatContent,
    liveReplyId: String?,
    inputs: MarkdownDisplayInputs,
): List<TailWorkItem> {
    val skin = inputs.skin?.takeIf { it.scripts.isNotEmpty() }
    val items = mutableListOf<TailWorkItem>()
    val last = rawShown.messages.lastIndex
    for (index in rawShown.messages.indices) {
        val message = rawShown.messages[index]
        val depth = last - index + rawShown.newerCount
        val existing = rawShown.bodies[message.id]
        if (existing != null && existing.matches(message, depth, inputs)) continue
        val isLive = message.id == liveReplyId && rawShown.newerCount == 0
        val effectiveDepth = skin?.canonicalDepth(depth) ?: depth
        val (skinnedParts, needsSkin) = resolveTailSkinLocked(message, depth, skin, inputs.macroStamp)
        val displayed = displayedMessageParts(message.role, skinnedParts, inputs.markdown)
        val (_, needsMd) = resolveLiveArtifactsLocked(message.id, displayed, isLive, inputs)
        if (needsSkin || needsMd) {
            items += TailWorkItem(message, depth, effectiveDepth, isLive, inputs, skinnedParts, needsSkin)
        }
    }
    return items
}

internal fun SessionSlot.resolveTailSkinLocked(
    message: ChatMessage,
    depth: Int,
    skin: DisplaySkinHandle?,
    macroStamp: String,
): Pair<List<ChatMessagePart>, Boolean> {
    if (skin == null) return message.parts to false
    val effectiveDepth = skin.canonicalDepth(depth)
    val cached = skinnedPartsIfCached(
        message.role, message.parts, effectiveDepth, skin.scriptsStamp, macroStamp, includeThinking = true,
    )
    if (cached.missing == 0) return cached.parts to false
    val rec = tailSkinRecords[message.id]
    val recMatchesStamp = rec != null && rec.effectiveDepth == effectiveDepth &&
        rec.scriptsStamp == skin.scriptsStamp && rec.macroStamp == macroStamp
    if (recMatchesStamp && rec.raw == message.parts && rec.parts != null) {
        return rec.parts!! to false
    }
    val reused = if (recMatchesStamp && rec.raw != null && rec.parts != null && sameSkinnedShape(rec.raw!!, message.parts)) {
        rec.parts!!
    } else {
        cached.parts
    }
    return reused to true
}

internal fun SessionSlot.resolveLiveArtifactsLocked(
    messageId: String,
    displayed: List<ChatMessagePart>,
    isLive: Boolean,
    inputs: MarkdownDisplayInputs,
): Pair<Map<Int, MarkdownArtifact>, Boolean> {
    if (!inputs.markdown) return emptyMap<Int, MarkdownArtifact>() to false
    val rec = liveArtifacts[messageId]?.takeIf { it.latex == inputs.latex }
    val docKeys = if (rec != null) contentDocumentKeys(messageId, displayed) else null
    var needsCompile = false
    val out = LinkedHashMap<Int, MarkdownArtifact>()
    displayed.forEachIndexed { index, part ->
        val text = part.markdownSource()?.takeIf(String::isNotBlank) ?: return@forEachIndexed
        val existing = docKeys?.getOrNull(index)?.let { rec?.artifacts?.get(it) }
        val existingSource = existing?.sourceText
        if (existing != null && existingSource != null &&
            (existingSource === text || (existingSource.length == text.length && existingSource == text))
        ) {
            out[index] = existing
        } else if (existing != null && existingSource != null && isMonotonicAppendText(existingSource, text)) {
            out[index] = existing
            if (isLive) needsCompile = true
        } else {
            if (isLive) needsCompile = true
        }
    }
    return out to needsCompile
}

private fun isMonotonicAppendText(previous: String, next: String): Boolean {
    if (next.length < previous.length) return false
    if (next === previous) return true
    val prevStamp = MonotonicTextStamps.lookup(previous)
    if (prevStamp != null) {
        val nextStamp = MonotonicTextStamps.lookup(next)
        if (nextStamp != null && nextStamp.chainId == prevStamp.chainId && nextStamp.version >= prevStamp.version) {
            return true
        }
    }
    return next.startsWith(previous)
}

internal fun SessionSlot.nextStreamEpochLocked(
    messageId: String,
    docKey: String,
    latex: Boolean,
    text: String,
): Long {
    val key = "$docKey|$latex"
    val stamp = MonotonicTextStamps.lookup(text)
    val prev = streamEpochs[key]
    val extends = prev != null && (
        (stamp != null && prev.chainId != 0L && stamp.chainId == prev.chainId && stamp.version >= prev.version) ||
            text.startsWith(prev.text)
        )
    val epoch = if (prev == null) 0L else if (extends) prev.epoch else prev.epoch + 1L
    streamEpochs[key] = StreamEpoch(messageId, text, stamp?.chainId ?: 0L, stamp?.version ?: 0L, epoch)
    return epoch
}

internal fun SessionSlot.updateLivePresentedIdsLocked(
    page: PreparedChatContent,
    shown: PreparedChatContent,
    content: CachedContent,
    liveId: String?,
) {
    val displayedLive = shown.messages.lastOrNull()?.takeIf { it.id == liveId && it.parts.isNotEmpty() }
    if (displayedLive != null) livePresentedIds.add(displayedLive.id)
    if (livePresentedIds.any { it != liveId }) {
        val committedIds = page.messages.mapTo(HashSet(page.messages.size)) { it.id }
        val sourceIds = content.messages.mapTo(HashSet(content.messages.size)) { it.id }
        livePresentedIds.retainAll { id -> id == liveId || (id in sourceIds && id !in committedIds) }
    }
}

internal fun canDeferLiveTailPublish(
    previous: PreparedChatContent,
    shown: PreparedChatContent,
    liveId: String,
): Boolean {
    if (previous.hasOlder != shown.hasOlder ||
        previous.newerCount != shown.newerCount ||
        previous.canLoadNewer != shown.canLoadNewer ||
        previous.tailReady != shown.tailReady ||
        previous.versions != shown.versions ||
        previous.sentImageSizes != shown.sentImageSizes
    ) return false
    if (shown.messages.lastOrNull()?.id != liveId) return false
    val settledCount = when {
        shown.messages.size == previous.messages.size && previous.messages.lastOrNull()?.id == liveId ->
            shown.messages.size - 1
        shown.messages.size == previous.messages.size + 1 ->
            previous.messages.size
        else -> return false
    }
    for (i in 0 until settledCount) {
        val prevMsg = previous.messages[i]
        val nextMsg = shown.messages[i]
        if (prevMsg != nextMsg) return false
        if (previous.bodies[prevMsg.id] != shown.bodies[nextMsg.id]) return false
    }
    return true
}

internal const val CHAT_TRIM_MEMORY_UI_HIDDEN = 20
internal const val CHAT_TRIM_MEMORY_BACKGROUND = 40

internal fun estimateMessagePartsBytes(parts: List<ChatMessagePart>): Long {
    var bytes = 64L
    for (part in parts) {
        bytes += when (part) {
            is ChatMessagePart.Text -> 64L + part.content.length * 2L
            is ChatMessagePart.Thinking -> 64L + part.content.length * 2L
            is ChatMessagePart.Summary -> 96L + part.content.length * 2L
            is ChatMessagePart.Tool -> 128L + (part.name.length + part.content.length + part.arguments.length) * 2L
            is ChatMessagePart.Image -> 96L + part.url.length * 2L
            is ChatMessagePart.Document -> 96L + (part.url.length + part.fileName.length) * 2L
            is ChatMessagePart.Deliverable -> 96L + (part.path.length + part.description.length) * 2L
            else -> 160L
        }
    }
    return bytes
}

internal fun estimateMessageBytes(msg: ChatMessage): Long =
    192L + estimateMessagePartsBytes(msg.parts)

internal fun estimateMessagesBytes(
    messages: List<ChatMessage>,
    versions: Map<String, List<String>>,
): Long {
    var bytes = 256L + versions.size * 64L
    for (i in messages.indices) {
        bytes += estimateMessageBytes(messages[i])
    }
    return bytes
}

internal fun estimatePreparedChatContentBytes(content: PreparedChatContent): Long {
    var bytes = 1024L + estimateMessagesBytes(content.messages, content.versions) +
        content.sentImageSizes.size * 64L + content.lookedUpImageRefs.size * 48L
    for (body in content.bodies.values) {
        bytes += 384L + estimateMessagePartsBytes(body.parts) * 2L
    }
    return bytes
}

internal fun estimatePreparedChatContentDeltaBytes(
    settled: PreparedChatContent,
    published: PreparedChatContent,
): Long {
    if (published === settled) return 0L
    var bytes = 256L
    val baseMsgs = settled.messages
    val pubMsgs = published.messages
    val shared = minOf(baseMsgs.size, pubMsgs.size)
    for (i in 0 until shared) {
        if (pubMsgs[i] !== baseMsgs[i]) {
            bytes += estimateMessageBytes(pubMsgs[i])
        }
    }
    for (i in shared until pubMsgs.size) {
        bytes += estimateMessageBytes(pubMsgs[i])
    }
    val baseBodies = settled.bodies
    for ((id, body) in published.bodies) {
        if (baseBodies[id] !== body) {
            bytes += 384L + estimateMessagePartsBytes(body.parts) * 2L
        }
    }
    return bytes
}

internal fun estimateHistoryPageBytes(page: HistoryPage): Long =
    512L + page.rows.size * 384L + page.runs.size * 256L
