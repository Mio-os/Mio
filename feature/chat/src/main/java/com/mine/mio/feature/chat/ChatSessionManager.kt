package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowMode
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.SessionType
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.viewstate.SavedScrollRegistry
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

// 会话/消息列表状态管理：切壳与缓存、时间线重载、会话确保与 id 生成；不碰在飞生成态（叠加在宿主），
// messages 是供呈现读取的分页驻留窗口。
internal class ChatSessionManager(
    private val store: ChatTimelineStore,
    private val selection: ChatSelection,
    private val assistantRepo: com.mine.mio.core.domain.repository.AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val messageRepo: MessageRepository,
    private val greetings: ChatGreetingSeeder,
    private val savedScrolls: SavedScrollRegistry,
    private val skinSnapshots: DisplaySkinSnapshotStore,
    private val finalMarkdown: com.mine.mio.feature.chat.pipeline.FinalMarkdownCache,
    private val scope: CoroutineScope,
    private val sendCommands: com.mine.mio.core.domain.session.SessionSendCommands,
    internal val sessionDrafts: com.mine.mio.feature.chat.viewstate.SessionDraftStore =
        com.mine.mio.feature.chat.viewstate.SessionDraftStore(),
    private val scaffoldCaches: com.mine.mio.feature.chat.pipeline.ChatScaffoldCaches? = null,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val hotCacheTtlMs: Long = HOT_CACHE_TTL_MS,
) {
    private val _uiState: MutableStateFlow<ChatUiState> get() = store._uiState
    // deletedSessions = 已删会话墓碑（切会话收集器晚一拍写回草稿/缓存时的门卫）
    internal val deletedSessions = mutableSetOf<String>()
    // 会话维度滚动位置记忆：寄存体为进程级 SavedScrollRegistry（内存全量 + 磁盘只记最后所在会话），
    // 本类只在切壳两处通知「当前显示会话是谁」，读写面全在 MessageList。
    val sessionScrolls: SavedScrollStore get() = savedScrolls
    // 各会话最近一次与服务端同步的单调时间戳（ms）：与 cacheBySession 驱逐强联动，零无界泄漏；
    // 短窗（15s）内来回切换 0 HTTP 复用，超窗后立即展示内存占位并后台 SWR 校验，防跨端/漏 SSE 永久陈旧。
    private val syncedAtMs = HashMap<String, Long>()
    // 会话维度驻留快照（窗口 + 版本图 + 分页锚，见 SessionCache）：条目数与字节权重双上限，驱逐联动摘除同步戳。
    internal val cacheBySession = LruMap<String, SessionCache>(
        maxEntries = sessionCacheMax,
        maxWeightBytes = SESSION_CACHE_MAX_BYTES,
        weigh = { _, value ->
            512L + com.mine.mio.feature.chat.pipeline.estimateMessagesBytes(value.messages, value.versions)
        },
        onEvict = { evictedSid, _ -> syncedAtMs.remove(evictedSid) },
    )
    internal fun syncedCountForTest(): Int = syncedAtMs.size
    private var pageJob: Job? = null
    private val adjacent = AdjacentSessionPages(scope, ::prepareAdjacent)
    // Per-session 单调版本号 + conflated 串行重载协调器：彻底消灭并发 reload 的 stale-wins 与 switchSession 覆盖（C4）。
    private val sessionEpochs = mutableMapOf<String, Long>()
    private val reloadJobs = mutableMapOf<String, Job>()
    private val reloadDirty = mutableSetOf<String>()
    private val reloadWaiters = mutableMapOf<String, MutableList<CompletableDeferred<Unit>>>()

    private fun nextEpoch(sessionId: String): Long {
        val next = (sessionEpochs[sessionId] ?: 0L) + 1L
        sessionEpochs[sessionId] = next
        return next
    }

    // 新行 id = 纯 UUID v4。
    fun nextId() = UUID.randomUUID().toString()

    // 切换会话：立即切壳（sessionId + 用缓存占位），转场不等 DB 读；再异步读最新消息/版本覆盖。
    // null 态 = 真·懒创建空聊天页（对齐 ChatGPT / Claude / Gemini）：不提前写库、侧边栏不占空行，
    // 支持在空态预览角色卡开场白，仅在真正发出第一条消息时才落地真实会话。
    suspend fun switchSession(sid: String?, mainChat: Boolean) {
        cancelPage()
        // 切走前保存并立刻落盘旧会话草稿；再恢复新会话草稿（「新聊天」sid 为 null → 草稿回空）
        val oldSid = _uiState.value.sessionId
        if (!oldSid.isNullOrBlank() && oldSid !in deletedSessions) {
            sessionDrafts.set(oldSid, _uiState.value.draft)
            sessionDrafts.flush(oldSid)
        }
        if (sid.isNullOrBlank()) {
            store.applySessionSwitchPlaceholder(
                sessionId = null,
                placeholder = null,
                draft = if (oldSid == null) _uiState.value.draft else "",
                coldRestore = false,
                keepSentId = false,
            )
            greetings.onSessionChanged(null, empty = true)
            return
        }
        val draft = sessionDrafts[sid].orEmpty()
        // 当前显示会话已变 → 通知滚动寄存体（落盘判据「最后所在会话」随之切换；在飞写被取消，见其 KDoc）
        savedScrolls.switchTo(sid)
        // 立即用内存缓存或远端 L2 磁盘尾页 SWR 占位切壳，让转场在点击/冷启瞬间 0ms 亮屏、不等网络回包。
        val memCached = cacheBySession[sid]
        val placeholder = memCached
            ?: messageRepo.cachedTailWindow(sid)?.let(SessionCache::from)?.also { cacheBySession[sid] = it }
        val coldRestore = mainChat && selection.isStartupSession(sid)
        store.applySessionSwitchPlaceholder(
            sessionId = sid,
            placeholder = placeholder,
            draft = draft,
            coldRestore = coldRestore,
            keepSentId = oldSid == sid,
        )
        val saved = savedScrolls[sid]
        val anchorCovered = saved == null ||
            saved.anchorId.isEmpty() ||
            (memCached != null && saved.dataIndexOf(memCached.messages) != null)
        // 热内存缓存命中且处于短鲜活窗内（默认 15s）且锚点在窗内：直接 0ms 复用、跳过冗余拉窗；
        // 超出鲜活窗后已由上方 placeholder 0ms 先行亮屏，继续静默执行后台 SWR 校验，防止漏 SSE 或跨端编辑导致永久陈旧。
        val lastSynced = syncedAtMs[sid]
        val hotFresh = lastSynced != null && (nowMs() - lastSynced) in 0L..hotCacheTtlMs
        if (memCached != null && hotFresh && anchorCovered) {
            greetings.onSessionChanged(sid, empty = !memCached.paged && memCached.messages.isEmpty())
            return
        }
        val switchEpoch = nextEpoch(sid)
        val request = placeholder?.refreshRequest() ?: TimelineWindowRequest(
            anchorId = saved?.anchorId?.takeIf(String::isNotBlank),
            lastId = saved?.lastVisibleId,
            fallbackId = saved?.previousId,
        )
        val window = try {
            messageRepo.getWindow(sid, request)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            if (placeholder != null) {
                com.mine.mio.core.model.log.MineLog.w("ChatSessionManager", "远端拉窗失败，保留 SWR 缓存视图: $sid", error)
                return
            }
            store.clearSessionLoading(sid)
            throw error
        }
        val cache = SessionCache.from(window, preserveReadRange = placeholder?.keepReadRange == true)
        prepare(sid, cache)
        // 若期间已有更新的 reload/switch 落位，不拿旧回包倒灌覆盖（C4）。
        if (sessionEpochs[sid] != switchEpoch) return
        if (_uiState.value.sessionId == sid) {
            if (saved != null && saved.anchorId.isNotEmpty() && window.restoredAnchorId != saved.anchorId &&
                saved.dataIndexOf(cache.messages) == null
            ) {
                savedScrolls[sid] = window.restoredAnchorId?.let {
                    com.mine.mio.feature.chat.viewstate.SavedScroll(it, 0)
                } ?: com.mine.mio.feature.chat.viewstate.SavedScroll.Bottom
            }
            if (cache != placeholder) {
                cacheBySession[sid] = cache
                store.applyWindow(sid, cache)
            }
            if (cacheBySession.containsKey(sid)) {
                syncedAtMs[sid] = nowMs()
            }
            greetings.onSessionChanged(sid, empty = !cache.paged && cache.messages.isEmpty())
        }
    }

    // 抽屉收起期间后台预取目标会话：写缓存、升皮肤快照并预热首屏可见区 Markdown，零 UI 重组。
    suspend fun prefetch(
        sid: String,
        markdownEnabled: Boolean,
        latexEnabled: Boolean,
        skin: com.mine.mio.feature.chat.pipeline.DisplaySkinHandle?,
    ) {
        if (sid.isBlank() || sid in deletedSessions) return
        val startGen = selection.backendGeneration.value
        val startEpoch = sessionEpochs[sid]
        val saved = savedScrolls[sid]
        val existing = cacheBySession[sid]
        val cache = existing ?: run {
            val request = TimelineWindowRequest(
                anchorId = saved?.anchorId?.takeIf(String::isNotBlank),
                lastId = saved?.lastVisibleId,
                fallbackId = saved?.previousId,
            )
            SessionCache.from(messageRepo.getWindow(sid, request)).also { loaded ->
                prepare(sid, loaded)
                if (selection.backendGeneration.value != startGen ||
                    sid in deletedSessions ||
                    sessionEpochs[sid] != startEpoch ||
                    cacheBySession[sid] != null
                ) {
                    return
                }
                cacheBySession[sid] = loaded
                if (cacheBySession.containsKey(sid)) syncedAtMs[sid] = nowMs()
            }
        }
        if (selection.backendGeneration.value != startGen) return
        if ((markdownEnabled || skin?.scripts?.isNotEmpty() == true) && cache.messages.isNotEmpty()) {
            val range = com.mine.mio.feature.chat.pipeline.firstPreparedRange(cache.messages, saved)
            if (!range.isEmpty()) {
                val inputs = com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs(
                    latex = latexEnabled,
                    skin = skin,
                    macro = null,
                    markdown = markdownEnabled,
                )
                finalMarkdown.warmWith(sid, cache.messages, range.reversed(), inputs, cache.newerCount)
            }
        }
    }

    // 同一视口内的重载保留已载两端；按会话串行合并 latest-wins，任何并发触发只让最新快照胜出（C4）。
    fun invalidateCache(sessionId: String) {
        cacheBySession.remove(sessionId)
        syncedAtMs.remove(sessionId)
    }

    fun onTrimMemory(level: Int) {
        val activeSid = _uiState.value.sessionId
        when {
            level >= com.mine.mio.feature.chat.pipeline.CHAT_TRIM_MEMORY_BACKGROUND -> {
                cacheBySession.retainOnly(activeSid)
            }
            level >= com.mine.mio.feature.chat.pipeline.CHAT_TRIM_MEMORY_UI_HIDDEN -> {
                cacheBySession.trimToFraction(0.25f, keepKey = activeSid)
            }
        }
    }

    suspend fun reload(sessionId: String) {
        if (_uiState.value.sessionId == sessionId) cancelPage()
        val waiter = CompletableDeferred<Unit>()
        reloadDirty.add(sessionId)
        reloadWaiters.getOrPut(sessionId) { mutableListOf() }.add(waiter)
        if (reloadJobs[sessionId]?.isActive != true) {
            reloadJobs[sessionId] = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                runReloadLoop(sessionId)
            }
        }
        waiter.await()
    }

    private suspend fun runReloadLoop(sessionId: String) {
        val myJob = currentCoroutineContext().job
        try {
            while (reloadDirty.remove(sessionId)) {
                val batchWaiters = reloadWaiters.remove(sessionId).orEmpty()
                val epoch = nextEpoch(sessionId)
                try {
                    val current = cacheBySession[sessionId]
                    val request = current?.refreshRequest() ?: TimelineWindowRequest()
                    val cache = SessionCache.from(
                        messageRepo.getWindow(sessionId, request),
                        preserveReadRange = current?.keepReadRange == true,
                    )
                    prepare(sessionId, cache)
                    if (sessionEpochs[sessionId] == epoch && sessionId !in deletedSessions) {
                        cacheBySession[sessionId] = cache
                        if (cacheBySession.containsKey(sessionId)) syncedAtMs[sessionId] = nowMs()
                        store.applyWindow(sessionId, cache)
                    }
                    batchWaiters.forEach { it.complete(Unit) }
                } catch (cancel: CancellationException) {
                    batchWaiters.forEach { it.cancel(cancel) }
                    throw cancel
                } catch (error: Throwable) {
                    batchWaiters.forEach { it.completeExceptionally(error) }
                }
            }
        } finally {
            // 仅当槽位仍指向自身协程时清理/续跑，防旧节点被取消协程误删新节点已挂起的 reloadJob。
            if (reloadJobs[sessionId] === myJob) {
                reloadJobs.remove(sessionId)
                if (sessionId in reloadDirty && reloadWaiters[sessionId]?.isNotEmpty() == true) {
                    reloadJobs[sessionId] = scope.launch { runReloadLoop(sessionId) }
                }
            }
        }
    }

    private suspend fun prepare(sid: String, cache: SessionCache) {
        skinSnapshots.promote(sid, cache.messages)
    }

    // 单轨原位升格：收到服务端/内核权威终态消息时直接同步落入单源 Store 与窗口缓存，跳过收尾 HTTP reload，
    // 同时推进 epoch 防止更早发起的在途 reload 回包倒灌覆盖新终态。
    fun commitLiveReply(
        sessionId: String,
        message: ChatMessage,
        slotVersions: List<String>? = null,
    ): Boolean {
        if (sessionId in deletedSessions) return true
        nextEpoch(sessionId)
        val committed = store.commitReply(sessionId, message, slotVersions, baseCache = cacheBySession[sessionId])
            ?: return false
        cacheBySession[sessionId] = committed
        if (cacheBySession.containsKey(sessionId)) syncedAtMs[sessionId] = nowMs()
        return true
    }

    fun commitUserMessage(
        sessionId: String,
        message: ChatMessage,
        slotVersions: List<String>? = null,
    ): Boolean {
        if (sessionId in deletedSessions) return true
        nextEpoch(sessionId)
        val committed = store.commitUserMessage(sessionId, message, slotVersions, baseCache = cacheBySession[sessionId])
            ?: return false
        cacheBySession[sessionId] = committed
        if (cacheBySession.containsKey(sessionId)) syncedAtMs[sessionId] = nowMs()
        return true
    }

    private fun edge(sid: String, cache: SessionCache, older: Boolean): SessionPageEdge? {
        if (older && !cache.hasOlder || !older && cache.newerCount == 0) return null
        val message = if (older) cache.messages.firstOrNull() else cache.messages.lastOrNull()
        return message?.let { SessionPageEdge(sid, it.id, older) }
    }

    fun warmPages(olderFirst: Boolean) {
        val sid = _uiState.value.sessionId ?: return
        val cache = cacheBySession[sid] ?: return
        adjacent.warm(edge(sid, cache, olderFirst), edge(sid, cache, !olderFirst))
    }

    private suspend fun prepareAdjacent(edge: SessionPageEdge): TimelineWindow? {
        val mode = if (edge.older) TimelineWindowMode.Before else TimelineWindowMode.After
        val page = messageRepo.getWindow(edge.session, TimelineWindowRequest(edge.message, mode))
        if (page.restoredAnchorId != edge.message) return null
        val messages = page.timeline.messages
        skinSnapshots.promote(edge.session, messages)
        val tail = if (edge.older) cacheBySession[edge.session]?.let { it.messages.size + it.newerCount } ?: 0 else page.newerCount
        val prioritized = if (edge.older) messages.asReversed() else messages
        finalMarkdown.warm(edge.session, prioritized) { index ->
            tail + if (edge.older) index else messages.lastIndex - index
        }
        return page
    }

    suspend fun loadPage(older: Boolean) {
        val sid = _uiState.value.sessionId ?: return
        val current = cacheBySession[sid] ?: return
        if (pageJob != null) return
        val target = edge(sid, current, older) ?: return
        val job = currentCoroutineContext().job
        pageJob = job
        store.setLoadingOlder(sid, older)
        try {
            val page = adjacent.request(target).await() ?: return
            if (_uiState.value.sessionId == sid && cacheBySession[sid] === current) {
                val next = current.withPage(page, older)
                cacheBySession[sid] = next
                store.applyWindow(sid, next)
            }
        } finally {
            if (pageJob === job) {
                adjacent.forget(target)
                pageJob = null
                store.setLoadingOlder(sid, false)
            }
        }
    }

    fun cancelPage() {
        pageJob?.cancel()
        pageJob = null
        adjacent.clear()
        store.setLoadingOlder(_uiState.value.sessionId, false)
    }

    suspend fun jumpToLatest(sid: String? = _uiState.value.sessionId) {
        if (sid == null || _uiState.value.sessionId != sid) return
        val current = cacheBySession[sid] ?: return
        if (current.newerCount == 0) return
        cancelPage()
        val startGen = selection.backendGeneration.value
        val jumpEpoch = nextEpoch(sid)
        val cache = SessionCache.from(messageRepo.getWindow(sid, TimelineWindowRequest()))
        prepare(sid, cache)
        if (selection.backendGeneration.value != startGen ||
            sessionEpochs[sid] != jumpEpoch ||
            sid in deletedSessions ||
            _uiState.value.sessionId != sid
        ) {
            return
        }
        cacheBySession[sid] = cache
        if (cacheBySession.containsKey(sid)) syncedAtMs[sid] = nowMs()
        store.applyWindow(sid, cache)
    }

    // 切节点全量清场：停掉旧节点在飞翻页与重载，先将旧节点待落盘草稿/滚动位刷回旧桶，再切至新节点桶（绝不删旧节点磁盘草稿）。
    fun resetForBackendSwitch(nextNodeId: String = selection.activeNodeId.value) {
        cancelPage()
        reloadJobs.values.forEach { it.cancel() }
        reloadJobs.clear()
        reloadDirty.clear()
        reloadWaiters.values.flatten().forEach { it.cancel() }
        reloadWaiters.clear()
        sessionEpochs.clear()
        cacheBySession.clear()
        syncedAtMs.clear()
        sessionDrafts.switchNode(nextNodeId)
        savedScrolls.switchNode(nextNodeId)
        scaffoldCaches?.clear()
        skinSnapshots.resetForNodeSwitch()
        deletedSessions.clear()
        store.clearAll()
    }

    // 首发收养新会话：立即置 sessionId 并用乐观现场覆盖消息列表 + 种入切换缓存——
    // 防在飞 switchSession(null) 的迟到清屏抹掉乐观气泡，且随后的切壳命中缓存占位、转场零闪变。
    fun adoptSession(sessionId: String, optimistic: List<ChatMessage>) {
        // 与 switchSession 同理：新聊天槽位 → 真实会话的切壳也要通知寄存体（否则新会话期间滚动位置不落盘）
        savedScrolls.switchTo(sessionId)
        val adopted = store.adoptNullSession(sessionId, optimistic)
        val ids = adopted.mapTo(HashSet()) { it.id }
        // 新会话首发：链才两三条，未分页态（链长过一页时 toCache 会自己开始分页）
        cacheBySession[sessionId] = SessionCache(
            messages = adopted,
            versions = _uiState.value.versions.filterKeys { it in ids },
        )
        if (cacheBySession.containsKey(sessionId)) syncedAtMs[sessionId] = nowMs()
    }
    private companion object {
        // 驻留快照缓存上限（条目数 + 12 MiB 字节预算双控）；短窗鲜活 TTL 15s，超窗静默后台 SWR。
        const val sessionCacheMax = 12
        const val SESSION_CACHE_MAX_BYTES = 12L * 1024 * 1024
        const val HOT_CACHE_TTL_MS = 15_000L
    }
}
