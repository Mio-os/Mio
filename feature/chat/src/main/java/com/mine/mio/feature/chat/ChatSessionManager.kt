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
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.SavedScrollRegistry
import com.mine.mio.feature.chat.message.SavedScrollStore
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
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
    private val _uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val assistantRepo: com.mine.mio.core.domain.repository.AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val messageRepo: MessageRepository,
    private val greetings: ChatGreetingSeeder,
    private val savedScrolls: SavedScrollRegistry,
    private val skinSnapshots: DisplaySkinSnapshotStore,
    private val finalMarkdown: com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache,
    private val richPreheat: RichContentPreheat,
    private val scope: CoroutineScope,
    private val sendCommands: com.mine.mio.core.domain.session.SessionSendCommands,
    private val liveFor: (String) -> LiveGeneration? = { null },
    internal val sessionDrafts: com.mine.mio.feature.chat.viewstate.SessionDraftStore =
        com.mine.mio.feature.chat.viewstate.SessionDraftStore(),
) {
    // deletedSessions = 已删会话墓碑（切会话收集器晚一拍写回草稿/缓存时的门卫）
    internal val deletedSessions = mutableSetOf<String>()
    // 会话维度滚动位置记忆：寄存体为进程级 SavedScrollRegistry（内存全量 + 磁盘只记最后所在会话），
    // 本类只在切壳两处通知「当前显示会话是谁」，读写面全在 MessageList。
    val sessionScrolls: SavedScrollStore get() = savedScrolls
    // 会话维度驻留快照（窗口 + 版本图 + 分页锚，见 SessionCache）：切换时用缓存占位立刻切壳、
    // 转场不等 DB 读，再异步读最新覆盖；LruMap 有界（帽见 sessionCacheMax）。
    internal val cacheBySession = LruMap<String, SessionCache>(sessionCacheMax)
    internal var homeDeparture: com.mine.mio.feature.chat.component.HomeChatWindow.Window? = null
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
    suspend fun createNewSession(assistant: Assistant): ChatSession {
        val draft = selection.draftWorkspace.value
        val session = sendCommands.create(com.mine.mio.core.domain.session.NewChat(
            assistant.id, "", draft,
        ))
        selection.draftWorkspace.compareAndSet(draft, null)
        return session
    }
    // 切换会话：立即切壳（sessionId + 用缓存占位），转场不等 DB 读；再异步读最新消息/版本覆盖。
    suspend fun switchSession(sid: String?, mainChat: Boolean) {
        if (homeDeparture?.session != sid) homeDeparture = null
        cancelPage()
        // null 态 = 立即建行选中（新聊天从此是真会话）；助手未就绪（清库首启播种中）也必须清掉悬空旧 sessionId。
        if (sid.isNullOrBlank()) {
            val aid = selection.currentAssistantId.value
            val created = if (aid.isNotBlank()) assistantRepo.getById(aid)?.let { createNewSession(it) } else null
            if (created != null) {
                selection.selectSession(created.id)
            } else {
                _uiState.update {
                    it.copy(
                        sessionId = null, coldSessionRestore = false, sentMessageId = null,
                        messages = emptyList(), versions = emptyMap(),
                        hasOlder = false, newerCount = 0, loadingOlder = false, sessionLoading = false,
                    )
                }
            }
            return
        }
        // 切走前保存并立刻落盘旧会话草稿；再恢复新会话草稿（「新聊天」sid 为 null → 草稿回空）
        val oldSid = _uiState.value.sessionId
        if (!oldSid.isNullOrBlank() && oldSid !in deletedSessions) {
            sessionDrafts.set(oldSid, _uiState.value.draft)
            sessionDrafts.flush(oldSid)
        }
        val draft = sid?.let { sessionDrafts[it] }.orEmpty()
        // 当前显示会话已变 → 通知滚动寄存体（落盘判据「最后所在会话」随之切换；在飞写被取消，见其 KDoc）
        savedScrolls.switchTo(sid)
        // 立即用缓存占位切壳（无缓存则空），让 AnimatedContent 转场在点击瞬间就启动、不等 Room 读。
        // 无缓存且非新聊天 ⇒ sessionLoading 置 true（消息区骨架屏判据，方案 A）
        val placeholder = sid?.let { cacheBySession[it] }
        val coldRestore = mainChat && selection.isStartupSession(sid)
        _uiState.update {
            it.copy(
                sessionId = sid,
                coldSessionRestore = coldRestore,
                sentMessageId = it.sentMessageId.takeIf { oldSid == sid },
                draft = draft,
                attachments = emptyList(),
                messages = placeholder?.messages ?: emptyList(),
                versions = placeholder?.versions ?: emptyMap(),
                hasOlder = placeholder?.hasOlder == true,
                newerCount = placeholder?.newerCount ?: 0,
                loadingOlder = false,
                sessionLoading = sid != null && placeholder == null,
            )
        }
        val switchEpoch = nextEpoch(sid)
        val saved = savedScrolls[sid]
        val request = placeholder?.refreshRequest() ?: TimelineWindowRequest(
            anchorId = saved?.anchorId?.takeIf(String::isNotBlank),
            lastId = saved?.lastVisibleId,
            fallbackId = saved?.previousId,
        )
        val window = messageRepo.getWindow(sid, request)
        val cache = SessionCache.from(window)
        prepare(sid, cache)
        // 若期间已有更新的 reload/switch 落位，不拿旧回包倒灌覆盖（C4）。
        if (sessionEpochs[sid] != switchEpoch) return
        if (_uiState.value.sessionId == sid) {
            if (saved != null && saved.anchorId.isNotEmpty() && window.restoredAnchorId != saved.anchorId &&
                saved.dataIndexOf(cache.messages) == null
            ) {
                savedScrolls[sid] = window.restoredAnchorId?.let {
                    com.mine.mio.feature.chat.message.SavedScroll(it, 0)
                } ?: com.mine.mio.feature.chat.message.SavedScroll.Bottom
            }
            if (cache != placeholder) {
                cacheBySession[sid] = cache
                publish(cache)
            }
            greetings.onSessionChanged(sid, empty = !cache.paged && cache.messages.isEmpty())
        }
    }

    // 抽屉收起期间后台预取目标会话：写缓存、升皮肤快照并预热首屏可见区 Markdown，零 UI 重组。
    suspend fun prefetch(
        sid: String,
        markdownEnabled: Boolean,
        latexEnabled: Boolean,
        skin: com.mine.mio.feature.chat.message.DisplaySkinHandle?,
    ) {
        if (sid.isBlank() || sid in deletedSessions) return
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
                if (sid !in deletedSessions) cacheBySession[sid] = loaded
            }
        }
        if (markdownEnabled && cache.messages.isNotEmpty()) {
            val range = com.mine.mio.feature.chat.component.firstPreparedRange(cache.messages, saved)
            if (!range.isEmpty()) {
                val inputs = com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs(latexEnabled, skin, null)
                finalMarkdown.warmWith(sid, cache.messages, range.reversed(), inputs, cache.newerCount)
            }
        }
    }

    // 同一视口内的重载保留已载两端；按会话串行合并 latest-wins，任何并发触发只让最新快照胜出（C4）。
    suspend fun reload(sessionId: String) = reload(sessionId, retryIfWindowChanged = true)

    suspend fun reload(sessionId: String, @Suppress("UNUSED_PARAMETER") retryIfWindowChanged: Boolean) {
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
        try {
            while (reloadDirty.remove(sessionId)) {
                val batchWaiters = reloadWaiters.remove(sessionId).orEmpty()
                val epoch = nextEpoch(sessionId)
                try {
                    val current = cacheBySession[sessionId]
                    val request = current?.refreshRequest() ?: TimelineWindowRequest()
                    val cache = SessionCache.from(messageRepo.getWindow(sessionId, request))
                    prepare(sessionId, cache)
                    if (sessionEpochs[sessionId] == epoch && sessionId !in deletedSessions) {
                        cacheBySession[sessionId] = cache
                        if (_uiState.value.sessionId == sessionId) publish(cache)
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
            reloadJobs.remove(sessionId)
            // 极端竞态下若循环退出瞬间又收到新请求，立即续起避免 waiter 永久悬空。
            if (sessionId in reloadDirty && reloadWaiters[sessionId]?.isNotEmpty() == true) {
                reloadJobs[sessionId] = scope.launch { runReloadLoop(sessionId) }
            }
        }
    }

    private suspend fun prepare(sid: String, cache: SessionCache) {
        skinSnapshots.promote(sid, cache.messages)
        richPreheat.seedAspects()
        homeDeparture?.takeIf { it.session == sid }?.prepareTimeline(cache.messages, cache.newerCount, finalMarkdown, liveFor(sid))
    }

    // 单轨原位升格：收到服务端/内核权威终态消息时直接同步落入窗口缓存与 _uiState，跳过收尾 HTTP reload，
    // 同时推进 epoch 防止更早发起的在途 reload 回包倒灌覆盖新终态。
    fun commitLiveReply(
        sessionId: String,
        message: ChatMessage,
        slotVersions: List<String>? = null,
        replacedId: String? = null,
    ): Boolean {
        if (sessionId in deletedSessions) return true
        val activeUi = _uiState.value.takeIf { it.sessionId == sessionId }
        val cached = cacheBySession[sessionId]
        val base = when {
            activeUi != null && activeUi.newerCount == 0 &&
                (cached == null || activeUi.messages.size > cached.messages.size) ->
                SessionCache(activeUi.messages, activeUi.versions, activeUi.hasOlder, activeUi.newerCount)
            cached != null -> cached
            else -> return false
        }
        if (base.newerCount > 0) return false
        nextEpoch(sessionId)
        val next = base.withCommittedMessage(message, slotVersions, replacedId)
        cacheBySession[sessionId] = next
        if (_uiState.value.sessionId == sessionId) {
            publish(next)
        }
        homeDeparture?.takeIf { it.session == sessionId }?.let { departure ->
            scope.launch { departure.prepareTimeline(next.messages, next.newerCount, finalMarkdown, liveFor(sessionId)) }
        }
        return true
    }

    private fun publish(cache: SessionCache) = _uiState.update {
        it.copy(
            messages = cache.messages, versions = cache.versions, hasOlder = cache.hasOlder,
            newerCount = cache.newerCount, sessionLoading = false,
        )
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
        richPreheat.seedAspects()
        return page
    }

    suspend fun loadPage(older: Boolean) {
        val sid = _uiState.value.sessionId ?: return
        val current = cacheBySession[sid] ?: return
        if (pageJob != null) return
        val target = edge(sid, current, older) ?: return
        val job = currentCoroutineContext().job
        pageJob = job
        _uiState.update { it.copy(loadingOlder = older) }
        try {
            val page = adjacent.request(target).await() ?: return
            if (_uiState.value.sessionId == sid && cacheBySession[sid] === current) {
                val next = current.withPage(page, older)
                cacheBySession[sid] = next
                publish(next)
            }
        } finally {
            if (pageJob === job) {
                adjacent.forget(target)
                pageJob = null
                _uiState.update { it.copy(loadingOlder = false) }
            }
        }
    }

    fun cancelPage() {
        pageJob?.cancel()
        pageJob = null
        adjacent.clear()
        _uiState.update { it.copy(loadingOlder = false) }
    }

    suspend fun jumpToLatest(sid: String? = _uiState.value.sessionId) {
        if (sid == null || _uiState.value.sessionId != sid) return
        val current = cacheBySession[sid] ?: return
        if (current.newerCount == 0) return
        cancelPage()
        val cache = SessionCache.from(messageRepo.getWindow(sid, TimelineWindowRequest()))
        prepare(sid, cache)
        if (_uiState.value.sessionId != sid) return
        cacheBySession[sid] = cache
        publish(cache)
    }

    // 切节点全量清场：停掉旧节点在飞翻页与重载，清空全部会话快照、草稿、墓碑与离场记忆。
    fun resetForBackendSwitch() {
        cancelPage()
        reloadJobs.values.forEach { it.cancel() }
        reloadJobs.clear()
        reloadDirty.clear()
        reloadWaiters.values.flatten().forEach { it.cancel() }
        reloadWaiters.clear()
        sessionEpochs.clear()
        cacheBySession.clear()
        sessionDrafts.clearAll()
        deletedSessions.clear()
        homeDeparture = null
        _uiState.update {
            it.copy(
                sessionId = null,
                coldSessionRestore = false,
                sentMessageId = null,
                draft = "",
                attachments = emptyList(),
                messages = emptyList(),
                versions = emptyMap(),
                hasOlder = false,
                newerCount = 0,
                loadingOlder = false,
                sessionLoading = false,
            )
        }
    }

    // 首发收养新会话：立即置 sessionId 并用乐观现场覆盖消息列表 + 种入切换缓存——
    // 防在飞 switchSession(null) 的迟到清屏抹掉乐观气泡，且随后的切壳命中缓存占位、转场零闪变。
    fun adoptSession(sessionId: String, optimistic: List<ChatMessage>) {
        val ids = optimistic.mapTo(HashSet()) { it.id }
        // 新会话首发：链才两三条，未分页态（链长过一页时 toCache 会自己开始分页）
        cacheBySession[sessionId] = SessionCache(
            messages = optimistic,
            versions = _uiState.value.versions.filterKeys { it in ids },
        )
        // 与 switchSession 同理：新聊天槽位 → 真实会话的切壳也要通知寄存体（否则新会话期间滚动位置不落盘）
        savedScrolls.switchTo(sessionId)
        _uiState.update {
            it.copy(
                sessionId = sessionId, messages = optimistic, hasOlder = false, loadingOlder = false,
                newerCount = 0,
                coldSessionRestore = false,
                // 乐观现场即内容（收养 = 从不骨架）
                sessionLoading = false,
            )
        }
    }
    private companion object {
        // 驻留快照缓存容量：缓存只为「切壳瞬间有内容可占位」，切回即异步读最新覆盖，8 已远超需求；
        // 当前会话每帧被读 ⇒ LRU 保活永不被驱逐。
        const val sessionCacheMax = 8
    }
}
