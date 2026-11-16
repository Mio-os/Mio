package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TimelineWindow
import com.mine.minechat.core.model.TimelineWindowMode
import com.mine.minechat.core.model.TimelineWindowRequest
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.SavedScrollRegistry
import com.mine.minechat.feature.chat.message.SavedScrollStore
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownPreheat
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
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
// messages 写入的是分页驻留窗口，prompt 侧必须走 chainForPrompt 回补完整链。
internal class ChatSessionManager(
    private val _uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val assistantRepo: com.mine.minechat.core.domain.repository.AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val messageRepo: MessageRepository,
    private val greetings: ChatGreetingSeeder,
    private val savedScrolls: SavedScrollRegistry,
    private val skinSnapshots: DisplaySkinSnapshotStore,
    private val markdownPreheat: MarkdownPreheat,
    private val richPreheat: RichContentPreheat,
    private val scope: CoroutineScope,
) {
    // 会话维度草稿记忆（key = 会话 id；切会话保存旧值/恢复新值，不跨进程持久）；deletedSessions = 已删会话墓碑
    internal val sessionDrafts = mutableMapOf<String, String>()
    internal val deletedSessions = mutableSetOf<String>()
    // 会话维度滚动位置记忆：寄存体为进程级 SavedScrollRegistry（内存全量 + 磁盘只记最后所在会话），
    // 本类只在切壳两处通知「当前显示会话是谁」，读写面全在 MessageList。
    val sessionScrolls: SavedScrollStore get() = savedScrolls
    // 会话维度驻留快照（窗口 + 版本图 + 分页锚，见 SessionCache）：切换时用缓存占位立刻切壳、
    // 转场不等 DB 读，再异步读最新覆盖；LruMap 有界（帽见 sessionCacheMax）。
    internal val cacheBySession = LruMap<String, SessionCache>(sessionCacheMax)
    private var pageJob: Job? = null
    private val remainingWarmups = linkedSetOf<Job>()
    private val adjacent = AdjacentSessionPages(scope, ::prepareAdjacent)

    // 新行 id = 纯 UUID v4。
    fun nextId() = UUID.randomUUID().toString()
    // 无条件新建主会话行并选中（modelId 物化选中值，config 读助手当时值整包冻结）。
    suspend fun createNewSession(assistant: Assistant): ChatSession {
        val session = ChatSession(
            id = nextId(), title = "", assistantId = assistant.id,
            modelId = selection.currentModelId.value.ifBlank { assistant.modelId }.ifBlank { null },
            config = SessionConfig.of(assistant),
            sessionType = SessionType.MAIN, depth = 0,
        )
        return sessionRepo.createSession(session, selection::applyDraftWorkspace)
    }
    // 切换会话：立即切壳（sessionId + 用缓存占位），转场不等 DB 读；再异步读最新消息/版本覆盖。
    suspend fun switchSession(sid: String?, mainChat: Boolean) {
        cancelPage()
        // null 态 = 立即建行选中（新聊天从此是真会话）；助手未定（首启边角）= 旧懒建口径兜底。
        if (sid.isNullOrBlank()) {
            val aid = selection.currentAssistantId.value
            if (aid.isNotBlank()) assistantRepo.getById(aid)?.let { a -> selection.selectSession(createNewSession(a).id) }
            return
        }
        // 切走前保存旧会话草稿；再恢复新会话草稿（「新聊天」sid 为 null → 草稿回空）
        val oldSid = _uiState.value.sessionId
        if (!oldSid.isNullOrBlank() && oldSid !in deletedSessions) sessionDrafts[oldSid] = _uiState.value.draft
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
                draft = draft,
                attachments = emptyList(),
                messages = placeholder?.messages ?: emptyList(),
                versions = placeholder?.versions ?: emptyMap(),
                hasOlder = placeholder?.hasOlder == true,
                newerCount = placeholder?.newerCount ?: 0,
                loadingOlder = false,
                loadingNewer = false,
                sessionLoading = sid != null && placeholder == null,
            )
        }
        val saved = savedScrolls[sid]
        val request = placeholder?.refreshRequest() ?: TimelineWindowRequest(
            anchorId = saved?.anchorId?.takeIf(String::isNotBlank),
            lastId = saved?.lastVisibleId,
            fallbackId = saved?.previousId,
        )
        val window = messageRepo.getWindow(sid, request)
        val cache = SessionCache.from(window)
        prepare(sid, cache)
        if (_uiState.value.sessionId == sid) {
            if (saved != null && saved.anchorId.isNotEmpty() && window.restoredAnchorId != saved.anchorId &&
                saved.dataIndexOf(cache.messages) == null
            ) {
                savedScrolls[sid] = window.restoredAnchorId?.let {
                    com.mine.minechat.feature.chat.message.SavedScroll(it, 0)
                } ?: com.mine.minechat.feature.chat.message.SavedScroll.Bottom
            }
            cacheBySession[sid] = cache
            publish(cache)
            warmRemaining(cache.messages, fromEnd = true)
            greetings.onSessionChanged(sid, empty = !cache.paged && cache.messages.isEmpty())
        }
    }

    // 同一视口内的重载保留已载两端；滚到尾部或缺少快照时用尾窗。
    suspend fun reload(sessionId: String) {
        if (_uiState.value.sessionId == sessionId) cancelPage()
        val current = cacheBySession[sessionId]
        val request = current?.refreshRequest() ?: TimelineWindowRequest()
        val cache = SessionCache.from(messageRepo.getWindow(sessionId, request))
        prepare(sessionId, cache)
        if (cacheBySession[sessionId] !== current) return
        cacheBySession[sessionId] = cache
        if (_uiState.value.sessionId == sessionId) {
            publish(cache)
            warmRemaining(cache.messages, fromEnd = true)
        }
    }

    private suspend fun prepare(sid: String, cache: SessionCache) {
        val anchor = savedScrolls[sid]?.dataIndexOf(cache.messages)
        skinSnapshots.promote(sid, cache.messages)
        markdownPreheat.preheatWindow(cache.messages, anchor)
        richPreheat.seedAspects()
        richPreheat.preheat(cache.messages, anchor)
    }

    private fun publish(cache: SessionCache) = _uiState.update {
        it.copy(
            messages = cache.messages, versions = cache.versions, hasOlder = cache.hasOlder,
            newerCount = cache.newerCount, sessionLoading = false,
        )
    }

    // 重载当前显示会话（消息级操作落库后刷新；新聊天态无会话可刷 → 直接返回，不清虚拟开场白）。
    suspend fun reloadCurrent() {
        val sid = _uiState.value.sessionId
        if (sid.isNullOrBlank()) return
        reload(sid)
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
        markdownPreheat.preheatSeam(messages, fromEnd = edge.older)
        richPreheat.seedAspects()
        return page
    }

    private fun warmRemaining(messages: List<ChatMessage>, fromEnd: Boolean) {
        val previous = remainingWarmups.lastOrNull()
        val work = scope.launch(start = CoroutineStart.LAZY) {
            try {
                yield()
                previous?.join()
                markdownPreheat.preheatNow(if (fromEnd) messages.asReversed() else messages)
            } finally {
                remainingWarmups.remove(currentCoroutineContext().job)
            }
        }
        remainingWarmups.add(work)
        work.start()
    }

    suspend fun loadPage(older: Boolean) {
        val sid = _uiState.value.sessionId ?: return
        val current = cacheBySession[sid] ?: return
        if (pageJob != null) return
        val target = edge(sid, current, older) ?: return
        val job = currentCoroutineContext().job
        pageJob = job
        _uiState.update { it.copy(loadingOlder = older, loadingNewer = !older) }
        try {
            val page = adjacent.request(target).await() ?: return
            if (_uiState.value.sessionId == sid && cacheBySession[sid] === current) {
                val next = current.withPage(page, older)
                cacheBySession[sid] = next
                publish(next)
                val messages = page.timeline.messages
                warmRemaining(messages, fromEnd = older)
                richPreheat.preheat(messages, if (older) null else 0)
            }
        } finally {
            if (pageJob === job) {
                adjacent.forget(target)
                pageJob = null
                _uiState.update { it.copy(loadingOlder = false, loadingNewer = false) }
            }
        }
    }

    fun cancelPage() {
        pageJob?.cancel()
        pageJob = null
        adjacent.clear()
        remainingWarmups.toList().forEach { it.cancel() }
        remainingWarmups.clear()
        _uiState.update { it.copy(loadingOlder = false, loadingNewer = false) }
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
        warmRemaining(cache.messages, fromEnd = true)
    }

    // prompt 侧唯一出口：交出去的永远是完整链——分页只改「屏上驻留多少」，绝不改「prompt 看多长历史」
    // （世界书 AT_DEPTH 注入位依赖 history.size，拿窗口喂 prompt 会把注入点整体挪位）；窗口不完整时重读全链回补。
    suspend fun chainForPrompt(sessionId: String?, snapshot: List<ChatMessage>): List<ChatMessage> {
        if (sessionId.isNullOrBlank()) return snapshot
        val cache = cacheBySession[sessionId]
        if (cache != null && !cache.paged) return snapshot
        return messageRepo.getTimeline(sessionId).messages
    }
    // 确保当前有会话；无则按助手默认模型新建（不在这里选中，选中时机在消息落库后）。标题留空，顶部栏回退显示「新聊天」。
    suspend fun ensureSession(assistant: Assistant): ChatSession {
        val existingId = selection.selectedSessionId.value
        if (!existingId.isNullOrBlank()) {
            sessionRepo.getById(existingId)?.let { return it }
        }
        return createNewSession(assistant) // 创建分支与急建共用一份（急建后正常流走首分支直接返回已有行）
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
                newerCount = 0, loadingNewer = false,
                coldSessionRestore = false,
                // 乐观现场即内容（收养 = 从不骨架）
                sessionLoading = false,
            )
        }
    }
    // 用户消息落库已迁 ChatTimelineWriter.appendUser（守 300 行硬门）；播种衔接与分叉树挂链语义随迁。
    private companion object {
        // 驻留快照缓存容量：缓存只为「切壳瞬间有内容可占位」，切回即异步读最新覆盖，8 已远超需求；
        // 当前会话每帧被读 ⇒ LRU 保活永不被驱逐。
        const val sessionCacheMax = 8
    }
}
