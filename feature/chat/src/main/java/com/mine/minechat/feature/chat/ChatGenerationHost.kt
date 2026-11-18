package com.mine.minechat.feature.chat

import android.app.Application
import com.mine.minechat.core.agent.orchestrate.ChatGenerationRunner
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
    internal val taskResolver: com.mine.minechat.core.domain.session.SessionTaskResolver,
    // 上下文压缩决策口（T9.2）：发送前钩子与手动档共用；判定与执行在 core。
    internal val contextBudget: com.mine.minechat.core.domain.session.ContextBudget,
    // 消息仓（消息级操作 / 内核数据查询接线用）；扩展动作面在 ChatGenerationHostActions.kt。
    internal val messageRepo: MessageRepository,
    private val settingsRepo: SettingsRepository,
    private val skinSnapshots: DisplaySkinSnapshotStore,
    richPreheat: RichContentPreheat, // 装配透传给 sessions；语义与取舍见 RichContentPreheat KDoc
    finalMarkdown: com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownCache,
    // 生成管线六件套（Lazy）；ChatMessageOps 的「思考」档位直切也要解析协议，故上提为属性。
    providerRepo: Lazy<ProviderRepository>,
    chatStreamRepo: Lazy<ChatStreamRepository>,
    toolCatalog: Lazy<ToolCatalog>,
    toolDispatcher: Lazy<ToolDispatcher>,
    toolDescriptionRepo: Lazy<ToolDescriptionRepository>,
    mcpServerRepo: Lazy<com.mine.minechat.core.domain.repository.McpServerRepository>,
    revealRegistry: Lazy<com.mine.minechat.core.domain.tool.ToolRevealRegistry>,
    promptAssembler: Lazy<ChatPromptAssembler>,
    private val automationEvents: Lazy<com.mine.minechat.core.domain.automation.AutomationEventPort>,    // 会话事件日志（M0，Lazy 同口径）。
    sessionRecorder: Lazy<com.mine.minechat.core.session.SessionRecorder>,
    internal val roundAutomation: Lazy<com.mine.minechat.core.domain.automation.RoundAutomation>? = null,
    private val hooks: com.mine.minechat.core.domain.tool.AgentHookBus = com.mine.minechat.core.domain.tool.AgentHookBus.EMPTY, // P3 四闸（pre-step/request + 工具闸）
    // 内核（T9.4 装配上移 app：主宿主经 Koin 注入 app 单例；子代理页作用域宿主由 ScopedFactory 自建独立实例——
    // 作用域宿主各持内核是既有语义，执行体接线互不覆写）。P2：run + inbox 落盘 + 启动对账在装配处。
    internal val turnKernel: com.mine.minechat.core.kernel.AgentKernel,
    private val postSubagentReceipt: (com.mine.minechat.core.domain.tool.AgentEvent, String) -> Unit,
    // 外派轮观察面（子代理页）：显示会话的轮可能由**另一个内核**执行（父代理派发走 app 单例），
    // 由 ChatScopedHostFactory 建好注入；页面据此拿到逐字/相位/步进并停止。主聊天宿主不传（null）。
    internal val observedTurn: ObservedTurnLive? = null,
) {

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // UI 状态基底（不含在飞生成的叠加，叠加在 uiState 派生）。
    private val _uiState = MutableStateFlow(ChatUiState())

    private val _live = MutableStateFlow<Map<String, LiveGeneration>>(emptyMap())

    internal val _errorEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errorEvents: SharedFlow<String> = _errorEvents.asSharedFlow()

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
    private val markdownPreheat = MarkdownPreheat(settingsRepo)
    private val greetings = ChatGreetingSeeder(_uiState, selection, GreetingSeeder(settingsRepo, messageRepo), assistantRepo, modelRepo, markdownPreheat, richPreheat, skinSnapshots) // 开场白装配点；域规则半段（候选/宏解析/守卫落库）在 core:domain GreetingSeeder
    // 滚动位置寄存（Phase 3）：内存全量 + 磁盘只记「最后所在会话」（写盘去抖）；取舍见 SavedScrollRegistry / ChatViewStateStore。
    private val savedScrolls = SavedScrollRegistry(
        readLastScroll = viewState::readLastScroll,
        writeLastScroll = viewState::writeLastScroll,
        scope = scope,
    )

    internal val sessions = ChatSessionManager(
        _uiState, selection, assistantRepo, sessionRepo, messageRepo, greetings, savedScrolls, skinSnapshots, finalMarkdown, richPreheat, scope,
    )

    private val headerWatcher = ChatHeaderWatcher(_uiState, selection, sessionRepo)
    internal val writer = ChatTimelineWriter(
        messageRepo = messageRepo,
        greetings = greetings,
        nextId = sessions::nextId,
        _live = _live,
        reload = { sid -> sessions.reload(sid) },
        // 落库成功后投递渲染缓存、通知和完成事件。
        onCompletedReply = { sid, replyId, source, context -> enqueueRoundAutomation(sid, replyId, source, context) },
        onPersisted = { sid, replyId, parts ->
            val prefs = settingsRepo.preferenceSettingsSnapshot()
            if (prefs.markdown) finalMarkdown.complete(sid, replyId, parts, prefs.latex)
            notifier.notifyDone(sid, parts)
            automationEvents.value.emit(com.mine.minechat.core.model.AutomationEvent.TURN_FINISHED, sid)
            settleSubagentToParent(scope, sid, replyId, parts, sessionRepo, postSubagentReceipt)
        },
        scheduleFlush = { block -> scope.launch { delay(STREAM_COALESCE_MS); block() } }, // 流式增量落屏合并（#10）：一窗口至多写一次 _live（见 StreamFrameCoalescer）
    )
    internal val goalContinuation = com.mine.minechat.core.kernel.GoalContinuation(turnKernel) // P5：收口自检
    internal val launcher = ChatGenerationLauncher(
        scope = scope,
        writer = writer,
        uiState = _uiState,
        onFailure = { sid, text ->
            if (notifier.isViewing(sid)) _errorEvents.tryEmit(text) else notifier.notifyFailure(sid, text)
        },
        kernel = turnKernel, // 待发输入不经宿主重发：内核驱动器收口即续跑（KernelTurnRouting）
        onGoalCheck = goalContinuation::check, // P5
    )
    internal val runner by lazy {
        ChatGenerationRunner(
            modelRepo = modelRepo,
            providerRepo = providerRepo.value,
            chatStreamRepo = chatStreamRepo.value,
            toolCatalog = toolCatalog.value,
            toolDispatcher = toolDispatcher.value,
            toolDescriptionRepo = toolDescriptionRepo.value,
            mcpServerRepo = mcpServerRepo.value,
            revealRegistry = revealRegistry.value,
            promptAssembler = promptAssembler.value,
            // 工具循环轮间瘦身（design/功能/工具循环预算/方案.md）：独立压缩引擎，超时 120s（生成中用户在等，比会话级 60s 宽）
            compactor = ToolLoopCompactor(ContextCompressor(modelRepo, providerRepo.value, chatStreamRepo.value, timeoutMs = 120_000), settingsRepo),
            recorder = sessionRecorder.value,
            // 插话队列取自内核（会话级、跨 run 存活）——撤回因此有权威状态
            inboxFor = { sid ->
                com.mine.minechat.core.agent.AgentInbox(sharedQueue = turnKernel.inboxFor(sid))
            },
            hooks = hooks,
            roundAutomation = roundAutomation?.value,
        )
    }
    // T9.3：管道本体已随迁 core:agent/orchestrate/SendTurnPipeline（budget/presenter/nextId/reload/errorText 宿主注入）
    internal val sendPipeline by lazy {
        com.mine.minechat.core.agent.orchestrate.SendTurnPipeline(
            sessionRepo = sessionRepo,
            resolver = taskResolver,
            modelRepo = modelRepo,
            messageRepo = messageRepo,
            budget = contextBudget,
            presenter = writer,
            runner = { runner },
            nextId = sessions::nextId,
            reload = { sid -> sessions.reload(sid) },
            errorText = ::generationErrorText,
            onGoalCheck = goalContinuation::check,
            automationTasks = org.koin.core.context.GlobalContext.get().get(),
            automationPresets = org.koin.core.context.GlobalContext.get().get(),
        )
    }
    internal val programmaticTurns by lazy { ChatProgrammaticTurns(turnKernel) }
    internal val regenerator by lazy {
        ChatRegenerator(
            uiState = _uiState,
            selection = selection,
            assistantRepo = assistantRepo,
            sessions = sessions,
            greetings = greetings,
            writer = writer,
            // 会话 busy 单一判据（内核态 ∪ 表现在飞）：生成中/排队中不允许重生成
            isSessionBusy = ::isSessionBusy,
            // P7 收官：只交数据请求（构建器做提交前准备），执行在内核装配的 TurnPipelines（T9.3 管道本体已随迁 core:agent/orchestrate）
            launch = { token, build -> launcher.launch(token, _uiState.value.sessionId ?: token, { _uiState.value.sessionId }, request = build) },
        )
    }

    // 会话 busy 单一判据（2026-11-13 单队列改造）：内核态（在飞/排队）∪ 表现在飞令牌
    // （新聊天槽位提交前窗口）。旧判据只看 _live——插话段切换摘/登记令牌的瞬窗会假阴性（双发造兄弟行）。
    internal fun isSessionBusy(sessionId: String?): Boolean =
        writer.isGenerating(sessionId) ||
            (sessionId != null && turnKernel.observe(sessionId).value.state !=
                com.mine.minechat.core.kernel.SessionState.IDLE)

    // 待发输入控制（排队 / 升级立即 / 改 / 删）：提到宿主上，直连内核会话 inbox（权威队列，任何时刻可入可撤）。
    internal val steerCtl = ChatSteerController(_uiState) { turnKernel.inboxFor(it) }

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
            compressor = compressor,
            errorEvents = _errorEvents,
            steerCtl = steerCtl,
            kernel = turnKernel,
            isSessionBusy = ::isSessionBusy,
        )
    }
    internal val compressor by lazy {
        ChatCompressor(
            scope = scope,
            resolver = taskResolver,
            messageRepo = messageRepo,
            sessions = sessions,
            isGenerating = { sid ->
                writer.isGenerating(sid) || observedTurn?.isGenerating(sid) == true ||
                    turnKernel.observe(sid).value.state == com.mine.minechat.core.kernel.SessionState.RUNNING
            },
            budget = contextBudget,
            errorEvents = _errorEvents,
            noticeEvents = _noticeEvents,
        )
    }

    // 聊天面板「思考」档位切换：只写当前模型行（模型页与请求侧同源）。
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
    val uiState: StateFlow<ChatUiState> = uiStateProjection(scope, _uiState, _live, turnKernel, observedTurn)
    // 会话维度滚动位置记忆（与 sessionDrafts 同域）：跨 Home 真换页存活，且落盘跨进程存活（Phase 3）。
    val sessionScrolls: SavedScrollStore get() = sessions.sessionScrolls
    init {
        scope.launch { foreground.isForeground.collect { if (!it) savedScrolls.flush() } }
        // 切会话 → 立即切壳 + 异步重载时间线
        scope.launch {
            selection.selectedSessionId.collect { sid -> sessions.switchSession(sid, mainChat = observedTurn == null) }
        }
        // 换肤快照仓文件数帽清扫（快照层，一次）：按 mtime 保最新 16 个会话文件；孤儿（会话已删/清库）由帽挤出
        scope.launch { skinSnapshots.sweep() }
        // 切会话 / 会话行变化（重命名等）/ 模型 / 助手 → 刷新顶栏（[ChatHeaderWatcher]）并重建新聊天虚拟开场白（见 ChatGreetingSeeder）
        scope.launch { headerWatcher.watch(greetings::refreshForNewChat) }
        // P5：goal 续跑的 submit 接线（programmaticTurns 是 lazy，这里只挂引用不触发求值）
        goalContinuation.submitFn = { sid, parts, src, context -> programmaticTurns.submit(sid, parts, src, context = context) }
        wireKernelFacade() // P7：TurnExecutor + 会话生命周期接线（实现在 HostActions）
    }
    fun onDraftChange(value: String) = updateUiInternal { it.copy(draft = value) }
    fun onAddAttachments(parts: List<ChatMessagePart>) {
        if (parts.isEmpty()) return
        updateUiInternal { it.copy(attachments = it.attachments + parts) }
    }
    // 两个写入口的实现住 composer/ChatAttachmentEntries.kt（守 300 硬门）
    internal fun updateUiInternal(transform: (ChatUiState) -> ChatUiState) = _uiState.update(transform)
    internal fun postErrorInternal(message: String) { _errorEvents.tryEmit(message) }
    internal fun launchInternal(block: suspend CoroutineScope.() -> Unit) { scope.launch(block = block) }
    internal val hostApplication: Application get() = application
    internal val attachmentsSnapshot: List<ChatMessagePart> get() = _uiState.value.attachments
    fun onLoadPage(older: Boolean) { scope.launch { kotlinx.coroutines.yield(); sessions.loadPage(older) } }
    fun onDevelopStub() { _noticeEvents.tryEmit("功能正在开发") }
}
