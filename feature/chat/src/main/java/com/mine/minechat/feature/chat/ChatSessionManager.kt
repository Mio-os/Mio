package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.chat.ChainPager
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionTimeline
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.SavedScrollRegistry
import com.mine.minechat.feature.chat.message.SavedScrollStore
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownPreheat
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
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
                hasOlder = placeholder?.anchorId != null,
                loadingOlder = false,
                sessionLoading = sid != null && placeholder == null,
            )
        }
        // 异步读最新，覆盖占位；期间若已切走则丢弃（避免回填到别的会话）。
        // 时间线 + 版本图由 getTimeline 单事务一次读回
        val timeline = if (sid.isNullOrBlank()) emptyTimeline else messageRepo.getTimeline(sid)
        val cache = if (sid.isNullOrBlank()) {
            null
        } else {
            SessionCache.from(timeline, placeholder).also { cacheBySession[sid] = it }
        }
        // 换肤快照 / 正文解析 / 富内容三类装载期预热同程预取：写屏前完成，首帧命中、不闪原文（幂等，重复调无害）。
        // 富块宽高比真值（seedAspects）必须**等完**再写屏：它只读索引，但决定首帧占位高是否准（见 RichAspectIndex）。
        if (cache != null && !sid.isNullOrBlank()) {
            skinSnapshots.promote(sid, cache.messages)
            markdownPreheat.preheatWindow(cache.messages, savedScrolls[sid]?.dataIndexOf(cache.messages))
            richPreheat.seedAspects()
            richPreheat.preheat(cache.messages, savedScrolls[sid]?.dataIndexOf(cache.messages))
        }
        if (_uiState.value.sessionId == sid) {
            _uiState.update {
                it.copy(
                    messages = cache?.messages ?: emptyList(),
                    versions = cache?.versions ?: emptyMap(),
                    hasOlder = cache?.anchorId != null,
                    // 时间线已到（空会话也到） ⇒ 骨架退场（真空会话显示空列表/开场白，不卡骨架）
                    sessionLoading = false,
                )
            }
            // 收尾同步开场白待发态：空会话（零真实消息）= 重建虚拟预览；有真实消息 = 清空
            greetings.onSessionChanged(sid, empty = sid.isNullOrBlank() || cache?.messages.isNullOrEmpty())
        }
    }
    // 重载指定会话的消息/版本（不切会话、不动草稿）：缓存无条件写目标会话，屏幕仅当正显示它才写；
    // 分页沿用该会话已翻到的窗口锚（不重置，否则翻出的历史会在下一条回复落库时消失）。
    suspend fun reload(sessionId: String) {
        val timeline = messageRepo.getTimeline(sessionId)
        val cache = SessionCache.from(timeline, cacheBySession[sessionId])
        cacheBySession[sessionId] = cache
        // 换肤快照同程预取（同 switchSession：写屏前提升，生成收尾/消息操作后的首帧命中）
        skinSnapshots.promote(sessionId, cache.messages)
        // 正文解析装载期预热（同 switchSession）：新内容的首帧窗先于写屏入缓存；富快照态同程预恢复
        markdownPreheat.preheatWindow(cache.messages, savedScrolls[sessionId]?.dataIndexOf(cache.messages))
        richPreheat.seedAspects() // 真高先于写屏（幂等早退；同 switchSession）
        richPreheat.preheat(cache.messages, savedScrolls[sessionId]?.dataIndexOf(cache.messages))
        if (_uiState.value.sessionId == sessionId) {
            _uiState.update {
                it.copy(
                    messages = cache.messages,
                    versions = cache.versions,
                    hasOlder = cache.anchorId != null,
                )
            }
        }
    }
    // 重载当前显示会话（消息级操作落库后刷新；新聊天态无会话可刷 → 直接返回，不清虚拟开场白）。
    suspend fun reloadCurrent() {
        val sid = _uiState.value.sessionId
        if (sid.isNullOrBlank()) return
        reload(sid)
    }
    // 更早一页（顶部预取与「加载更早」共用入口）：读回全链 → 窗口锚上移一页 → 只换驻留窗口，链上一条不动；
    // 无更早页 / 已在加载中 ⇒ 直接返回。
    suspend fun loadOlder() {
        val sid = _uiState.value.sessionId?.takeIf { it.isNotBlank() } ?: return
        val current = cacheBySession[sid] ?: return
        val anchor = current.anchorId ?: return
        if (_uiState.value.loadingOlder) return
        _uiState.update { it.copy(loadingOlder = true) }
        try {
            val timeline = messageRepo.getTimeline(sid)
            val next = ChainPager.olderAnchor(timeline.messages, anchor)
            val cache = SessionCache.at(timeline, next)
            cacheBySession[sid] = cache
            // 新页先于滚到即解析（解析层预热）：记忆位经页前移偏移恰指新页前缘；富快照同程预恢复
            markdownPreheat.preheatWindow(cache.messages, savedScrolls[sid]?.dataIndexOf(cache.messages))
            richPreheat.seedAspects() // 真高先于写屏（幂等早退；同 switchSession）
            richPreheat.preheat(cache.messages, savedScrolls[sid]?.dataIndexOf(cache.messages))
            if (_uiState.value.sessionId == sid) {
                _uiState.update {
                    it.copy(messages = cache.messages, versions = cache.versions, hasOlder = next != null)
                }
            }
        } finally {
            if (_uiState.value.sessionId == sid) _uiState.update { it.copy(loadingOlder = false) }
        }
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
            anchorId = null,
            paged = false,
        )
        // 与 switchSession 同理：新聊天槽位 → 真实会话的切壳也要通知寄存体（否则新会话期间滚动位置不落盘）
        savedScrolls.switchTo(sessionId)
        _uiState.update {
            it.copy(
                sessionId = sessionId, messages = optimistic, hasOlder = false, loadingOlder = false,
                coldSessionRestore = false,
                // 乐观现场即内容（收养 = 从不骨架）
                sessionLoading = false,
            )
        }
    }
    // 用户消息落库已迁 ChatTimelineWriter.appendUser（守 300 行硬门）；播种衔接与分叉树挂链语义随迁。
    private companion object {
        // 「无会话」空时间线（共享不可变实例，避免每次切到空会话都新建两个空容器）。
        val emptyTimeline = SessionTimeline(emptyList(), emptyMap())
        // 驻留快照缓存容量：缓存只为「切壳瞬间有内容可占位」，切回即异步读最新覆盖，8 已远超需求；
        // 当前会话每帧被读 ⇒ LRU 保活永不被驱逐。
        const val sessionCacheMax = 8
    }
}
