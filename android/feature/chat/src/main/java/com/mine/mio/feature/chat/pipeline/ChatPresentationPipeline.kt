package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.contentui.ContentPreparationDispatcher
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.prepareStreamingMarkdownArtifact
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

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
    private val maxWeightBytes: Long = DEFAULT_MAX_WEIGHT_BYTES,
    private val hasUnpreparedContent: ((ChatMessage) -> Boolean)? = null,
    private val preheatContent: (suspend (ChatMessage) -> Unit)? = null,
    private val compileStreamingMarkdown: suspend (
        docKey: String,
        text: String,
        latex: Boolean,
        epoch: Long,
    ) -> MarkdownArtifact = ::prepareStreamingMarkdownArtifact,
) {
    private val lock = Any()
    private val slots = LinkedHashMap<String, SessionSlot>(maxSessions + 1, 0.75f, true)
    private var nextPublishRevision: Long = 1L
    private val _pages = MutableStateFlow<Map<String, PreparedChatContent>>(emptyMap())
    val pages: StateFlow<Map<String, PreparedChatContent>> = _pages.asStateFlow()
    private val _clearRevision = MutableStateFlow(0L)
    val clearRevision: StateFlow<Long> = _clearRevision.asStateFlow()

    fun current(sessionId: String?): PreparedChatContent? = _pages.value[sessionId.orEmpty()]

    internal fun streamEpochCountForTest(sessionId: String?): Int =
        synchronized(lock) { slots[sessionId.orEmpty()]?.streamEpochs?.size ?: 0 }

    internal fun slotCountForTest(): Int = synchronized(lock) { slots.size }

    internal fun estimatedWeightBytesForTest(): Long =
        synchronized(lock) { slots.values.sumOf(SessionSlot::cachedWeightBytes) }

    internal var weightRecomputeCountForTest: Int = 0
        private set

    fun submit(request: PresentationRequest): PreparedChatContent? = tracePipelineSection("MioChatPipeline") {
        val key = request.sessionId.orEmpty()
        synchronized(lock) {
            val existing = slots[key]
            if (existing != null &&
                samePresentationRequest(existing.lastRequest, request) &&
                existing.published != null &&
                !existing.settledFallback
            ) {
                return@tracePipelineSection existing.published
            }
            val created = existing == null
            val slot = existing ?: SessionSlot(key).also { slots[key] = it }
            val evicted = if (created) trimSlotsLocked(keepKey = key) else false
            slot.lastRequest = request
            val source = request.content.messages
            val hasSkin = request.inputs.skin?.scripts?.isNotEmpty() == true
            val useMarkdownCache = cache != null && request.inputs.markdown
            val needsImageSizes = !useMarkdownCache && media != null && source.any { it.hasUnpreparedSentImage(emptyMap()) }
            val needsContentPreheat = hasUnpreparedContent != null && source.any(hasUnpreparedContent)
            val needsSettledPipeline = useMarkdownCache || hasSkin || needsImageSizes || needsContentPreheat
            if (!needsSettledPipeline) {
                val direct = PreparedChatContent(source, request.content.versions, emptyMap(), request.hasOlder, request.newerCount)
                slot.settledGeneration++
                slot.settled = direct
                slot.lastSettledSignature = null
                slot.settledFallback = false
                slot.settledJob?.cancel()
                slot.settledJob = null
                val visibleIds = source.mapTo(HashSet(source.size)) { it.id }
                slot.pruneToVisibleIds(visibleIds)
                val published = stampRevisionLocked(slot.buildPublishedLocked(direct, null, request.inputs).first)
                slot.published = published
                refreshSlotWeightLocked(slot)
                trimSlotsLocked(keepKey = key)
                publishPagesLocked()
                return@tracePipelineSection published
            } else {
                val live = source.lastOrNull()?.takeIf { it.id == request.content.liveReplyId && request.newerCount == 0 }
                // 使用 subList 视图替代 dropLast(1)，避免每次流式吐字在主线程拷贝分配 ArrayList(N-1)。
                val settled = if (live == null) source else source.subList(0, source.size - 1)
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
                    if (!sameSettledSignature(slot.lastSettledSignature, sig)) {
                        val settledSnapshot = if (live == null) source else ArrayList(settled)
                        val committedSig = sig.copy(settled = settledSnapshot)
                        val gen = ++slot.settledGeneration
                        slot.lastSettledSignature = committedSig
                        slot.settledFallback = false
                        slot.settledJob?.cancel()
                        slot.settledJob = scope.launch {
                            runSettledWorker(slot, request, settledSnapshot, live != null, useMarkdownCache, hasSkin, committedSig, gen)
                        }
                    }
                }
                val page = slot.settled ?: run {
                    if (evicted) publishPagesLocked()
                    return@tracePipelineSection null
                }
                val rawShown = page.withPresentedTail(
                    request.content, live?.id, slot.livePresentedIds, waitForSentImages = media != null,
                )
                slot.updateLivePresentedIdsLocked(page, rawShown, request.content, live?.id)
                return@tracePipelineSection publishOrDeferTailLocked(slot, request, rawShown, live?.id, forcePublish = evicted)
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

    fun onTrimMemory(level: Int, activeSessionKey: String? = null) {
        synchronized(lock) {
            val keep = activeSessionKey.orEmpty()
            // 仅在进程退入后台 LRU（TRIM_MEMORY_BACKGROUND）时裁剪非活跃会话槽；
            // 短时切应用（UI_HIDDEN）保留已预处理文本缓存，避免切回即冷重载。
            val evicted = if (level >= CHAT_TRIM_MEMORY_BACKGROUND) {
                evictAllExceptLocked(keepKey = keep)
            } else {
                false
            }
            if (evicted) publishPagesLocked()
        }
    }

    private suspend fun runSettledWorker(
        slot: SessionSlot,
        request: PresentationRequest,
        settled: List<ChatMessage>,
        hasLive: Boolean,
        useMarkdownCache: Boolean,
        hasSkin: Boolean,
        sig: SettledSignature,
        gen: Long,
    ) {
        val currentSettled = synchronized(lock) { slot.settled }
        val ready = currentSettled?.bodies.orEmpty().toMutableMap()
        ready.keys.retainAll(settled.mapTo(mutableSetOf()) { it.id })
        val imageSizes = currentSettled?.sentImageSizes.orEmpty().toMutableMap()
        val lookedUpImages = currentSettled?.lookedUpImageRefs.orEmpty().toMutableSet()
        val cacheSession = request.sessionId.orEmpty()
        suspend fun prepare(indices: Iterable<Int>) {
            if (media != null) {
                val batchSeen = HashSet(lookedUpImages)
                val references = sentImageReferences(settled, indices, batchSeen)
                if (references.isNotEmpty()) imageSizes.putAll(media.savedImageSizes(references))
                lookedUpImages.addAll(references)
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
        try {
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
                commitSettled(slot, initial, sig, gen)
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
            commitSettled(slot, full, sig, gen)
            val stillCurrent = synchronized(lock) { slots[slot.key] === slot && slot.settledGeneration == gen }
            if (stillCurrent && useMarkdownCache && cacheSession.isNotBlank()) {
                cache?.reportDiskUsage(cacheSession, if (firstRange != null) "restore" else "window")
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            MineLog.w(TAG, "定稿消息预处理失败，回退原文并允许重试: sid=${cacheSession.takeLast(6)}", error)
            handleSettledWorkerFailure(slot, request, settled, sig, gen, ready, imageSizes, lookedUpImages)
        }
    }

    private fun commitSettled(slot: SessionSlot, page: PreparedChatContent, sig: SettledSignature, gen: Long) {
        synchronized(lock) {
            if (slots[slot.key] !== slot) return
            if (slot.settledGeneration != gen || slot.lastSettledSignature != sig) return
            slot.settledFallback = false
            slot.settled = page
            val req = slot.lastRequest ?: return
            val source = req.content.messages
            val live = source.lastOrNull()?.takeIf { it.id == req.content.liveReplyId && req.newerCount == 0 }
            val rawShown = page.withPresentedTail(req.content, live?.id, slot.livePresentedIds, waitForSentImages = media != null)
            val visibleIds = rawShown.messages.mapTo(HashSet(rawShown.messages.size + 1)) { it.id }
            if (live != null) visibleIds.add(live.id)
            slot.pruneToVisibleIds(visibleIds)
            slot.updateLivePresentedIdsLocked(page, rawShown, req.content, live?.id)
            refreshSlotWeightLocked(slot)
            val evicted = trimSlotsLocked(keepKey = slot.key)
            publishOrDeferTailLocked(slot, req, rawShown, live?.id, forcePublish = evicted)
        }
    }

    private fun handleSettledWorkerFailure(
        slot: SessionSlot,
        request: PresentationRequest,
        settled: List<ChatMessage>,
        sig: SettledSignature,
        gen: Long,
        ready: Map<String, PreparedMessage>,
        imageSizes: Map<String, MediaImageSize>,
        lookedUpImages: Set<String>,
    ) {
        synchronized(lock) {
            if (slots[slot.key] !== slot) return
            if (slot.settledGeneration != gen || slot.lastSettledSignature != sig) return
            slot.lastSettledSignature = null
            slot.settledFallback = true
            val fallback = PreparedChatContent(
                messages = settled,
                versions = request.content.versions,
                bodies = ready.toMap(),
                hasOlder = request.hasOlder,
                newerCount = request.newerCount,
                sentImageSizes = imageSizes.toMap(),
                lookedUpImageRefs = lookedUpImages.toSet(),
            )
            slot.settled = fallback
            val req = slot.lastRequest ?: request
            val source = req.content.messages
            val live = source.lastOrNull()?.takeIf { it.id == req.content.liveReplyId && req.newerCount == 0 }
            val rawShown = fallback.withPresentedTail(
                req.content, live?.id, slot.livePresentedIds, waitForSentImages = false,
            )
            slot.updateLivePresentedIdsLocked(fallback, rawShown, req.content, live?.id)
            val (shown, _) = slot.buildPublishedLocked(rawShown, live?.id, req.inputs)
            slot.published = stampRevisionLocked(shown)
            refreshSlotWeightLocked(slot)
            publishPagesLocked()
        }
    }

    private fun publishOrDeferTailLocked(
        slot: SessionSlot,
        request: PresentationRequest,
        rawShown: PreparedChatContent,
        liveId: String?,
        forcePublish: Boolean = false,
    ): PreparedChatContent {
        val (shown, needsTailWork) = slot.buildPublishedLocked(rawShown, liveId, request.inputs)
        val previous = slot.published
        // 流式吐字稳态增量与首字编译均走单次提交：待 tailWorker 编出新 MarkdownArtifact 后一次发布，
        // 消除每 16ms 先推「新字 + 旧成品」再推「新字 + 新成品」的双重重组，也消灭首字 preparedArtifact=null 的二次解析与闪烁。
        val deferLivePublish = needsTailWork && liveId != null && previous != null &&
            canDeferLiveTailPublish(previous, shown, liveId)
        if (!deferLivePublish) {
            slot.published = stampRevisionLocked(shown)
            refreshSlotWeightLocked(slot)
            publishPagesLocked()
        } else if (forcePublish) {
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
                try {
                    runTailPass(slot, trigger)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    MineLog.w(TAG, "流式尾条加工失败，回退直出原文: sid=${slot.key.takeLast(6)}", error)
                    fallbackPublishRawShown(slot, trigger)
                }
            }
        }
    }

    private fun fallbackPublishRawShown(slot: SessionSlot, trigger: PresentationRequest) {
        synchronized(lock) {
            if (slots[slot.key] !== slot) return
            val req = slot.lastRequest ?: trigger
            val page = slot.settled ?: return
            val live = req.content.messages.lastOrNull()?.takeIf { it.id == req.content.liveReplyId && req.newerCount == 0 }
            val rawShown = page.withPresentedTail(
                req.content, live?.id, slot.livePresentedIds, waitForSentImages = media != null,
            )
            slot.published = stampRevisionLocked(rawShown)
            refreshSlotWeightLocked(slot)
            trimSlotsLocked(keepKey = slot.key)
            publishPagesLocked()
        }
    }

    private suspend fun runTailPass(slot: SessionSlot, trigger: PresentationRequest) {
        val work = synchronized(lock) {
            if (slots[slot.key] !== slot) return
            val req = slot.lastRequest ?: trigger
            val page = slot.settled ?: return
            val live = req.content.messages.lastOrNull()?.takeIf { it.id == req.content.liveReplyId && req.newerCount == 0 }
            val rawShown = page.withPresentedTail(req.content, live?.id, slot.livePresentedIds, waitForSentImages = media != null)
            val pending = slot.collectTailWorkLocked(rawShown, live?.id, req.inputs)
            if (pending.isEmpty()) {
                val (shown, _) = slot.buildPublishedLocked(rawShown, live?.id, req.inputs)
                if (slot.published != shown) {
                    slot.published = stampRevisionLocked(shown)
                    refreshSlotWeightLocked(slot)
                    trimSlotsLocked(keepKey = slot.key)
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
                    val epoch = synchronized(lock) { slot.nextStreamEpochLocked(item.message.id, docKey, inputs.latex, text) }
                    compiled[docKey] = compileStreamingMarkdown(docKey, text, inputs.latex, epoch)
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
            slot.pruneToVisibleIds(visibleIds)
            val (shown, needsMore) = slot.buildPublishedLocked(rawShown, live?.id, req.inputs)
            slot.published = stampRevisionLocked(shown)
            refreshSlotWeightLocked(slot)
            trimSlotsLocked(keepKey = slot.key)
            publishPagesLocked()
            if (needsMore) slot.tailChannel.trySend(req)
        }
    }

    private fun stampRevisionLocked(content: PreparedChatContent): PreparedChatContent =
        content.copy(revision = nextPublishRevision++)

    private fun publishPagesLocked() {
        val snapshot = LinkedHashMap<String, PreparedChatContent>(slots.size)
        slots.forEach { (k, s) -> s.published?.let { snapshot[k] = it } }
        _pages.value = snapshot
    }

    private fun refreshSlotWeightLocked(slot: SessionSlot) {
        weightRecomputeCountForTest++
        slot.refreshWeightLocked()
    }

    private fun trimSlotsLocked(keepKey: String, weightLimitBytes: Long = maxWeightBytes): Boolean {
        var totalWeight = 0L
        for (slot in slots.values) totalWeight += slot.cachedWeightBytes
        var evicted = false
        val iter = slots.entries.iterator()
        while ((slots.size > maxSessions || totalWeight > weightLimitBytes) && iter.hasNext()) {
            val entry = iter.next()
            if (entry.key != keepKey) {
                totalWeight -= entry.value.cachedWeightBytes
                entry.value.cancel()
                iter.remove()
                evicted = true
            }
        }
        return evicted
    }

    private fun evictAllExceptLocked(keepKey: String): Boolean {
        var evicted = false
        val iter = slots.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key != keepKey) {
                entry.value.cancel()
                iter.remove()
                evicted = true
            }
        }
        return evicted
    }

    private companion object {
        const val TAG = "ChatPresentationPipeline"
        // 条目数上限 12，同时受 16 MiB 字节权重上限约束并响应 onTrimMemory，兼顾短会话热命中与长会话防 OOM/GC 抖动。
        const val DEFAULT_MAX_SESSIONS = 12
        const val DEFAULT_MAX_WEIGHT_BYTES = 16L * 1024 * 1024
    }
}

private inline fun <T> tracePipelineSection(name: String, block: () -> T): T {
    val active = try {
        android.os.Trace.isEnabled()
    } catch (_: Throwable) {
        false
    }
    if (active) android.os.Trace.beginSection(name)
    return try {
        block()
    } finally {
        if (active) android.os.Trace.endSection()
    }
}

private fun samePresentationRequest(prev: PresentationRequest?, next: PresentationRequest): Boolean {
    if (prev == null) return false
    if (prev === next) return true
    if (prev.sessionId != next.sessionId ||
        prev.generating != next.generating ||
        prev.cold != next.cold ||
        prev.loading != next.loading ||
        prev.hasOlder != next.hasOlder ||
        prev.newerCount != next.newerCount ||
        prev.saved != next.saved ||
        prev.inputs != next.inputs
    ) return false
    val pc = prev.content
    val nc = next.content
    if (pc.liveReplyId != nc.liveReplyId) return false
    if (pc.messages === nc.messages && pc.versions === nc.versions) return true
    return pc == nc
}

private fun sameSettledSignature(prev: SettledSignature?, next: SettledSignature): Boolean {
    if (prev == null) return false
    if (prev === next) return true
    if (prev.hasOlder != next.hasOlder ||
        prev.newerCount != next.newerCount ||
        prev.hasLive != next.hasLive ||
        prev.inputs != next.inputs ||
        prev.settled.size != next.settled.size
    ) return false
    if (prev.versions !== next.versions && prev.versions != next.versions) return false
    val pm = prev.settled
    val nm = next.settled
    if (pm === nm) return true
    for (i in pm.indices) {
        val a = pm[i]
        val b = nm[i]
        if (a !== b && a != b) return false
    }
    return true
}
