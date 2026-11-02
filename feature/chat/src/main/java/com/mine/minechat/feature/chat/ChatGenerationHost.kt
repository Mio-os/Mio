package com.mine.minechat.feature.chat

import android.app.Application
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.greeting.GreetingSeeder
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.domain.task.ContextCompressor
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.SavedScrollRegistry
import com.mine.minechat.feature.chat.message.SavedScrollStore
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownPreheat
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import com.mine.minechat.feature.chat.notify.AppForegroundTracker
import com.mine.minechat.feature.chat.notify.ChatGenerationNotifier
import com.mine.minechat.feature.chat.viewstate.ChatViewStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 生成宿主：**全部生成态与业务编排从
 * [ChatViewModel] 上提到进程级单例**，[ChatViewModel] 退化为按 nav entry 创建的门面（只转发）。
 * 三件产物与旧「走开即停」守卫的删除理由、装配约束（六件套必须 `Lazy`）→ architecture.md §3.1。
 * 在飞生成两半各有专类（本类只做串联）：**内容** [ChatTimelineWriter]、**生命周期** [ChatGenerationLauncher]、**通知** [notifier]、**压缩** [compressor]。
 * ⚠ **调度器 = Main.immediate**：与 `viewModelScope` 同款默认线程，[ChatSessionManager] 内的 LruMap「仅限主线程访问」契约不破——`flowOn(IO)` 只换 SSE 上游、收集仍在调用方上下文。
 */
