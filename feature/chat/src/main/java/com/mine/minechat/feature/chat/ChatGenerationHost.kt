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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 生成宿主（2026-09-25 进程级保活整改，用户裁定「进程内保活，对齐 MR」）：**全部生成态与业务编排从
 * [ChatViewModel] 上提到进程级单例**，[ChatViewModel] 退化为按 nav entry 创建的门面（只转发）。
 * 三件产物与旧「走开即停」守卫的删除理由、装配约束（六件套必须 `Lazy`）→ architecture.md §3.1。
 * 在飞生成两半各有专类（本类只做串联）：**内容** [ChatTimelineWriter]、**生命周期** [ChatGenerationLauncher]、**通知** [notifier]、**压缩** [compressor]。
 * ⚠ **调度器 = Main.immediate**：与 `viewModelScope` 同款默认线程，[ChatSessionManager] 内的 LruMap「仅限主线程访问」契约不破——`flowOn(IO)` 只换 SSE 上游、收集仍在调用方上下文。
 */
internal class ChatGenerationHost(
    private val application: Application,
    foreground: AppForegroundTracker,
    private val viewState: ChatViewStateStore,
    private val selection: ChatSelection,
    private val modelRepo: ModelRepository,
    private val assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val messageRepo: MessageRepository,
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
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** UI 状态**基底**（不含在飞生成的叠加，叠加在 [uiState] 派生）。 */
    private val _uiState = MutableStateFlow(ChatUiState())

    /** 在飞生成注册表（键 = [LiveGeneration.replyId] 令牌）；唯一写者是 [writer]。 */
    private val _live = MutableStateFlow<Map<String, LiveGeneration>>(emptyMap())

    private val _errorEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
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

    private val sessions = ChatSessionManager(
        _uiState, selection, sessionRepo, messageRepo, greetings, savedScrolls, skinSnapshots, markdownPreheat, richPreheat,
        // 记忆沉淀触发③（方案 D5）：切走 = 那边不会再有新消息，有 pending 立即整理
        onSessionLeft = { sid -> consolidationScheduler.value.onConversationLeft(sid) },
    )

    private val headerWatcher = ChatHeaderWatcher(_uiState, selection, sessionRepo, assistantRepo, modelRepo)
    private val writer = ChatTimelineWriter(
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

    private val launcher = ChatGenerationLauncher(
        scope = scope,
        writer = writer,
        uiState = _uiState,
        // 看得见该会话 → Snackbar；看不见（退后台 / 在 Home / 在别的会话）→ 失败通知
        onFailure = { sid, text ->
            if (notifier.isViewing(sid)) _errorEvents.tryEmit(text) else notifier.notifyFailure(sid, text)
        },
    )

    private val runner by lazy {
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
        )
    }

    private val regenerator by lazy {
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
            launch = launcher::launch,
            runGenerate = launcher::runFor,
        )
    }

    private val sender by lazy {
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
        )
    }
    private val compressor by lazy {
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

    private val ops = ChatMessageOps(
        scope = scope,
        uiState = _uiState,
        selection = selection,
        assistantRepo = assistantRepo,
        messageRepo = messageRepo,
        sessionRepo = sessionRepo,
        modelRepo = modelRepo,
        providerRepo = providerRepo,
        greetings = greetings,
        sessions = sessions,
        promptAssembler = promptAssembler,
        writer = writer,
        regenerate = ::onRegenerate,
    )

    /**
     * 对外 UI 状态 = 基底 ⊕ 当前显示会话的在飞生成（[ChatLiveGeneration.withLive]；无 live 时保持列表引用
     * 同一性）。`generating` / `awaitingFirstToken` 只在此派生 —— 唯一实现处，**任何地方不得直写**。
     */
    val uiState: StateFlow<ChatUiState> = combine(_uiState, _live) { base, live ->
        val current = live.liveFor(base.sessionId)
        base.copy(
            messages = base.messages.withLive(current),
            generating = current != null,
            awaitingFirstToken = current?.awaitingFirstToken == true,
            awaitingRound = current?.awaitingRound == true,
        )
    }.stateIn(scope, SharingStarted.Eagerly, _uiState.value)

    /** 会话维度滚动位置记忆（与 sessionDrafts 同域）：跨 Home 真换页存活，**且落盘跨进程存活**（Phase 3）。 */
    val sessionScrolls: SavedScrollStore get() = sessions.sessionScrolls

    init {
        // 切会话 → 立即切壳 + 异步重载时间线（旧「走开即停」已按用户裁定整块删除，见类 KDoc）。
        // （2026-10-16 曾改 collectLatest 治「冷却感」——真机取证证伪：切换链路本身 20~60ms、
        // 排队从未发生，体感延迟 = 转场/抽屉动画编排（用户拍板不治），故按用户令回退 collect。）
        scope.launch {
            selection.selectedSessionId.collect { sid -> sessions.switchSession(sid) }
        }
        // 换肤快照仓文件数帽清扫（快照层，一次）：按 mtime 保最新 16 个会话文件；孤儿（会话已删/清库）由帽挤出
        scope.launch { skinSnapshots.sweep() }
        // 切会话 / 会话行变化（重命名等）/ 模型 / 助手 → 刷新顶部标题栏（[ChatHeaderWatcher]，不重载消息）；
        // 同触发源顺带重建新聊天态虚拟开场白（经代际令牌去重，同一份宏解析只跑一遍，见 ChatGreetingSeeder）。
        scope.launch { headerWatcher.watch(greetings::refreshForNewChat) }
    }

    fun onDraftChange(value: String) = updateUiInternal { it.copy(draft = value) }

    fun onAddAttachments(parts: List<ChatMessagePart>) {
        if (parts.isEmpty()) return
        updateUiInternal { it.copy(attachments = it.attachments + parts) }
    }

    // ---- 两个写入口超长粘贴 / 移除附件的实现住在 composer/ChatAttachmentEntries.kt（守 300 硬门），
    // 这里只暴露它们所需的最小内部门面 ----
    internal fun updateUiInternal(transform: (ChatUiState) -> ChatUiState) = _uiState.update(transform)
    internal fun postErrorInternal(message: String) { _errorEvents.tryEmit(message) }
    internal fun launchInternal(block: suspend CoroutineScope.() -> Unit) { scope.launch(block = block) }
    internal val hostApplication: Application get() = application
    internal val attachmentsSnapshot: List<ChatMessagePart> get() = _uiState.value.attachments

    /** 点发送：链路与顺序契约见 [ChatSendCoordinator]。 */
    fun onSendClick() = sender.send()
    fun sendProgrammatic(text: String) = sender.sendProgrammatic(text)
    fun onRegenerate(messageId: String) = regenerator.regenerate(messageId)

    fun onSwipeVersion(messageId: String, delta: Int) = ops.onSwipeVersion(messageId, delta)

    fun onDeleteMessage(messageId: String) = ops.onDeleteMessage(messageId)
    fun onEditMessage(messageId: String, newText: String) = ops.onEditMessage(messageId, newText)

    /** 拼接更早一页（阶段 5 分页）：顶部预取上升沿与「正在加载更早」浮条共用入口（语义见 [ChatSessionManager.loadOlder]）。 */
    fun onLoadOlder() { scope.launch { sessions.loadOlder() } }
    fun onThinkingLevelSelect(index: Int) = ops.onThinkingLevelSelect(index)
    /** 「思考」详情页整包编辑（模板 / 档位表 / 选中位）：分流写见 [ChatMessageOps.onThinkingConfigChange]。 */
    fun onThinkingConfigChange(next: ThinkingConfig) = ops.onThinkingConfigChange(next)
    fun onCompressParamsChange(targetTokens: Int, keepPercent: Int) = ops.onCompressParamsChange(targetTokens, keepPercent)
    /** 压缩模型直切（2026-10-27 会话入口；空串 = 解绑）：分流写见 [ChatMessageOps.onCompressModelChange]。 */
    fun onCompressModelChange(modelId: String) = ops.onCompressModelChange(modelId)
    fun onSamplingChange(temperature: Float?, topP: Float?) = ops.onSamplingChange(temperature, topP)
    fun onModelSelect(modelId: String) = ops.onModelSelect(modelId)
    /** 「立即压缩」（配置窗按钮，§5.2）：手动档压当前显示会话，Skip / 失败一律有 Snackbar 回音。 */
    fun onCompressNow() = compressor.compressNow()
    fun onSessionSelect(id: String) { selection.selectSession(id) }

    fun onNewChat() { selection.clearSession() }

    /** 停止生成：只取消**当前显示会话**那条（其他会话的生成不受影响）。 */
    fun onCancelGenerate() = launcher.cancelCurrent()
    fun onDevelopStub() { _noticeEvents.tryEmit("功能正在开发") }
}