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
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.viewstate.SavedScrollRegistry
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import com.mine.mio.feature.chat.notify.AppForegroundTracker
import com.mine.mio.feature.chat.notify.ChatGenerationNotifier
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// 生成宿主：单源 ChatTimelineStore + 生命周期投影（进程级单例），ChatViewModel 退化为按 nav entry 创建的门面（只转发）；
// 调度归 core:kernel（AgentKernel），管道本体归 core:agent/orchestrate——本类只做装配串联与投影。
// ⚠ 调度器 = Main.immediate：守住 ChatSessionManager 内 LruMap 与 ChatTimelineStore「仅限主线程访问」契约。
internal class ChatGenerationHost(
    private val application: Application,
    foreground: AppForegroundTracker,
    private val viewState: ChatViewStateStore,
    internal val selection: ChatSelection,
    internal val modelRepo: ModelRepository,
    internal val assistantRepo: AssistantRepository,
    internal val sessionRepo: SessionRepository,
    internal val messageRepo: MessageRepository,
    internal val settingsRepo: SettingsRepository,
    internal val skinSnapshots: DisplaySkinSnapshotStore,
    internal val finalMarkdown: com.mine.mio.feature.chat.pipeline.FinalMarkdownCache,
    internal val providerRepo: Lazy<ProviderRepository>,
    private val presentation: com.mine.mio.core.domain.session.AgentPresentation,
    internal val commands: com.mine.mio.core.domain.session.AgentCommands,
    private val sendCommands: com.mine.mio.core.domain.session.SessionSendCommands,
    private val timelineUpdates: com.mine.mio.core.domain.session.RuntimeTimelineUpdates,
    internal val mediaRepo: com.mine.mio.core.domain.repository.MediaRepository? = null,
    internal val nodeFiles: com.mine.mio.core.domain.repository.NodeFileRepository? = null,
    internal val attachmentRepo: com.mine.mio.core.domain.repository.AttachmentRepository? = null,
    internal val slashRegistry: com.mine.mio.core.domain.command.SlashCommandRegistry? = null,
    private val a2uiPreheater: com.mine.mio.feature.chat.message.parts.A2uiColdPreheater? = null,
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
    private val initialSessionId = scopedSessionId ?: selection.selectedSessionId.value
    private val initialNodeId = selection.activeNodeId.value
    private val draftStore = com.mine.mio.feature.chat.viewstate.SessionDraftStore(
        readAllByNode = viewState::readAllDrafts,
        writeByNode = { nodeId, sid, text -> viewState.writeDraft(sid, text, nodeId) },
        deleteByNode = { nodeId, sid -> viewState.removeDraft(sid, nodeId) },
        clearDiskByNode = viewState::clearAllDrafts,
        scope = scope,
        initialNodeId = initialNodeId,
    )
    internal val presentationPipeline = com.mine.mio.feature.chat.pipeline.ChatPresentationPipeline(
        scope = scope,
        cache = finalMarkdown,
        media = mediaRepo,
        hasUnpreparedContent = a2uiPreheater?.let { it::needsPreheat },
        preheatContent = a2uiPreheater?.let { it::preheat },
    )
    internal val historyCache = LruMap<String, com.mine.mio.core.domain.session.HistoryPage>(
        maxEntries = 12,
        maxWeightBytes = 4L * 1024 * 1024,
        weigh = { _, value -> com.mine.mio.feature.chat.pipeline.estimateHistoryPageBytes(value) },
    )
    private val _uiState = MutableStateFlow(
        ChatUiState(
            sessionId = initialSessionId,
            draft = initialSessionId?.let(draftStore::get).orEmpty(),
            coldSessionRestore = scopedSessionId == null && initialSessionId != null && selection.isStartupSession(initialSessionId),
            sessionLoading = initialSessionId != null,
        ),
    )

    // 单源消息时间线 Store（彻底取代旧 _live + 四流 combine + withLive 叠加层）。
    internal val store = ChatTimelineStore(
        _uiState = _uiState,
        scheduleFlushDelayed = { delayMs, block -> scope.launch { delay(delayMs); block() } },
    )
    val uiState: StateFlow<ChatUiState> = store.uiState

    private val _noticeEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val noticeEvents: SharedFlow<String> = _noticeEvents.asSharedFlow()

    internal val notifier = ChatGenerationNotifier(
        app = application,
        foreground = foreground,
        isSessionGenerating = { sid -> store.isGenerating(sid) },
        uiState = uiState,
        scope = scope,
    )
    private val greetings = ChatGreetingSeeder(
        store, selection, GreetingSeeder(settingsRepo, messageRepo), assistantRepo, modelRepo,
        settingsRepo, finalMarkdown, skinSnapshots,
    )
    private val savedScrolls = SavedScrollRegistry(
        readLastScrollByNode = viewState::readLastScroll,
        writeLastScrollByNode = { nodeId, sid, scroll -> viewState.writeLastScroll(sid, scroll, nodeId) },
        scope = scope,
        initialNodeId = initialNodeId,
    )

    internal val sessions = ChatSessionManager(
        store, selection, assistantRepo, sessionRepo, messageRepo, greetings, savedScrolls, skinSnapshots,
        finalMarkdown, scope, sendCommands,
        sessionDrafts = draftStore,
        onClearPresentationCaches = {
            historyCache.clear()
            presentationPipeline.clear()
        },
    )

    internal val regenerator = ChatRegenerator(
        scope, uiState, selection, greetings, store, ::isSessionBusy, commands::regenerate, ::postErrorInternal,
        onTruncateCache = sessions::invalidateCache,
    )
    internal fun isSessionBusy(sessionId: String?): Boolean =
        store.isGenerating(sessionId) || (sessionId != null && commands.busy(sessionId))

    internal val steerCtl = ChatSteerController(_uiState, commands, scope, sessions.sessionDrafts, ::postErrorInternal)

    internal val sender: ChatSendCoordinator by lazy {
        ChatSendCoordinator(
            scope, uiState, selection, sessions, greetings, store, sendCommands, _errorEvents,
            steerCtl, ::isSessionBusy, commands::held,
        )
    }
    internal val compressor by lazy {
        ChatCompressor(scope, commands, _errorEvents, _noticeEvents)
    }
    internal val modelThinkingOps = ChatModelThinkingOps(scope, selection, modelRepo, providerRepo, ::postErrorInternal)
    internal val ops = ChatMessageOps(
        scope = scope,
        uiState = _uiState,
        selection = selection,
        greetings = greetings,
        commands = commands,
        messageRepo = messageRepo,
        isGenerating = ::isSessionBusy,
        onReload = sessions::reload,
        onError = ::postErrorInternal,
    )

    val sessionScrolls: SavedScrollStore get() = sessions.sessionScrolls

    private val memoryTrimmer: (Int) -> Unit = { level ->
        val activeKey = _uiState.value.sessionId.orEmpty()
        presentationPipeline.onTrimMemory(level, activeKey)
        if (level >= com.mine.mio.feature.chat.pipeline.CHAT_TRIM_MEMORY_BACKGROUND) {
            historyCache.clear()
        }
        sessions.onTrimMemory(level)
    }

    init {
        com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentMemoryGate
            .registerSessionTrimmer(memoryTrimmer)
        scope.launch {
            foreground.isForeground.collect {
                if (!it) {
                    savedScrolls.flush()
                    draftStore.flush()
                }
            }
        }
        // 监听当前会话内核运行态直写单源 Store（彻底淘汰四流 combine）。
        scope.launch {
            _uiState.map { it.sessionId }.distinctUntilChanged().collectLatest { sid ->
                if (sid == null) return@collectLatest
                combine(presentation.running(sid), presentation.live(sid)) { running, live ->
                    running to live
                }.collect { (running, live) ->
                    store.applyObservedTurn(sid, running, live)
                }
            }
        }
        // 切会话 / 切节点 → collectLatest 立即中断旧远端在途拉窗；跨节点时先清场旧节点缓存与在飞态。
        scope.launch {
            var lastGeneration = selection.backendGeneration.value
            combine(selection.backendGeneration, selection.selectedSessionId) { gen, sid -> gen to sid }
                .distinctUntilChanged()
                .collectLatest { (gen, sid) ->
                    if (gen != lastGeneration) {
                        lastGeneration = gen
                        sessions.resetForBackendSwitch(selection.activeNodeId.value)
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
        scope.launch { skinSnapshots.sweep() }
        scope.launch { syncSessionModelAndGreeting() }
        KernelEventProjection(presentation, store, _errorEvents, scope, scopedSessionId) { sid, replyId ->
            // 正常完成已由 timelineUpdates 携带权威终态走 commitLiveReply 原子落定（0 次 HTTP）；
            // 仅在异常/中断/旧服务端尚未落定时走一次兜底 reload 对齐，绝不重复拉取。
            if (replyId != null && store.isReplySettled(sid, replyId)) {
                return@KernelEventProjection
            }
            val gen = selection.backendGeneration.value
            scope.launch {
                try {
                    sessions.reload(sid)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    MineLog.w("ChatGenerationHost", "回合结束重载失败", error)
                    if (selection.backendGeneration.value == gen) {
                        _errorEvents.tryEmit(error.message ?: "刷新消息失败")
                    }
                } finally {
                    if (selection.backendGeneration.value == gen) {
                        if (replyId != null) {
                            store.finishReply(sid, replyId)
                        } else if (!commands.busy(sid)) {
                            store.clearSessionLive(sid)
                        }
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
                    if (committed.role != com.mine.mio.core.model.ChatRole.Assistant) {
                        // 用户消息落库原位合并：绝不误触发助手终态升格、运行态归零或完成通知。
                        val merged = sessions.commitUserMessage(update.sessionId, committed, update.slotVersions)
                        if (!merged && _uiState.value.sessionId == update.sessionId) {
                            scope.launch {
                                com.mine.mio.core.domain.coroutines.runSuspendCatching {
                                    sessions.reload(update.sessionId)
                                }.onFailure { err ->
                                    MineLog.w("ChatGenerationHost", "未缓存会话用户消息重载失败", err)
                                }
                            }
                        }
                        return@collect
                    }
                    if (committed.finishedAt == null) {
                        // 在飞步级快照防御守卫：绝不提前调用 commitLiveReply / finishReply 将活跃 replyId 标记为 settled。
                        return@collect
                    }
                    // 单轨原位升格（0ms 同步原子事务）：原位落定权威终态并清 activeReply/running，后台静默写 .mdpack 与通知。
                    val promoted = sessions.commitLiveReply(update.sessionId, committed, update.slotVersions)
                    if (!promoted) {
                        scope.launch {
                            com.mine.mio.core.domain.coroutines.runSuspendCatching {
                                sessions.reload(update.sessionId)
                            }.onFailure { err ->
                                MineLog.w("ChatGenerationHost", "未缓存会话终态重载失败", err)
                            }
                        }
                    }
                    if (scopedSessionId == null) {
                        scope.launch {
                            com.mine.mio.core.domain.coroutines.runSuspendCatching {
                                val prefs = settingsRepo.preferenceSettingsSnapshot()
                                if (prefs.markdown) finalMarkdown.complete(update.sessionId, committed.id, committed.parts, prefs.latex)
                                if (!prefs.liveUpdateNotification) {
                                    notifier.notifyDone(update.sessionId, committed.parts)
                                }
                            }.onFailure { err ->
                                MineLog.w("ChatGenerationHost", "终态 Markdown 缓存或通知收尾失败", err)
                            }
                        }
                    }
                    return@collect
                }
                // 兼容旧版服务端 / 外部修改 / 断线超窗全量对账：先刷尾帧再异步重载。
                replyId?.let(store::flush)
                val gen = selection.backendGeneration.value
                scope.launch {
                    try {
                        sessions.reload(update.sessionId)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Throwable) {
                        MineLog.w("ChatGenerationHost", "时间线失效重载失败", error)
                        if (selection.backendGeneration.value == gen) {
                            _errorEvents.tryEmit(error.message ?: "刷新消息失败")
                        }
                    }
                    if (selection.backendGeneration.value != gen) return@launch
                    if (replyId != null) {
                        store.finishReply(update.sessionId, replyId)
                        if (scopedSessionId == null) {
                            com.mine.mio.core.domain.coroutines.runSuspendCatching {
                                val prefs = settingsRepo.preferenceSettingsSnapshot()
                                if (selection.backendGeneration.value != gen) return@runSuspendCatching
                                if (prefs.markdown) finalMarkdown.complete(update.sessionId, replyId, update.parts, prefs.latex)
                                if (!prefs.liveUpdateNotification) {
                                    notifier.notifyDone(update.sessionId, update.parts)
                                }
                            }.onFailure { err ->
                                MineLog.w("ChatGenerationHost", "兼容路径终态 Markdown 缓存或通知收尾失败", err)
                            }
                        }
                    } else if (update.reconcileIdle && !commands.busy(update.sessionId)) {
                        // 仅在 SSE 重连已拿到权威空闲快照时才清残留态；普通消息失效（如用户消息刚落库）绝不误杀在飞气泡（C2）。
                        store.clearSessionLive(update.sessionId)
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun syncSessionModelAndGreeting() {
        val currentSession = selection.selectedSessionId.flatMapLatest { id ->
            if (id.isNullOrBlank()) flowOf(null) else sessionRepo.observeById(id)
        }
        var lastSyncedKey: String? = null
        combine(
            currentSession,
            selection.currentModelId,
            selection.currentAssistantId,
            selection.activeNodeId,
        ) { session, selected, _, nodeId ->
            Triple(session, selected, nodeId)
        }.collect { (session, selected, nodeId) ->
            if (session != null) {
                val syncKey = "$nodeId:${session.id}"
                if (scopedSessionId == null && syncKey != lastSyncedKey) {
                    lastSyncedKey = syncKey
                    selection.syncAssistantForSession(session.assistantId)
                    session.config?.workspaceId?.takeIf { it.isNotBlank() }?.let(selection::selectWorkspace)
                }
                val target = session.modelId.orEmpty()
                if (target.isNotBlank() && target != selected) selection.selectModel(target)
            } else {
                lastSyncedKey = null
            }
            greetings.refreshForNewChat()
        }
    }

    // 在当前会话挂载/切换/卸载角色卡：空会话即时刷新虚拟开场白预览，已有消息的会话只切后续轮次不补播开场白。
    fun mountAssistant(assistantId: String?) {
        val target = assistantId?.trim().orEmpty()
        val sid = uiState.value.sessionId ?: selection.selectedSessionId.value
        val previous = selection.currentAssistantId.value
        val gen = selection.backendGeneration.value
        selection.syncAssistantForSession(target)
        scope.launch {
            if (!sid.isNullOrBlank()) {
                val ok = com.mine.mio.core.domain.coroutines.runSuspendCatching {
                    sessionRepo.setAssistant(sid, target.ifBlank { null })
                }.onFailure { err ->
                    MineLog.w("ChatGenerationHost", "切换会话助手失败: sessionId=$sid, assistant=$target", err)
                    if (selection.backendGeneration.value == gen &&
                        (uiState.value.sessionId ?: selection.selectedSessionId.value) == sid &&
                        selection.currentAssistantId.value == target
                    ) {
                        selection.syncAssistantForSession(previous)
                    }
                    if (selection.backendGeneration.value == gen) {
                        _errorEvents.tryEmit(err.message ?: "切换助手失败")
                    }
                }.isSuccess
                if (!ok) return@launch
            }
            if (selection.backendGeneration.value != gen) return@launch
            if ((uiState.value.sessionId ?: selection.selectedSessionId.value) != sid) return@launch
            val empty = uiState.value.messages.none { !greetings.isVirtual(it.id) }
            greetings.onSessionChanged(sid, empty = empty)
        }
    }

    fun onDraftChange(value: String) = updateUiInternal { it.copy(draft = value) }
    fun onAddAttachments(parts: List<ChatMessagePart>) {
        if (parts.isEmpty()) return
        updateUiInternal { it.copy(attachments = it.attachments + parts) }
    }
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
            com.mine.mio.core.domain.coroutines.runSuspendCatching {
                val prefs = settingsRepo.preferenceSettingsSnapshot()
                val list = scripts?.warm(id).orEmpty()
                val skin = if (list.isEmpty()) null else com.mine.mio.feature.chat.pipeline.displaySkinHandle(list, id, skinSnapshots)
                sessions.prefetch(id, prefs.markdown, prefs.latex, skin)
            }.onFailure { err ->
                MineLog.w("ChatGenerationHost", "后台预取会话失败: $id", err)
            }
        }
    }
    fun onLoadPage(older: Boolean) {
        scope.launch {
            com.mine.mio.core.domain.coroutines.runSuspendCatching {
                kotlinx.coroutines.yield()
                sessions.loadPage(older)
            }.onFailure { err ->
                MineLog.w("ChatGenerationHost", "加载历史消息页失败: older=$older", err)
                _errorEvents.tryEmit(err.message ?: "加载更多消息失败")
            }
        }
    }
}
