package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.contentui.ContentPreparationDispatcher
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.prepareStreamingMarkdownArtifact
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.MonotonicTextStamps
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.pipeline.contentDocumentKeys
import com.mine.mio.feature.chat.pipeline.FinalMarkdownCache
import com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.pipeline.displayedMessageParts
import com.mine.mio.feature.chat.pipeline.markdownSource
import com.mine.mio.feature.chat.pipeline.prepareMessageWithoutDisk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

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

/**
 * 纯 Kotlin 聊天内容加工管道（零 @Composable，完全脱离 UI 生命周期，驻留于宿主/ViewModel 作用域）：
 * - 定稿历史：显示正则换肤（正文+思考）→ 内联搜索引用 → 分块 → Markdown AST 与 `.mdpack` 磁盘缓存 → 用户图尺寸；
 * - 在飞流式末条与直通末条：单槽合并后台换肤（`sameSkinnedShape` 防闪续接）+ 增量流式 Markdown 编译（不污染 `MarkdownParseCache`）；
 * - 对外只暴露不可变 `StateFlow<Map<String, PreparedChatContent>>`（4 槽有界 LRU，切页/退桌面不断电，节点切换自动清场）。
 */
internal class ChatPresentationPipeline(
    private val scope: CoroutineScope,
    private val cache: FinalMarkdownCache?,
    private val media: MediaRepository? = null,
    private val maxSessions: Int = DEFAULT_MAX_SESSIONS,
    private val hasUnpreparedContent: ((ChatMessage) -> Boolean)? = null,
    private val preheatContent: (suspend (ChatMessage) -> Unit)? = null,
) {
    private val lock = Any()
    private val slots = LinkedHashMap<String, SessionSlot>(maxSessions + 1, 0.75f, true)
    private val _pages = MutableStateFlow<Map<String, PreparedChatContent>>(emptyMap())
    val pages: StateFlow<Map<String, PreparedChatContent>> = _pages.asStateFlow()
    private val _clearRevision = MutableStateFlow(0L)
    val clearRevision: StateFlow<Long> = _clearRevision.asStateFlow()

    fun current(sessionId: String?): PreparedChatContent? = _pages.value[sessionId.orEmpty()]

    fun submit(request: PresentationRequest): PreparedChatContent? {
        val key = request.sessionId.orEmpty()
        synchronized(lock) {
            val slot = slots.getOrPut(key) { SessionSlot(key) }
            trimSlotsLocked(keepKey = key)
            if (slot.lastRequest == request && slot.published != null) return slot.published
            slot.lastRequest = request
            val source = request.content.messages
            val hasSkin = request.inputs.skin?.scripts?.isNotEmpty() == true
            val useMarkdownCache = cache != null && request.inputs.markdown
            val needsImageSizes = !useMarkdownCache && media != null && source.any { it.hasUnpreparedSentImage(emptyMap()) }
            val needsContentPreheat = hasUnpreparedContent != null && source.any(hasUnpreparedContent)
            val needsSettledPipeline = useMarkdownCache || hasSkin || needsImageSizes || needsContentPreheat
            if (!needsSettledPipeline) {
                val direct = PreparedChatContent(source, request.content.versions, emptyMap(), request.hasOlder, request.newerCount)
                slot.settled = direct
                slot.lastSettledSignature = null
                slot.settledJob?.cancel()
                slot.settledJob = null
                val published = buildPublishedLocked(slot, direct, request.content, null, request.inputs).also { it.second }
                slot.published = published.first
                publishPagesLocked()
                return published.first
            } else {
                val live = source.lastOrNull()?.takeIf { it.id == request.content.liveReplyId && request.newerCount == 0 }
                val settled = if (live == null) source else source.dropLast(1)
                if (!request.loading) {
                    if (slot.settled == null) {
                        restoreFromMemory(
                            settled, request.content.versions, request.inputs, request.saved,
                            request.hasOlder, request.newerCount,
                            liveOffset = if (live != null) 1 else 0, waitForSentImages = media != null,
                            hasUnpreparedContent = hasUnpreparedContent,
                        )?.let { slot.settled = it }
                    }
                    val sig = SettledSignature(settled, request.content.versions, request.inputs, request.hasOlder, request.newerCount, live != null)
                    if (sig != slot.lastSettledSignature) {
                        slot.lastSettledSignature = sig
                        slot.settledJob?.cancel()
                        slot.settledJob = scope.launch { runSettledWorker(slot, request, settled, live != null, useMarkdownCache, hasSkin) }
                    }
                }
                val page = slot.settled ?: return null
                val rawShown = page.withPresentedTail(
                    request.content, live?.id, slot.livePresentedIds, waitForSentImages = media != null,
                )
                updateLivePresentedIdsLocked(slot, page, rawShown, request.content, live?.id)
                return publishOrDeferTailLocked(slot, request, rawShown, live?.id)
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            slots.values.forEach(SessionSlot::cancel)
            slots.clear()
            _pages.value = emptyMap()
            _clearRevision.value = _clearRevision.value + 1L
        }
    }

    private suspend fun runSettledWorker(
        slot: SessionSlot,
        request: PresentationRequest,
        settled: List<ChatMessage>,
        hasLive: Boolean,
        useMarkdownCache: Boolean,
        hasSkin: Boolean,
    ) {
        val currentSettled = synchronized(lock) { slot.settled }
        val ready = currentSettled?.bodies.orEmpty().toMutableMap()
        ready.keys.retainAll(settled.mapTo(mutableSetOf()) { it.id })
        val imageSizes = currentSettled?.sentImageSizes.orEmpty().toMutableMap()
        val lookedUpImages = currentSettled?.lookedUpImageRefs.orEmpty().toMutableSet()
        val cacheSession = request.sessionId.orEmpty()
        suspend fun prepare(indices: Iterable<Int>) {
            if (media != null) {
                val references = sentImageReferences(settled, indices, lookedUpImages)
                if (references.isNotEmpty()) imageSizes.putAll(media.savedImageSizes(references))
            }
            if (preheatContent != null) {
                for (index in indices) preheatContent.invoke(settled[index])
            }
            if (!useMarkdownCache && !hasSkin) return
            for (index in indices) {
                val message = settled[index]
                val depth = settled.lastIndex - index + request.newerCount + if (hasLive) 1 else 0
                val old = ready[message.id]
                if (old?.matches(message, depth, request.inputs) == true) continue
                ready[message.id] = if (cache != null) {
                    cache.prepare(cacheSession, message, depth, request.inputs)
                } else {
                    prepareMessageWithoutDisk(message, depth, request.inputs)
                }
            }
        }
        val firstRange = if ((useMarkdownCache || hasSkin) && currentSettled?.messages.isNullOrEmpty() && settled.isNotEmpty()) {
            firstPreparedRange(settled, request.saved).takeIf { !it.isEmpty() && (request.cold || it.count() < settled.size) }
        } else null
        if (firstRange != null) {
            val started = if (ProbeGate.scrollTraceOn) android.os.SystemClock.elapsedRealtime() else 0L
            prepare(firstRange.reversed())
            val pendingNewer = settled.lastIndex - firstRange.last
            val initial = PreparedChatContent(
                settled.subList(firstRange.first, firstRange.last + 1), request.content.versions, ready.toMap(),
                request.hasOlder && firstRange.first == 0, request.newerCount + pendingNewer,
                canLoadNewer = pendingNewer == 0, tailReady = pendingNewer == 0,
                sentImageSizes = imageSizes.toMap(),
                lookedUpImageRefs = lookedUpImages.toSet(),
            )
            commitSettled(slot, initial)
            if (ProbeGate.scrollTraceOn) {
                MineLog.w(
                    "ChatScroll",
                    "markdown ready sid=${cacheSession.takeLast(6)} messages=${firstRange.count()} " +
                        "ms=${android.os.SystemClock.elapsedRealtime() - started}",
                )
            }
            yield()
            prepare(settled.lastIndex downTo (firstRange.last + 1))
            prepare((firstRange.first - 1) downTo 0)
        } else {
            prepare(settled.indices.reversed())
        }
        val full = PreparedChatContent(
            settled, request.content.versions, ready.toMap(), request.hasOlder, request.newerCount,
            sentImageSizes = imageSizes.toMap(),
            lookedUpImageRefs = lookedUpImages.toSet(),
        )
        commitSettled(slot, full)
        if (useMarkdownCache && cacheSession.isNotBlank()) {
            cache?.reportDiskUsage(cacheSession, if (firstRange != null) "restore" else "window")
        }
    }

    private fun commitSettled(slot: SessionSlot, page: PreparedChatContent) {
        synchronized(lock) {
            if (slots[slot.key] !== slot) return
            slot.settled = page
            val req = slot.lastRequest ?: return
            val source = req.content.messages
            val live = source.lastOrNull()?.takeIf { it.id == req.content.liveReplyId && req.newerCount == 0 }
            val rawShown = page.withPresentedTail(req.content, live?.id, slot.livePresentedIds, waitForSentImages = media != null)
            updateLivePresentedIdsLocked(slot, page, rawShown, req.content, live?.id)
            publishOrDeferTailLocked(slot, req, rawShown, live?.id)
        }
    }

    private fun publishOrDeferTailLocked(
        slot: SessionSlot,
        request: PresentationRequest,
        rawShown: PreparedChatContent,
        liveId: String?,
    ): PreparedChatContent {
        val (shown, needsTailWork) = buildPublishedLocked(slot, rawShown, request.content, liveId, request.inputs)
        val previous = slot.published
        // 流式吐字稳态增量与首字编译均走单次提交：待 tailWorker 编出新 MarkdownArtifact 后一次发布，
        // 消除每 16ms 先推「新字 + 旧成品」再推「新字 + 新成品」的双重重组，也消灭首字 preparedArtifact=null 的二次解析与闪烁。
        val deferLivePublish = needsTailWork && liveId != null && previous != null &&
            canDeferLiveTailPublish(previous, shown, liveId)
        if (!deferLivePublish) {
            slot.published = shown
            publishPagesLocked()
        }
        if (needsTailWork) ensureTailWorkerLocked(slot, request)
        return slot.published ?: shown
    }

    private fun ensureTailWorkerLocked(slot: SessionSlot, request: PresentationRequest) {
        slot.tailChannel.trySend(request)
        if (slot.tailJob?.isActive == true) return
        slot.tailJob = scope.launch {
            for (trigger in slot.tailChannel) {
                runTailPass(slot, trigger)
            }
        }
    }

    private suspend fun runTailPass(slot: SessionSlot, trigger: PresentationRequest) {
        val work = synchronized(lock) {
            if (slots[slot.key] !== slot) return
            val req = slot.lastRequest ?: trigger
            val page = slot.settled ?: return
            val live = req.content.messages.lastOrNull()?.takeIf { it.id == req.content.liveReplyId && req.newerCount == 0 }
            val rawShown = page.withPresentedTail(req.content, live?.id, slot.livePresentedIds, waitForSentImages = media != null)
            val pending = collectTailWorkLocked(slot, rawShown, live?.id, req.inputs)
            if (pending.isEmpty()) {
                val (shown, _) = buildPublishedLocked(slot, rawShown, req.content, live?.id, req.inputs)
                if (slot.published != shown) {
                    slot.published = shown
                    publishPagesLocked()
                }
            }
            pending
        }
        if (work.isEmpty()) return
        var changed = false
        for (item in work) {
            val inputs = item.inputs
            val skin = inputs.skin?.takeIf { it.scripts.isNotEmpty() }
            var skinnedParts = item.initialSkinnedParts
            if (item.needsSkin && skin != null) {
                val draft = synchronized(lock) {
                    val pair = slot.tailDrafts[item.message.id]
                    if (pair != null && pair.first == item.effectiveDepth) pair.second
                    else DisplayRegexDraft().also { slot.tailDrafts[item.message.id] = item.effectiveDepth to it }
                }
                val built = withContext(ContentPreparationDispatcher) {
                    transformPartsCached(
                        role = item.message.role,
                        parts = item.message.parts,
                        depth = item.depth,
                        scripts = skin.scripts,
                        scriptsStamp = skin.scriptsStamp,
                        macroStamp = inputs.macroStamp,
                        macroEvaluator = inputs.macro,
                        includeThinking = true,
                        sourceFinished = !item.isLive,
                        draft = draft,
                    )
                }
                skinnedParts = built.parts
                synchronized(lock) {
                    val rec = slot.tailSkinRecords.getOrPut(item.message.id) { TailSkinRecord() }
                    rec.raw = item.message.parts
                    rec.parts = built.parts
                    rec.effectiveDepth = item.effectiveDepth
                    rec.scriptsStamp = skin.scriptsStamp
                    rec.macroStamp = inputs.macroStamp
                }
                if (!item.isLive) {
                    skin.recordSettled(
                        item.message.id, item.message.role, item.effectiveDepth, inputs.macroStamp, item.message.parts, built.fresh,
                    )
                }
                changed = true
            }
            if (item.isLive && inputs.markdown) {
                val displayed = displayedMessageParts(item.message.role, skinnedParts, markdownEnabled = true)
                val contentKeys = contentDocumentKeys(item.message.id, displayed)
                val compiled = LinkedHashMap<String, MarkdownArtifact>()
                displayed.forEachIndexed { index, part ->
                    val text = part.markdownSource()?.takeIf(String::isNotBlank) ?: return@forEachIndexed
                    val docKey = contentKeys[index]
                    val epoch = synchronized(lock) { nextStreamEpochLocked(slot, docKey, inputs.latex, text) }
                    compiled[docKey] = prepareStreamingMarkdownArtifact(docKey, text, inputs.latex, epoch)
                }
                synchronized(lock) {
                    slot.liveArtifacts[item.message.id] = LiveArtifactRecord(inputs.latex, compiled)
                }
                changed = true
            }
        }
        if (!changed) return
        synchronized(lock) {
            if (slots[slot.key] !== slot) return
            val req = slot.lastRequest ?: return
            val page = slot.settled ?: return
            val live = req.content.messages.lastOrNull()?.takeIf { it.id == req.content.liveReplyId && req.newerCount == 0 }
            val rawShown = page.withPresentedTail(req.content, live?.id, slot.livePresentedIds, waitForSentImages = media != null)
            val visibleIds = rawShown.messages.mapTo(HashSet(rawShown.messages.size)) { it.id }
            slot.tailSkinRecords.keys.retainAll(visibleIds)
            slot.tailDrafts.keys.retainAll(visibleIds)
            slot.liveArtifacts.keys.retainAll(visibleIds)
            val (shown, needsMore) = buildPublishedLocked(slot, rawShown, req.content, live?.id, req.inputs)
            slot.published = shown
            publishPagesLocked()
            if (needsMore) slot.tailChannel.trySend(req)
        }
    }

    private fun buildPublishedLocked(
        slot: SessionSlot,
        rawShown: PreparedChatContent,
        content: CachedContent,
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
            val (skinnedParts, missingSkin) = resolveTailSkinLocked(slot, message, depth, skin, inputs.macroStamp)
            if (missingSkin) needsTailWork = true
            val displayed = displayedMessageParts(message.role, skinnedParts, inputs.markdown)
            val (artifacts, missingMd) = resolveLiveArtifactsLocked(slot, message.id, displayed, isLive, inputs)
            if (missingMd) needsTailWork = true
            if (additions == null) additions = LinkedHashMap(4)
            additions[message.id] = PreparedMessage(message, displayed, artifacts, depth, inputs)
        }
        val merged = if (additions == null) rawShown else rawShown.copy(bodies = rawShown.bodies + additions)
        return merged to needsTailWork
    }

    private fun collectTailWorkLocked(
        slot: SessionSlot,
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
            val (skinnedParts, needsSkin) = resolveTailSkinLocked(slot, message, depth, skin, inputs.macroStamp)
            val displayed = displayedMessageParts(message.role, skinnedParts, inputs.markdown)
            val (_, needsMd) = resolveLiveArtifactsLocked(slot, message.id, displayed, isLive, inputs)
            if (needsSkin || needsMd) {
                items += TailWorkItem(message, depth, effectiveDepth, isLive, inputs, skinnedParts, needsSkin)
            }
        }
        return items
    }

    private fun resolveTailSkinLocked(
        slot: SessionSlot,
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
        val rec = slot.tailSkinRecords[message.id]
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

    private fun resolveLiveArtifactsLocked(
        slot: SessionSlot,
        messageId: String,
        displayed: List<ChatMessagePart>,
        isLive: Boolean,
        inputs: MarkdownDisplayInputs,
    ): Pair<Map<Int, MarkdownArtifact>, Boolean> {
        if (!inputs.markdown) return emptyMap<Int, MarkdownArtifact>() to false
        val rec = slot.liveArtifacts[messageId]?.takeIf { it.latex == inputs.latex }
        val docKeys = if (rec != null) contentDocumentKeys(messageId, displayed) else null
        var needsCompile = false
        val out = LinkedHashMap<Int, MarkdownArtifact>()
        displayed.forEachIndexed { index, part ->
            val text = part.markdownSource()?.takeIf(String::isNotBlank) ?: return@forEachIndexed
            val existing = docKeys?.getOrNull(index)?.let { rec?.artifacts?.get(it) }
            val existingSource = existing?.sourceText
            if (existing != null && existingSource == text) {
                out[index] = existing
            } else if (existing != null && existingSource != null && text.startsWith(existingSource)) {
                out[index] = existing
                if (isLive) needsCompile = true
            } else {
                if (isLive) needsCompile = true
            }
        }
        return out to needsCompile
    }

    private fun nextStreamEpochLocked(slot: SessionSlot, docKey: String, latex: Boolean, text: String): Long {
        val key = "$docKey|$latex"
        val stamp = MonotonicTextStamps.lookup(text)
        val prev = slot.streamEpochs[key]
        val extends = prev != null && (
            (stamp != null && prev.chainId != 0L && stamp.chainId == prev.chainId && stamp.version >= prev.version) ||
                text.startsWith(prev.text)
            )
        val epoch = if (prev == null) 0L else if (extends) prev.epoch else prev.epoch + 1L
        slot.streamEpochs[key] = StreamEpoch(text, stamp?.chainId ?: 0L, stamp?.version ?: 0L, epoch)
        return epoch
    }

    private fun updateLivePresentedIdsLocked(
        slot: SessionSlot,
        page: PreparedChatContent,
        shown: PreparedChatContent,
        content: CachedContent,
        liveId: String?,
    ) {
        val displayedLive = shown.messages.lastOrNull()?.takeIf { it.id == liveId && it.parts.isNotEmpty() }
        if (displayedLive != null) slot.livePresentedIds.add(displayedLive.id)
        if (slot.livePresentedIds.any { it != liveId }) {
            val committedIds = page.messages.mapTo(HashSet(page.messages.size)) { it.id }
            val sourceIds = content.messages.mapTo(HashSet(content.messages.size)) { it.id }
            slot.livePresentedIds.retainAll { id -> id == liveId || (id in sourceIds && id !in committedIds) }
        }
    }

    private fun publishPagesLocked() {
        val snapshot = LinkedHashMap<String, PreparedChatContent>(slots.size)
        slots.forEach { (k, s) -> s.published?.let { snapshot[k] = it } }
        _pages.value = snapshot
    }

    private fun trimSlotsLocked(keepKey: String) {
        val iter = slots.entries.iterator()
        while (slots.size > maxSessions && iter.hasNext()) {
            val entry = iter.next()
            if (entry.key != keepKey) {
                entry.value.cancel()
                iter.remove()
            }
        }
    }

    private data class SettledSignature(
        val settled: List<ChatMessage>,
        val versions: Map<String, List<String>>,
        val inputs: MarkdownDisplayInputs,
        val hasOlder: Boolean,
        val newerCount: Int,
        val hasLive: Boolean,
    )

    private class TailSkinRecord {
        var raw: List<ChatMessagePart>? = null
        var parts: List<ChatMessagePart>? = null
        var effectiveDepth: Int = -1
        var scriptsStamp: String = ""
        var macroStamp: String = ""
    }

    private data class LiveArtifactRecord(
        val latex: Boolean,
        val artifacts: Map<String, MarkdownArtifact>,
    )

    private data class StreamEpoch(
        val text: String,
        val chainId: Long,
        val version: Long,
        val epoch: Long,
    )

    private data class TailWorkItem(
        val message: ChatMessage,
        val depth: Int,
        val effectiveDepth: Int,
        val isLive: Boolean,
        val inputs: MarkdownDisplayInputs,
        val initialSkinnedParts: List<ChatMessagePart>,
        val needsSkin: Boolean,
    )

    private class SessionSlot(val key: String) {
        var settled: PreparedChatContent? = null
        var published: PreparedChatContent? = null
        var lastRequest: PresentationRequest? = null
        var lastSettledSignature: SettledSignature? = null
        var settledJob: Job? = null
        var tailJob: Job? = null
        val tailChannel = Channel<PresentationRequest>(Channel.CONFLATED)
        val livePresentedIds = mutableSetOf<String>()
        val tailSkinRecords = HashMap<String, TailSkinRecord>()
        val tailDrafts = HashMap<String, Pair<Int, DisplayRegexDraft>>()
        val liveArtifacts = HashMap<String, LiveArtifactRecord>()
        val streamEpochs = HashMap<String, StreamEpoch>()

        fun cancel() {
            settledJob?.cancel()
            tailJob?.cancel()
            tailChannel.close()
        }
    }

    private fun canDeferLiveTailPublish(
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

    private companion object {
        const val DEFAULT_MAX_SESSIONS = 4
    }
}
