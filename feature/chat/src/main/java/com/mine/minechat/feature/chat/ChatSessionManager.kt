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

/**
 * 会话/消息列表状态管理（自 ChatViewModel 拆出的协作类，语义与原实现逐行一致）：
 * 切会话壳切换与缓存、时间线重载、会话确保、id 生成（纯 UUID v4）。
 * 持有与宿主同一份 [_uiState]（**基底**：DB/缓存快照 + 草稿/附件/顶栏/sessionId）。
 *
 * ⚠ **本类不碰在飞生成态**：流式气泡与 `generating` 标志位由宿主从
 * [LiveGeneration] 派生叠加（见 `ChatGenerationHost.uiState`），本类写进 [_uiState] 的 `messages`
 * 永远是**纯 DB/缓存快照**——叠加只有一处入口，同一份 live 不会被叠加两次。
 * [greetings] 为开场白播种协作类（虚拟预览 ↔ 首发落库，语义见其 KDoc）：
 * 切会话收尾同步其待发态；首发播种衔接随 [ChatTimelineWriter.appendUser] 迁出。
 *
 * ⚠ **阶段 5 分页**：本类写进 `messages` 的从此是**驻留窗口**（链尾起的一段，
 * 页界策略见 [ChainPager]）而不再是整条链 —— 冷启动只驻留一页，往上翻时借 [loadOlder] 逐页向链首生长。
 * 随之而来的一条硬约束：**prompt 侧必须走 [chainForPrompt] 回补全链**（AT_DEPTH 收口，理由见该方法）；
 * 渲染 / 滚动 / 版本图 / 尾相对语义（展示深度、`{{lastMessage}}`、钉底）全部只认窗口，零改动。
 */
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
    /** 离开会话回调（记忆沉淀触发③：宿主注入 scheduler.onConversationLeft；缺省空操作保单测可用）。 */
    private val onSessionLeft: (String) -> Unit = {},
) {
    // 会话维度草稿记忆（key = 会话 id；切会话保存旧值/恢复新值，不跨进程持久）；deletedSessions = 已删会话墓碑
    internal val sessionDrafts = mutableMapOf<String, String>()
    internal val deletedSessions = mutableSetOf<String>()
    /**
     * 会话维度滚动位置记忆（像素级 index+offset 对，见 [SavedScrollStore]）：自
     * `ChatScaffoldContent` 的纯 remember 上提到 VM 域（Home 真换页会 dispose 整个 chat 场景，纯 remember 会丢
     * → 返回时 `ScrollCommand.Position(null)` → `ScrollDirector.settle()` 把阅读位置拽到底）；
     * **Phase 3 再上提到进程级并落盘**——寄存体改为 [SavedScrollRegistry]（内存表全量 + 磁盘只记
     * 最后所在会话），本类只负责在**切壳的两处**通知它「当前显示会话是谁」（[switchSession] / [adoptSession]）。
     * 读写面仍全在 `MessageList`（只读观察记录 + `ScrollCommand.Position` 恢复），此处只做按会话寄存。
     */
    val sessionScrolls: SavedScrollStore get() = savedScrolls
    /**
     * 会话维度驻留快照（一个键一个值：窗口 + 版本图 + 分页锚，见 [SessionCache]）：切换时用缓存占位立刻切壳
     * （转场不等 DB 读），再异步加载最新覆盖。
     *
     * 性能整改（Phase 4）：本表是真正的内存大户（原先每项 = **整会话**消息/版本图），
     * 原先无界 ⇒ 来回切 N 个大会话 = N 份时间线常驻。改 [LruMap] 有界，帽见 [sessionCacheMax]。
     *
     * 阶段 5：这一项原先拆在**两张同帽表**（messages / versions）里，靠「同写同读」这条纪律
     * 保持键集同步；分页要再挂第三份状态，纪律就成了「三张表都不能漏写」——故收成**一张表一个值**：
     * 「有 messages 无 versions」这种半缓存**从类型上就不存在了**，同帽同步不再是约定。
     */
    internal val cacheBySession = LruMap<String, SessionCache>(sessionCacheMax)
    /** 新行 id = 纯 UUID v4。 */
    fun nextId() = UUID.randomUUID().toString()
    /**
     * P9 急建：无条件新建主会话行（与 [ensureSession] 创建分支同款：modelId 物化选中值、
     * config 读助手当时值整包冻结）。选中流落 null（点新聊天/重启开关关/恢复选中被撤销）即建行选中——
     * session.modelId 从打开那一刻就存在，选模型/改配置直接写行（不再直写助手出厂值）。
     */
    suspend fun createNewSession(assistant: Assistant): ChatSession {
        val session = ChatSession(
            id = nextId(), title = "", assistantId = assistant.id,
            modelId = selection.currentModelId.value.ifBlank { assistant.modelId }.ifBlank { null },
            config = SessionConfig.of(assistant), // #47 创建定型：读助手当时值整包冻结，助手后改不回溯
            sessionType = SessionType.MAIN, depth = 0,
        )
        sessionRepo.upsert(session)
        return session
    }
    /** 切换会话：立即切壳（sessionId + 用缓存占位），转场不等 DB 读；再异步读最新消息/版本覆盖。 */
    suspend fun switchSession(sid: String?) {
        // P9 急建：null 态 = 立即建行选中（新聊天从此是真会话）；助手未定（首启边角）= 旧懒建口径兜底。
        if (sid.isNullOrBlank()) {
            val aid = selection.currentAssistantId.value
            if (aid.isNotBlank()) assistantRepo.getById(aid)?.let { a -> selection.selectSession(createNewSession(a).id) }
            return
        }
        // 切走前保存旧会话草稿；再恢复新会话草稿（「新聊天」sid 为 null → 草稿回空）
        val oldSid = _uiState.value.sessionId
        if (!oldSid.isNullOrBlank() && oldSid !in deletedSessions) sessionDrafts[oldSid] = _uiState.value.draft
        // 记忆沉淀触发③（方案 D5）：真切换才通知（重复切同会话/回新聊天不算「离开」语义，静默不触发；
        // 已删会话不再触发沉淀——否则删完还会为它写一轮记忆）
        if (!oldSid.isNullOrBlank() && oldSid != sid && oldSid !in deletedSessions) onSessionLeft(oldSid)
        val draft = sid?.let { sessionDrafts[it] }.orEmpty()
        // 当前显示会话已变 → 通知滚动寄存体（落盘判据「最后所在会话」随之切换；在飞写被取消，见其 KDoc）
        savedScrolls.switchTo(sid)
        // 立即用缓存占位切壳（无缓存则空），让 AnimatedContent 转场在点击瞬间就启动、不等 Room 读。
        // 无缓存且非新聊天 ⇒ sessionLoading 置 true（消息区骨架屏判据，方案 A）
        val placeholder = sid?.let { cacheBySession[it] }
        _uiState.update {
            it.copy(
                sessionId = sid,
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
        // 换肤快照同程预取（快照层）：条目提升进 L2 后首个组合帧即命中（皮瞬间在屏、零正则）；
        // 写 uiState 之前完成 ⇒ 首帧不闪原文（提升幂等，热进程重复调 = 同键重 put）。
        // 正文解析装载期预热（解析层，滚动卡顿治理第 2 层）：**可等待首帧窗**先于写屏解析入缓存
                // （其余后台补）——冷组合从主线程同步解析转命中；窗外少数回落同步解析兜底（顺序以记忆滚动位为中心）
        // 富内容装载期预恢复（快照层，治理续）：磁盘快照态先于组合直填协调器 Ready + 位图预解码，
        // 冷组合首帧即快照面；无快照/竞速输的照旧走正常渲染链（见 RichContentPreheat）
        if (cache != null && !sid.isNullOrBlank()) {
            skinSnapshots.promote(sid, cache.messages)
            markdownPreheat.preheatWindow(cache.messages, savedScrolls[sid]?.index)
            richPreheat.preheat(cache.messages, savedScrolls[sid]?.index)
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
            // 收尾同步开场白待发态：P9 急建后空会话（零真实消息）= 新聊天同款（重建虚拟预览）；有真实消息 = 清空
            greetings.onSessionChanged(sid, empty = sid.isNullOrBlank() || cache?.messages.isNullOrEmpty())
        }
    }
    /**
     * 重载**指定**会话的消息/版本（不切换会话、不动草稿）：生成收尾 / 消息级操作落库后刷新时间线。
     *
     * ⚠ **会话 id 必须显式传入**：原实现读 `selection.selectedSessionId`
     * （=「当前选中」而非「本次操作的目标」），生成上提进程级、可跨会话并发后，这条会成为真 bug——
     * A 会话在后台收尾时用户正在看 B，`reload()` 会把 A 的时间线刷到 B 的屏幕上。
     * 故此处：缓存**无条件**写目标会话；屏幕**仅当正在显示它**才写（[reloadCurrent] 是「操作的就是当前屏」的语义糖）。
     *
     * ⚠ **分页（阶段 5）**：重载沿用该会话**已翻到的窗口锚**（不是重回一页，也不是铺满全链）——
     * 生成收尾每条回复都会调本方法，若每次把窗口重置，用户往上翻出来的历史会在下一条回复落库时整段消失。
     * 锚在 id 上：链被改写后要么仍有效、要么明确退化为链尾一页（[ChainPager]），绝不静默挪位。
     */
    suspend fun reload(sessionId: String) {
        val timeline = messageRepo.getTimeline(sessionId)
        val cache = SessionCache.from(timeline, cacheBySession[sessionId])
        cacheBySession[sessionId] = cache
        // 换肤快照同程预取（同 switchSession：写屏前提升，生成收尾/消息操作后的首帧命中）
        skinSnapshots.promote(sessionId, cache.messages)
        // 正文解析装载期预热（同 switchSession）：新内容的首帧窗先于写屏入缓存；富快照态同程预恢复
        markdownPreheat.preheatWindow(cache.messages, savedScrolls[sessionId]?.index)
        richPreheat.preheat(cache.messages, savedScrolls[sessionId]?.index)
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
    /** 重载当前显示会话（消息级操作落库后刷新；新聊天态无会话可刷 → 直接返回，不清虚拟开场白）。 */
    suspend fun reloadCurrent() {
        val sid = _uiState.value.sessionId
        if (sid.isNullOrBlank()) return
        reload(sid)
    }
    /**
     * 更早一页（阶段 5；顶部预取与「加载更早」共用入口）：读回全链 → 窗口锚上移一页 → **只换驻留窗口**。
     * 链上一条不动、prompt 侧零影响（prompt 侧走 [chainForPrompt] 回补）。
     *
     * 门卫两处：没有更早页（锚为 null = 窗口已铺满全链）/ 已在加载中 ⇒ 直接返回（预取是电平触发，可能连发）。
     * 代价说明（知情项）：今日读取面是整树一次读 ⇒ 拼接一页要先读回全树，本次读**换不掉**
     * （仓储层窗口化读取是另一件事，见 [ChainPager] KDoc 的「本期不做驱逐」）。
     */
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
            // 新页先于滚到即解析（解析层预热）：记忆位此刻仍指旧窗口顶 ⇒ 经页前移偏移恰指新页前缘；富快照同程预恢复
            markdownPreheat.preheatWindow(cache.messages, savedScrolls[sid]?.index)
            richPreheat.preheat(cache.messages, savedScrolls[sid]?.index)
            if (_uiState.value.sessionId == sid) {
                _uiState.update {
                    it.copy(messages = cache.messages, versions = cache.versions, hasOlder = next != null)
                }
            }
        } finally {
            if (_uiState.value.sessionId == sid) _uiState.update { it.copy(loadingOlder = false) }
        }
    }
    /**
     * prompt 侧**唯一出口**（阶段 5 · AT_DEPTH 收口）：交出去的永远是**完整链**。
     *
     * 分页只改「屏上驻留多少」，绝不改「prompt 看多长历史」——世界书 `AT_DEPTH` 的注入位是
     * `clamp(history.size - depth, 0, history.size)`（`PresetExpander.kt`，`wiInjectDepth` 默认开）
     * ⇒ 拿窗口去喂 prompt = 把每个 depth 的注入点整体挪位（静默、无报错，台账 #15 明写这是 bug）。
     * 故窗口不完整时**回补**：重读全链。今日读取面本就是整树一次读 ⇒ 回补不引入新查询形态、
     * 也不新增常驻内存（读完即走，只把结果交给本轮 prompt）。允许改 `history.size` 的只有压缩的折叠缝
     * （`ChainWindow.promptWindow`，宣告式产品决策）。
     *
     * [snapshot] = 调用方持有的那一段（发送路径上是点击瞬间的快照：新会话首发时 = 属于目标助手的虚拟开场白，
     * 与屏上残影不一定同源）。**取不到状态就回补**：宁可多读一次，不可静默截断 prompt。
     */
    suspend fun chainForPrompt(sessionId: String?, snapshot: List<ChatMessage>): List<ChatMessage> {
        if (sessionId.isNullOrBlank()) return snapshot
        val cache = cacheBySession[sessionId]
        if (cache != null && !cache.paged) return snapshot
        return messageRepo.getTimeline(sessionId).messages
    }
    /** 确保当前有会话；无则按助手默认模型新建（不在这里选中，选中时机在消息落库后）。标题留空，顶部栏回退显示「新聊天」。 */
    suspend fun ensureSession(assistant: Assistant): ChatSession {
        val existingId = selection.selectedSessionId.value
        if (!existingId.isNullOrBlank()) {
            sessionRepo.getById(existingId)?.let { return it }
        }
        return createNewSession(assistant) // P9：创建分支与急建共用一份（急建后正常流走首分支直接返回已有行）
    }
    /**
     * 首发收养新会话：
     * 立即把 uiState.sessionId 置为新会话 + 用消毒过的乐观现场（[optimistic]：净化 history + 本条用户消息）
     * 覆盖消息列表并种入切换缓存。作用：
     *  - 在飞的 `switchSession(null)` 尾部守卫（`sessionId == sid`）即刻失效，迟到清屏抹不掉乐观气泡；
     *  - 随后 selectSession 触发的 `switchSession(新会话)` 命中缓存占位 = 乐观现场，转场瞬间零闪变；
     *  - 快速切换+发送时的旧会话残影当场从画面消失（列表只剩虚拟开场白与用户消息）。
     */
    fun adoptSession(sessionId: String, optimistic: List<ChatMessage>) {
        val ids = optimistic.mapTo(HashSet()) { it.id }
        // 新会话首发：链才两三条，**未分页态**（窗口铺满全链；链长过一页时 [toCache] 会自己开始分页）
        cacheBySession[sessionId] = SessionCache(
            messages = optimistic,
            versions = _uiState.value.versions.filterKeys { it in ids },
            anchorId = null,
            paged = false,
        )
        // 与 switchSession 同理：新聊天槽位 → 真实会话的切壳也要通知寄存体（此前 currentSessionId 还是 null，
        // 不通知则整个新会话期间的滚动位置都不落盘）
        savedScrolls.switchTo(sessionId)
        _uiState.update {
            it.copy(
                sessionId = sessionId, messages = optimistic, hasOlder = false, loadingOlder = false,
                // 乐观现场即内容（收养 = 从不骨架）
                sessionLoading = false,
            )
        }
    }
    /**
     * 用户消息落库已迁 [ChatTimelineWriter.appendUser]（：本文件撞 300 行硬门，且该方法
     * 属「落库域」与 persistReply/persistRegenerate 同族）；开场白播种衔接 + ChatGPT 式分叉树挂链
     * 语义随迁，见其 KDoc。
     */
    private companion object {
        /** 「无会话」空时间线（共享不可变实例，避免每次切到空会话都新建两个空容器）。 */
        val emptyTimeline = SessionTimeline(emptyList(), emptyMap())
        /**
         * 驻留快照缓存容量。取 8 而非更大：缓存的意义只是「切壳瞬间有内容可占位」
         * （转场不等 DB 读），而切回任意会话都会异步读最新覆盖 ⇒ 命中率只需覆盖「来回切几个会话」的深度，
         * 8 已远超此需求；再大只是让常驻时间线变多。**当前会话每帧被读 ⇒ LRU 保活，永不被驱逐**；
         * 被驱逐的会话切回 = 先空壳、后由 DB 覆盖（正是本缓存的既有设计语义，非降级）。
         * ⚠ 只给本表加帽：[sessionDrafts] **保持无界**（草稿加帽 = 静默丢用户输入；且每项只占几十字节）；
         * 会话滚动位置自Phase 3 起已搬去 [SavedScrollRegistry]（内存表同样保持无界）。
         */
        const val sessionCacheMax = 8
    }
}
