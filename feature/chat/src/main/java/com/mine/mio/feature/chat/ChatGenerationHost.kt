package com.mine.mio.feature.chat

import android.app.Application
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.SavedScrollRegistry
import com.mine.mio.feature.chat.message.SavedScrollStore
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import com.mine.mio.feature.chat.notify.AppForegroundTracker
import com.mine.mio.feature.chat.notify.ChatGenerationNotifier
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

// 生成宿主：生成态 + UI 缝装配与投影（进程级单例），ChatViewModel 退化为按 nav entry 创建的门面（只转发）；
// 调度归 core:kernel（AgentKernel），管道本体归 core:agent/orchestrate（TurnPipelines 等，#81 服务化）——本类只做装配串联与投影。
// 在飞生成各半有专类（本类只做串联）：内容 ChatTimelineWriter、生命周期 ChatGenerationLauncher、通知 notifier、压缩 compressor。
// ⚠ 调度器 = Main.immediate：守住 ChatSessionManager 内 LruMap「仅限主线程访问」契约。
internal class ChatGenerationHost(
    private val application: Application,
    foreground: AppForegroundTracker,
    private val viewState: ChatViewStateStore,
    internal val selection: ChatSelection,
    internal val modelRepo: ModelRepository,
    internal val assistantRepo: AssistantRepository,
    internal val sessionRepo: SessionRepository,
    // 会话任务解析口（T9.1）：程序化轮与执行体共用；装配在 ChatModule（T9.4 上移 app）。
    // 上下文压缩决策口（T9.2）：发送前钩子与手动档共用；判定与执行在 core。
    // 消息仓（消息级操作 / 内核数据查询接线用）；扩展动作面在 ChatGenerationHostActions.kt。
    internal val messageRepo: MessageRepository,
    private val settingsRepo: SettingsRepository,
    private val skinSnapshots: DisplaySkinSnapshotStore,
    richPreheat: RichContentPreheat, // 装配透传给 sessions；语义与取舍见 RichContentPreheat KDoc
    finalMarkdown: com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache,
    providerRepo: Lazy<ProviderRepository>,
    private val presentation: com.mine.mio.core.domain.session.AgentPresentation,
    internal val commands: com.mine.mio.core.domain.session.AgentCommands,
    private val sendCommands: com.mine.mio.core.domain.session.SessionSendCommands,
    private val timelineUpdates: com.mine.mio.core.domain.session.RuntimeTimelineUpdates,
    private val scopedSessionId: String? = null,
) {

    internal val _errorEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errorEvents: SharedFlow<String> = _errorEvents.asSharedFlow()

    internal val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, throwable ->
            MineLog.w("ChatGenerationHost", "宿主协程未捕获异常", throwable)
            _errorEvents.tryEmit(throwable.message ?: "请求异常")
        },
    )
    // UI 状态基底（不含在飞生成的叠加，叠加在 uiState 派生）。
    // 首帧即用 StartupSnapshot 预填 sessionId / coldSessionRestore / sessionLoading，
    // 防止冷启动首帧因 combine 尚未发射而误落 sessionId=null 空壳导致空白帧与启动屏提前放行。
    private val initialSessionId = scopedSessionId ?: selection.selectedSessionId.value
    private val draftStore = com.mine.mio.feature.chat.viewstate.SessionDraftStore(
        readAll = viewState::readAllDrafts,
        write = viewState::writeDraft,
        delete = viewState::removeDraft,
        clearDisk = viewState::clearAllDrafts,
        scope = scope,
    )
    private val _uiState = MutableStateFlow(
        ChatUiState(
            sessionId = initialSessionId,
            draft = initialSessionId?.let(draftStore::get).orEmpty(),
            coldSessionRestore = scopedSessionId == null && initialSessionId != null && selection.isStartupSession(initialSessionId),
            sessionLoading = initialSessionId != null,
        ),
    )

    private val _live = MutableStateFlow<Map<String, LiveGeneration>>(emptyMap())

    private val _noticeEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val noticeEvents: SharedFlow<String> = _noticeEvents.asSharedFlow()

    // 生成通知（Phase 2）：声明序必须早于 writer（其落库回调要引它）。
    internal val notifier = ChatGenerationNotifier(
        app = application,
        foreground = foreground,
        live = _live,
        uiState = _uiState,
        scope = scope,
    )
    private val greetings = ChatGreetingSeeder(
        _uiState, selection, GreetingSeeder(settingsRepo, messageRepo), assistantRepo, modelRepo,
        settingsRepo, finalMarkdown, richPreheat, skinSnapshots,
    ) // 开场白装配点；统一走第二代 FinalMarkdownCache
    // 滚动位置寄存（Phase 3）：内存全量 + 磁盘只记「最后所在会话」（写盘去抖）；取舍见 SavedScrollRegistry / ChatViewStateStore。
    private val savedScrolls = SavedScrollRegistry(
        readLastScroll = viewState::readLastScroll,
        writeLastScroll = viewState::writeLastScroll,
        scope = scope,
    )

    internal val sessions = ChatSessionManager(
        _uiState, selection, assistantRepo, sessionRepo, messageRepo, greetings, savedScrolls, skinSnapshots, finalMarkdown, richPreheat, scope, sendCommands,
        liveFor = { _live.value.liveFor(it) },
        sessionDrafts = draftStore,
    )

    internal val writer = ChatTimelineWriter(
        _live = _live,
        scheduleFlush = { block -> scope.launch { delay(STREAM_COALESCE_MS); block() } }, // 流式增量落屏合并（#10）：一窗口至多写一次 _live（见 StreamFrameCoalescer）
    )
    internal val regenerator = ChatRegenerator(
        scope, _uiState, selection, greetings, writer, ::isSessionBusy, commands::regenerate, ::postErrorInternal,
    )
    internal fun isSessionBusy(sessionId: String?): Boolean =
        writer.isGenerating(sessionId) || (sessionId != null && commands.busy(sessionId))

    internal val steerCtl = ChatSteerController(_uiState, commands, scope, sessions.sessionDrafts, ::postErrorInternal)

    internal val sender: ChatSendCoordinator by lazy {
        ChatSendCoordinator(
            scope, _uiState, selection, sessions, greetings, writer, sendCommands, _errorEvents,
            steerCtl, ::isSessionBusy, commands::held,
        )
    }
    internal val compressor by lazy {
        ChatCompressor(scope, commands, _errorEvents, _noticeEvents)
    }
    internal val modelThinkingOps = ChatModelThinkingOps(scope, selection, modelRepo, providerRepo)
    internal val ops = ChatMessageOps(scope, _uiState, selection, greetings, commands)
    val uiState: StateFlow<ChatUiState> = uiStateProjection(scope, _uiState, _live, presentation)

    internal fun homeReturnSource(session: String): List<com.mine.mio.core.model.ChatMessage> {
        val current = _uiState.value
        check(current.sessionId == session)
        return current.messages.withLive(writer.sourceSnapshot(session))
    }
    // 会话维度滚动位置记忆（与 sessionDrafts 同域）：跨 Home 真换页存活，且落盘跨进程存活（Phase 3）。
    val sessionScrolls: SavedScrollStore get() = sessions.sessionScrolls
    init {
        scope.launch {
            foreground.isForeground.collect {
                if (!it) {
                    savedScrolls.flush()
                    draftStore.flush()
                }
            }
        }
        // 切会话 / 切节点 → collectLatest 立即中断旧远端在途拉窗；跨节点时先清场旧节点缓存与在飞叠加态。
        scope.launch {
            var lastGeneration = selection.backendGeneration.value
            combine(selection.backendGeneration, selection.selectedSessionId) { gen, sid -> gen to sid }
                .distinctUntilChanged()
                .collectLatest { (gen, sid) ->
                    if (gen != lastGeneration) {
                        lastGeneration = gen
                        writer.clearAll()
                        sessions.resetForBackendSwitch()
                    }
                    try {
                        sessions.switchSession(sid, mainChat = scopedSessionId == null)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Throwable) {
                        MineLog.w("ChatGenerationHost", "切换会话重载失败", error)
                        _errorEvents.tryEmit(error.message ?: "加载会话失败")
                    }
                }
        }
        // 换肤快照仓文件数帽清扫（快照层，一次）：按 mtime 保最新 16 个会话文件；孤儿（会话已删/清库）由帽挤出
        scope.launch { skinSnapshots.sweep() }
        scope.launch { syncSessionModelAndGreeting() }
        KernelEventProjection(presentation, writer, _errorEvents, scope, scopedSessionId) { sid, replyId ->
            // 正常完成已由 timelineUpdates 携带权威终态原位升格并摘除 replyId（0 次 HTTP）；
            // 仅在异常/中断/旧服务端尚未摘除 replyId 时走一次兜底 reload 对齐，绝不重复拉取。
            if (replyId != null && writer.isFinished(replyId) && writer.live(replyId) == null) {
                return@KernelEventProjection
            }
            scope.launch {
                try {
                    sessions.reload(sid)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    MineLog.w("ChatGenerationHost", "回合结束重载失败", error)
                    _errorEvents.tryEmit(error.message ?: "刷新消息失败")
                } finally {
                    if (replyId != null) {
                        writer.remove(replyId)
                    } else if (!commands.busy(sid)) {
                        writer.clearSession(sid)
                    }
                }
            }
        }
        scope.launch {
            timelineUpdates.updates.collect { update ->
                if (scopedSessionId != null && update.sessionId != scopedSessionId) return@collect
                val replyId = update.replyId
                val committed = update.committedMessage
                if (committed != null) {
                    // 单轨原位升格（0ms 同步原子事务）：原位落定权威终态并摘除 _live，后台静默写 .mdpack 缓存与通知。
                    val liveId = replyId ?: committed.id
                    val replacedId = writer.live(liveId)?.replacedId
                    val promoted = sessions.commitLiveReply(update.sessionId, committed, update.slotVersions, replacedId)
                    writer.remove(liveId)
                    if (!promoted) {
                        scope.launch {
                            runCatching { sessions.reload(update.sessionId) }
                                .onFailure { err ->
                                    if (err is CancellationException) throw err
                                    MineLog.w("ChatGenerationHost", "未缓存会话终态重载失败", err)
                                }
                        }
                    }
                    if (scopedSessionId == null) {
                        scope.launch {
                            runCatching {
                                val prefs = settingsRepo.preferenceSettingsSnapshot()
                                if (prefs.markdown) finalMarkdown.complete(update.sessionId, committed.id, committed.parts, prefs.latex)
                                if (!prefs.liveUpdateNotification) {
                                    notifier.notifyDone(update.sessionId, committed.parts)
                                }
                            }
                        }
                    }
                    return@collect
                }
                // 兼容旧版服务端 / 外部修改 / 断线重连全量对账：先刷尾帧再异步重载。
                replyId?.let(writer::flush)
                scope.launch {
                    try {
                        sessions.reload(update.sessionId)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Throwable) {
                        MineLog.w("ChatGenerationHost", "时间线失效重载失败", error)
                        _errorEvents.tryEmit(error.message ?: "刷新消息失败")
                    }
                    if (replyId != null) {
                        writer.remove(replyId)
                        if (scopedSessionId == null) {
                            runCatching {
                                val prefs = settingsRepo.preferenceSettingsSnapshot()
                                if (prefs.markdown) finalMarkdown.complete(update.sessionId, replyId, update.parts, prefs.latex)
                                if (!prefs.liveUpdateNotification) {
                                    notifier.notifyDone(update.sessionId, update.parts)
                                }
                            }
                        }
                    } else if (update.reconcileIdle && !commands.busy(update.sessionId)) {
                        // 仅在 SSE 重连已拿到权威空闲快照时才清残留叠加层；普通消息失效（如用户消息刚落库）绝不误杀在飞气泡（C2）。
                        writer.clearSession(update.sessionId)
                    }
                }
            }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun syncSessionModelAndGreeting() {
        val currentSession = selection.selectedSessionId.flatMapLatest { id ->
            if (id.isNullOrBlank()) flowOf(null) else sessionRepo.observeById(id)
        }
        combine(currentSession, selection.currentModelId, selection.currentAssistantId) { session, selected, _ ->
            session to selected
        }.collect { (session, selected) ->
            if (session != null) {
                val target = session.modelId.orEmpty()
                if (target != selected) selection.selectModel(target)
            }
            greetings.refreshForNewChat()
        }
    }

    fun onDraftChange(value: String) = updateUiInternal { it.copy(draft = value) }
    fun onAddAttachments(parts: List<ChatMessagePart>) {
        if (parts.isEmpty()) return
        updateUiInternal { it.copy(attachments = it.attachments + parts) }
    }
    // 两个写入口的实现住 composer/ChatAttachmentEntries.kt（守 300 硬门）
    internal fun updateUiInternal(transform: (ChatUiState) -> ChatUiState) = steerCtl.changeDraft(transform)
    internal fun postErrorInternal(message: String) { _errorEvents.tryEmit(message) }
    internal fun launchInternal(block: suspend CoroutineScope.() -> Unit) { scope.launch(block = block) }
    internal val hostApplication: Application get() = application
    internal val attachmentsSnapshot: List<ChatMessagePart> get() = _uiState.value.attachments
    private var prefetchJob: kotlinx.coroutines.Job? = null
    internal fun prefetchSession(id: String, scripts: ChatDisplayScripts?) {
        if (id.isBlank() || id == _uiState.value.sessionId) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            val prefs = settingsRepo.preferenceSettingsSnapshot()
            val list = scripts?.warm(id).orEmpty()
            val skin = if (list.isEmpty()) null else com.mine.mio.feature.chat.message.displaySkinHandle(list, id, skinSnapshots)
            sessions.prefetch(id, prefs.markdown, prefs.latex, skin)
        }
    }
    fun onLoadPage(older: Boolean) { scope.launch { kotlinx.coroutines.yield(); sessions.loadPage(older) } }
}