internal class ChatGenerationHost(
    private val application: Application,
    foreground: AppForegroundTracker,
    private val viewState: ChatViewStateStore,
    internal val selection: ChatSelection,
    internal val modelRepo: ModelRepository,
    internal val assistantRepo: AssistantRepository,
    internal val sessionRepo: SessionRepository,
    /** 插话后台落行（redirectSteer）用；扩展动作面在 ChatGenerationHostActions.kt。 */
    internal val messageRepo: MessageRepository,
    private val settingsRepo: SettingsRepository,
    private val agentEvents: AgentEventBus,
    private val skinSnapshots: DisplaySkinSnapshotStore,
    richPreheat: RichContentPreheat, // 装配透传给 sessions；语义与取舍见 RichContentPreheat KDoc
    /** 生成管线六件套（`Lazy`，见 KDoc）；[ChatMessageOps] 的「思考」档位直切也要解析协议，故上提为属性。 */
    providerRepo: Lazy<ProviderRepository>,
    chatStreamRepo: Lazy<ChatStreamRepository>,
    toolCatalog: Lazy<ToolCatalog>,
    toolDispatcher: Lazy<ToolDispatcher>,
    toolDescriptionRepo: Lazy<ToolDescriptionRepository>,
    promptAssembler: Lazy<ChatPromptAssembler>,
    /** 记忆沉淀调度器（M1，Lazy 同六件套口径——避免冷启动首帧连 memory.db 一起拉起）。 */
    consolidationScheduler: Lazy<com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler>,
    /** 会话事件日志（M0，Lazy 同口径）。 */
    sessionRecorder: Lazy<com.mine.minechat.core.session.SessionRecorder>,
    /** 生成中插话的两层投递口（见 [AgentFeedHub]）。 */
    internal val feed: AgentFeedHub,
    private val hooks: com.mine.minechat.core.domain.tool.AgentHookBus = com.mine.minechat.core.domain.tool.AgentHookBus.EMPTY, // P3 四闸（pre-step/request + 工具闸）
) {

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** UI 状态**基底**（不含在飞生成的叠加，叠加在 [uiState] 派生）。 */
    private val _uiState = MutableStateFlow(ChatUiState())

    /** 在飞生成注册表（键 = [LiveGeneration.replyId] 令牌）；唯一写者是 [writer]。 */
    private val _live = MutableStateFlow<Map<String, LiveGeneration>>(emptyMap())

    internal val _errorEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errorEvents: SharedFlow<String> = _errorEvents.asSharedFlow()

    private val _noticeEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val noticeEvents: SharedFlow<String> = _noticeEvents.asSharedFlow()

    /** 生成通知（Phase 2）：挂点与抑制判据见类 KDoc；声明序必须早于 [writer]（其落库回调要引它）。 */
    internal val notifier = ChatGenerationNotifier(
        app = application,
        foreground = foreground,
        live = _live,
        uiState = _uiState,
        scope = scope,
    )
    /** 正文解析装载期预热（解析层，滚动卡顿治理第 2 层）：装配点，语义与取舍见 [MarkdownPreheat]。 */
    private val markdownPreheat = MarkdownPreheat(settingsRepo)
    private val greetings = ChatGreetingSeeder(_uiState, selection, GreetingSeeder(settingsRepo, messageRepo), assistantRepo, modelRepo, markdownPreheat, richPreheat, skinSnapshots) // 两条预热线 = 第四装载点（2026-10-14）；皮快照提升 = 治A；modelRepo = 夜十四宏指纹等待链；域规则半段（候选/宏解析/守卫落库）在 core:domain GreetingSeeder
    /** 滚动位置寄存（Phase 3）：内存全量 + 磁盘只记「最后所在会话」（写盘去抖）；落盘口 [viewState] 构造期同步读完 ⇒ `Position` 校验首帧命中。取舍见 [SavedScrollRegistry] / [ChatViewStateStore]。 */
    private val savedScrolls = SavedScrollRegistry(
        readLastScroll = viewState::readLastScroll,
        writeLastScroll = viewState::writeLastScroll,
        scope = scope,
    )

    internal val sessions = ChatSessionManager(
        _uiState, selection, assistantRepo, sessionRepo, messageRepo, greetings, savedScrolls, skinSnapshots, markdownPreheat, richPreheat,
        // 记忆沉淀触发③（方案 D5）：切走 = 那边不会再有新消息，有 pending 立即整理
        onSessionLeft = { sid -> consolidationScheduler.value.onConversationLeft(sid) },
    )

    private val headerWatcher = ChatHeaderWatcher(_uiState, selection, sessionRepo)
    internal val writer = ChatTimelineWriter(
        messageRepo = messageRepo,
        greetings = greetings,
        nextId = sessions::nextId,
        _live = _live,
        reload = { sid -> sessions.reload(sid) },
        // 落库成功 = 确定终局 → 完成通知（正看着该会话时通知器自行抑制）+ 记忆沉淀触发①
        // （方案 D5：一轮生成成功后 = 闲置 2min / 积压 6 轮的计时起点）
        onPersisted = { sid, parts ->
            notifier.notifyDone(sid, parts)
            consolidationScheduler.value.onTurnFinished(sid)
            settleSubagentToParent(scope, sid, parts, sessionRepo, agentEvents)
        },
        scheduleFlush = { block -> scope.launch { delay(STREAM_COALESCE_MS); block() } }, // 流式增量落屏合并（#10）：一窗口至多写一次 _live（见 StreamFrameCoalescer）
    )
    val turnKernel = createTurnKernel(scope, application.filesDir) // P2：run + inbox 落盘 + 启动对账（public：app 级可访问）
    internal val goalContinuation = GoalContinuation(turnKernel) // P5：收口自检
    internal val launcher = ChatGenerationLauncher(
        scope = scope,
        writer = writer,
        uiState = _uiState,
        onFailure = { sid, text ->
            if (notifier.isViewing(sid)) _errorEvents.tryEmit(text) else notifier.notifyFailure(sid, text)
        },
        kernel = turnKernel, onRedirect = { sid, id, parts -> redirectSteer(sid, id, parts) }, // 待送达输送
        onGoalCheck = goalContinuation::check, // P5
    )
    internal val runner by lazy {
        ChatGenerationRunner(
            selection = selection,
            modelRepo = modelRepo,
            providerRepo = providerRepo.value,
            chatStreamRepo = chatStreamRepo.value,
            toolCatalog = toolCatalog.value,
            toolDispatcher = toolDispatcher.value,
            toolDescriptionRepo = toolDescriptionRepo.value,
            promptAssembler = promptAssembler.value,
            // 工具循环轮间瘦身（design/功能/工具循环预算/方案.md）：独立压缩引擎，超时 120s（生成中用户在等，比会话级 60s 宽）
            compactor = ToolLoopCompactor(ContextCompressor(modelRepo, providerRepo.value, chatStreamRepo.value, timeoutMs = 120_000), settingsRepo),
            recorder = sessionRecorder.value,
            feed = feed,
            // 插话队列取自内核（会话级、跨 run 存活）——撤回因此有权威状态
            inboxFor = { sid ->
                com.mine.minechat.core.agent.AgentInbox(sharedSteers = turnKernel.inboxFor(sid))
            },
            hooks = hooks,
        )
    }
    // T1.6：程序化一轮（定时 / 作业 / 子代理）——统一走内核，不再伪造用户发送
    internal val programmaticTurns by lazy { ChatProgrammaticTurns(turnKernel, sessionRepo, assistantRepo, modelRepo, messageRepo, sessions, _uiState, writer, { runner }, goalContinuation::check, compressor) }
    internal val regenerator by lazy {
        ChatRegenerator(
            uiState = _uiState,
            selection = selection,
            assistantRepo = assistantRepo,
            sessionRepo = sessionRepo,
            messageRepo = messageRepo,
            sessions = sessions,
            greetings = greetings,
            runner = runner,
            writer = writer,
            launch = { token, block -> launcher.launch(token, _uiState.value.sessionId ?: token, { _uiState.value.sessionId }, block = block) },
            runGenerate = launcher::runFor,
        )
    }

    /**
     * 插话状态机（P1-1）：**提到宿主上**——`ChatScreen` 每帧读 `canUndoSteer()`，若走 sender
     * 会连带构造 sender → runner → ToolCatalog → WorkEnvEngine 整条链（聊天页进场即建）；这里只依赖 `_uiState + feed`。
     */
    internal val steerCtl = ChatSteerController(_uiState, feed)

    internal fun canUndoSteer(): Boolean = steerCtl.canUndo()

    internal val sender: ChatSendCoordinator by lazy {
        ChatSendCoordinator(
            application = application,
            uiState = _uiState,
            selection = selection,
            assistantRepo = assistantRepo,
            sessionRepo = sessionRepo,
            sessions = sessions,
            greetings = greetings,
            writer = writer,
            launcher = launcher,
            runner = runner,
            compressor = compressor,
            errorEvents = _errorEvents,
            feed = feed,
            steerCtl = steerCtl,
        )
    }
    internal val compressor by lazy {
        ChatCompressor(
            scope = scope,
            uiState = _uiState,
            selection = selection,
            assistantRepo = assistantRepo,
            sessionRepo = sessionRepo,
            messageRepo = messageRepo,
            modelRepo = modelRepo,
            settingsRepo = settingsRepo,
            sessions = sessions,
            writer = writer,
            engine = ContextCompressor(modelRepo, providerRepo.value, chatStreamRepo.value),
            consolidation = consolidationScheduler.value,
            errorEvents = _errorEvents,
            noticeEvents = _noticeEvents,
        )
    }

    /** 聊天面板「思考」档位切换：只写当前模型行（模型页与请求侧同源）。 */
    internal val modelThinkingOps = ChatModelThinkingOps(scope, selection, modelRepo, providerRepo)
    internal val ops = ChatMessageOps(
        scope = scope,
        uiState = _uiState,
        selection = selection,
        assistantRepo = assistantRepo,
        messageRepo = messageRepo,
        sessionRepo = sessionRepo,
        greetings = greetings,
        sessions = sessions,
        promptAssembler = promptAssembler,
        writer = writer,
        regenerate = ::onRegenerate,
    )
    /**
     * 对外 UI 状态 = 基底 ⊕ 当前显示会话的在飞生成（[ChatLiveGeneration.withLive]；无 live 时保持列表引用
     * 同一性）。`generating` / `awaitingFirstToken` 只在此派生，**任何地方不得直写**。
     */
    /** P10-1：generating 真相源 = 内核会话态（RUNNING）——随当前显示会话 flatMapLatest；_live 只管流式渲染。 */
    private val kernelGenerating: kotlinx.coroutines.flow.StateFlow<Boolean> =
        _uiState.map { it.sessionId }.distinctUntilChanged().flatMapLatest { sid ->
            if (sid.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(false)
            else turnKernel.observe(sid).map { it.state == com.mine.minechat.core.kernel.SessionState.RUNNING }
        }.stateIn(scope, SharingStarted.Eagerly, false)
    val uiState: StateFlow<ChatUiState> = combine(_uiState, _live, kernelGenerating) { base, live, generating ->
        val current = live.liveFor(base.sessionId)
        base.copy(
            // 插话临时气泡 = 送达前的预览（本轮收口后作为新用户消息发出、真行顶掉）
            messages = base.messages.withLive(current) +
                if (current == null) emptyList() else base.pendingSteers,
            // P10-1：generating 从 kernel.observe 派生（唯一真相）；不再读 _live 非空
            generating = generating,
            awaitingFirstToken = current?.awaitingFirstToken == true,
            awaitingRound = current?.awaitingRound == true, flowNode = current?.flowNode, // #65 M2 节点进度（只在飞时非空）
        )
    }.stateIn(scope, SharingStarted.Eagerly, _uiState.value)
    /** 会话维度滚动位置记忆（与 sessionDrafts 同域）：跨 Home 真换页存活，**且落盘跨进程存活**（Phase 3）。 */
    val sessionScrolls: SavedScrollStore get() = sessions.sessionScrolls
    init {
        // 切会话 → 立即切壳 + 异步重载时间线（旧「走开即停」已按用户裁定删除；collectLatest 被真机证伪，按用户令回退 collect）
        scope.launch {
            selection.selectedSessionId.collect { sid -> sessions.switchSession(sid) }
        }
        // 换肤快照仓文件数帽清扫（快照层，一次）：按 mtime 保最新 16 个会话文件；孤儿（会话已删/清库）由帽挤出
        scope.launch { skinSnapshots.sweep() }
        // 切会话 / 会话行变化（重命名等）/ 模型 / 助手 → 刷新顶栏（[ChatHeaderWatcher]）并重建新聊天虚拟开场白（见 ChatGreetingSeeder）
        scope.launch { headerWatcher.watch(greetings::refreshForNewChat) }
        // P5：goal 续跑的 submit 接线（programmaticTurns 是 lazy，这里只挂引用不触发求值）
        goalContinuation.submitFn = { sid, parts, src -> programmaticTurns.submit(sid, parts, src) }
        wireKernelFacade() // P7：TurnExecutor + 会话生命周期接线（实现在 HostActions）
    }
    fun onDraftChange(value: String) = updateUiInternal { it.copy(draft = value) }
    fun onAddAttachments(parts: List<ChatMessagePart>) {
        if (parts.isEmpty()) return
        updateUiInternal { it.copy(attachments = it.attachments + parts) }
    }
    // ---- 两个写入口的实现住 composer/ChatAttachmentEntries.kt（守 300 硬门）----
    internal fun updateUiInternal(transform: (ChatUiState) -> ChatUiState) = _uiState.update(transform)
    internal fun postErrorInternal(message: String) { _errorEvents.tryEmit(message) }
    internal fun launchInternal(block: suspend CoroutineScope.() -> Unit) { scope.launch(block = block) }
    internal val hostApplication: Application get() = application
    internal val attachmentsSnapshot: List<ChatMessagePart> get() = _uiState.value.attachments
    /** 拼接更早一页（阶段 5 分页）：顶部预取上升沿与「正在加载更早」浮条共用入口（语义见 [ChatSessionManager.loadOlder]）。 */
    fun onLoadOlder() { scope.launch { sessions.loadOlder() } }
    fun onDevelopStub() { _noticeEvents.tryEmit("功能正在开发") }
}
