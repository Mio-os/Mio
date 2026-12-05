package com.mine.mio.feature.chat

import androidx.activity.compose.BackHandler
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.task.TaskModelResolver
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.chatSelectable
import com.mine.mio.core.model.defaultThinking
import com.mine.mio.core.model.providerTypeOf
import com.mine.mio.feature.chat.component.ChatScaffoldContent
import com.mine.mio.feature.chat.component.ChatScreenFrame
import com.mine.mio.feature.chat.composer.ChatPermissions
import com.mine.mio.feature.chat.composer.ComposerTaskChipRail
import com.mine.mio.feature.chat.composer.ComposerTaskOverlayPanel
import com.mine.mio.feature.chat.composer.ContextRingData
import com.mine.mio.feature.chat.composer.parseSlashDraftQuery
import com.mine.mio.feature.chat.composer.rememberComposerTaskBarState
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.displaySkinHandle
import com.mine.mio.feature.chat.navigation.SessionConfigRoute
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.feature.chat.composer.SessionConfigViewModel
import com.mine.mio.feature.chat.composer.SlashCommandOverlayPanel
import com.mine.mio.feature.chat.composer.rememberConfigBoxMenuController
import com.mine.mio.feature.chat.composer.rememberSlashCommandHostState
import com.mine.mio.feature.chat.voice.rememberVoiceInputWiring
import com.mine.mio.feature.chat.notify.rememberChatNotificationGate
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 聊天页薄壳：本壳只留 DI 收集与接线；展示三合一/输入栏捆绑包/提示条装配在 ChatScreenData.kt，
// 抽屉宿主框 ChatScreenFrame 包内容骨架 ChatScaffoldContent；含 Shell 审批卡挂载。
@Composable
fun ChatScreen(
    viewModel: ChatViewModel = koinViewModel(),
    selection: ChatSelection = koinInject(),
    modelRepo: ModelRepository = koinInject(),
    providerRepo: ProviderRepository = koinInject(),
    assistantRepo: AssistantRepository = koinInject(),
    settingsRepository: SettingsRepository = koinInject(),
    chatDisplayScripts: ChatDisplayScripts = koinInject(),
    onHomeClick: () -> Unit = {},
    onOpenSessionConfig: (SessionConfigRoute, SessionConfig?) -> Unit = { _, _ -> },
    onOpenSessionMemory: (String) -> Unit = {},
    onOpenSessionAutomation: ((String) -> Unit)? = null,
    onOpenSubagent: (String) -> Unit = {},
    onOpenTraceDetail: (String, com.mine.mio.core.domain.session.TraceRecord) -> Unit = { _, _ -> },
    onPushTextEditorRoute: ((String) -> Unit)? = null,
    onSessionSelect: ((String) -> Unit)? = null,
    onNewChatClick: (() -> Unit)? = null,
    browserPane: (@Composable (String, Modifier, (String) -> Unit) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // 进程级接线（定时唤醒/事件喂回）懒启动：首个聊天页进场才构造宿主整张图，冷启动不再付。
    LaunchedEffect(Unit) { ChatWiring.ensureStarted() }
    // 首帧同步快照：冷启宏指纹的模型名分量不闪空
    val models by modelRepo.models.collectAsStateWithLifecycle(initialValue = remember { modelRepo.modelsSnapshot() })
    val providers by providerRepo.providers.collectAsStateWithLifecycle(initialValue = emptyList())
    val currentModelId by selection.currentModelId.collectAsStateWithLifecycle()
    // 显示端正则脚本（方案 B 临时换肤）：任一绑定脚本编辑/增删/启停 → Room Flow 重发射 → 列表即时重组
    val displayScripts = chatDisplayScripts.currentFor(viewModel, uiState.sessionId)
    val foreground = LocalNavForeground.current
    val returning = remember(viewModel, uiState.sessionId, foreground) {
        if (foreground) viewModel.captureHomeReturn() else null
    }
    LaunchedEffect(foreground) { if (foreground) viewModel.finishHomeReturn() }
    // 换肤上下文柄（快照层）：脚本表 + 全值指纹 + 快照仓 + 会话键；指纹是持久值 ⇒ Home 往返/重启命中缓存。
    // 新聊天虚拟期（sessionId=null）用合成键 newchat 落盘：开场白皮肤冷启动不闪原文。
    val skinStore: DisplaySkinSnapshotStore = koinInject()
    val displaySkin = remember(displayScripts, uiState.sessionId, skinStore) {
        displaySkinHandle(displayScripts.orEmpty(), uiState.sessionId ?: DisplaySkinSnapshotStore.newChatSessionKey(), skinStore)
    }
    val effectSettings by settingsRepository.effectSettings.collectAsStateWithLifecycle(
        // 首帧同步快照：重进首帧若以默认值起步，毛玻璃/涌动/侧边栏模式会闪一帧默认态再翻真值
        initialValue = remember { settingsRepository.effectSettingsSnapshot() },
    )
    // 毛玻璃采样源：标在独立背景层 AssistantBackground 上（[ChatScreenFrame] 内），供输入框 / 气泡的 hazeBlur 采样
    val hazeState = rememberHazeState()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val pushSidebar = effectSettings.sidebarMode == SidebarMode.Push
    val scope = rememberCoroutineScope()
    val expandEditCallback = chatMessageEditor(viewModel, onPushTextEditorRoute)
    // 通知接线：维护「聊天页在屏」+ 首次点发送时申请通知权限
    val notifyGate = rememberChatNotificationGate(viewModel.notifier)
    val chatModels = remember(models) { models.chatSelectable() }
    val modelName = remember(models, currentModelId) { models.firstOrNull { it.id == currentModelId }?.displayName.orEmpty() }
    val thinking = remember(models, providers, currentModelId) {
        val providerType = providerTypeOf(currentModelId, models, providers)
        models.firstOrNull { it.id == currentModelId }?.thinking
            ?: providerType?.defaultThinking()
            ?: com.mine.mio.core.model.ThinkingConfig()
    }
    val bundles = rememberChatDisplayBundles(settingsRepository, assistantRepo, selection, hazeState,
        effectSettings, uiState, models, currentModelId)
    val ringWindow = remember(models, currentModelId, bundles.currentAssistant?.modelId) {
        TaskModelResolver.chatWindowTokens(
            models.firstOrNull { it.id == currentModelId.ifBlank { bundles.currentAssistant?.modelId.orEmpty() } },
        )
    }
    val contextRing = remember(uiState.messages, ringWindow) {
        if (ringWindow > 0) {
            val ringUsage = uiState.messages.lastOrNull { it.role == ChatRole.Assistant && it.lastUsage != null }?.lastUsage
            ContextRingData(ringUsage?.promptTokens ?: 0, ringUsage?.completionTokens ?: 0, ringWindow)
        } else null
    }
    val snackbarState = rememberChatSnackbar(viewModel, uiState.sessionId)
    val voiceWiring = rememberVoiceInputWiring(viewModel.voiceInput, snackbarState, viewModel::onVoiceResult)
    val voiceState by voiceWiring.state.collectAsStateWithLifecycle()
    val selectedSessionId by selection.selectedSessionId.collectAsStateWithLifecycle()
    val configOwner = remember(uiState.sessionId, selectedSessionId, bundles.currentAssistantId) {
        SessionConfigOwner(uiState.sessionId ?: selectedSessionId, bundles.currentAssistantId)
    }
    val effectiveConfig = rememberSessionConfig(configOwner)
    val configMenuController = rememberConfigBoxMenuController()
    val permissions = ChatPermissions(uiState.sessionId.orEmpty(), enabled = onSessionSelect == null)
    val openSessionConfig = remember(onOpenSessionConfig, configOwner) {
        { target: com.mine.mio.feature.chat.navigation.SessionConfigTarget, config: SessionConfig? ->
            onOpenSessionConfig(SessionConfigRoute(target, configOwner), config)
        }
    }
    val slashRegistry = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.mine.mio.core.domain.command.SlashCommandRegistry>() }
    val slashHost = rememberSlashCommandHostState(
        registry = slashRegistry,
        draft = uiState.draft,
        sessionId = configOwner.sessionId,
        assistantId = bundles.currentAssistantId,
        modelId = currentModelId,
        onOpenPermissionMenu = configMenuController::openPermission,
        onClearDraft = { viewModel.onDraftChange("") },
        onSendExpanded = { expanded -> viewModel.onDraftChange(expanded); notifyGate(); viewModel.onSendClick() },
        onNotice = { snackbarState.show(it, com.mine.mio.core.designsystem.component.AppSnackbarType.Success) },
        onError = { snackbarState.show(it, com.mine.mio.core.designsystem.component.AppSnackbarType.Error) },
        onReloadSession = viewModel::reloadDisplayed,
    )
    val onHome = remember(viewModel, onHomeClick) { { viewModel.openHome(onHomeClick) } }
    val composer = rememberComposerBindings(viewModel, notifyGate, modelName, permissions, thinking, contextRing, hazeState,
        effectSettings, configOwner.sessionId.orEmpty(), onHome, chatModels, currentModelId,
        viewModel::onModelSelect, openSessionConfig, onOpenSessionMemory, onOpenSessionAutomation, voiceWiring,
        slashHost.commands, slashHost.onTrigger)

    // 侧边栏打开时返回键优先关抽屉，避免落到返回栈把根页 Chat pop 掉退出 App。
    // 栈顶门：push 配置子页转场期间若抽屉开着，以 LocalNavForeground 加门，非栈顶时禁用。
    BackHandler(enabled = drawerState.isOpen && LocalNavForeground.current) { scope.launch { drawerState.close() } }

    // 抽屉打开（菜单钮或左缘手势）即收键盘：侧边栏是导航面，不该压在键盘底下继续显示；
    // 输入框焦点保留（不 clearFocus），关抽屉后点输入框照常唤起。
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(drawerState) {
        snapshotFlow { drawerState.targetValue }.collect { target ->
            if (target == DrawerValue.Open) keyboard?.hide()
        }
    }

    val onMenuClick = remember(scope, drawerState) { { scope.launch { drawerState.open() }; Unit } }
    val pendingSwitch = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    val browserSlot: (@Composable (Modifier) -> Unit)? = remember(browserPane, uiState.sessionId, viewModel) {
        val sid = uiState.sessionId.orEmpty()
        if (browserPane != null) {
            { modifier -> browserPane(sid, modifier, viewModel::onBrowserTarget) }
        } else null
    }
    val taskBarState = rememberComposerTaskBarState(
        sessionId = uiState.sessionId,
        viewModel = viewModel,
        activeRunId = uiState.activeRunId,
        canPromote = uiState.flowNode == null,
    )
    val slashDraftActive = parseSlashDraftQuery(uiState.draft) != null
    LaunchedEffect(slashDraftActive) {
        if (slashDraftActive) taskBarState?.onSelect(null)
    }
    LaunchedEffect(slashHost.overlay) {
        if (slashHost.overlay != null) taskBarState?.onSelect(null)
    }
    ChatScreenMounts(
        uiState, viewModel, bundles.displayConfig, snackbarState,
        settingsRepository.fontSettings, settingsRepository::fontSettingsSnapshot,
        keepScreenOn = foreground && (uiState.generating || voiceState.isRecording),
    ) {
        ChatScreenFrame(
            currentAssistant = bundles.currentAssistant, hazeState = hazeState,
            drawerState = drawerState, pushSidebar = pushSidebar,
            onSessionClick = { id ->
                // 先后台预取目标会话、让抽屉顺滑收起后再切壳，避免抽屉挤压动画与双 MessageList 重组撞车
                if (id == uiState.sessionId) scope.launch { drawerState.close() }
                else if (onSessionSelect != null) { onSessionSelect(id); scope.launch { drawerState.close() } }
                else {
                    // 后台预取与抽屉收起并行，抽屉滑过主体（~130ms）即抢跑切壳，避开第 0 帧撞帧又消除等关完的迟钝感
                    viewModel.prefetchSession(id)
                    pendingSwitch[0]?.cancel()
                    val closeJob = scope.launch { drawerState.close() }
                    pendingSwitch[0] = scope.launch {
                        withTimeoutOrNull(130L) { closeJob.join() }
                        viewModel.onSessionSelect(id)
                    }
                }
            },
        ) {
            androidx.compose.runtime.CompositionLocalProvider(
                com.mine.mio.feature.chat.message.LocalStreamScrollPause provides viewModel::setStreamScrollPaused,
            ) {
            ChatScaffoldContent(
                uiState = uiState, composer = composer,
                effectiveConfig = effectiveConfig, configOwner = configOwner,
                displayConfig = bundles.displayConfig, skin = displaySkin,
                skinReady = displayScripts != null, homeWindow = viewModel.homeWindow, returning = returning,
                macroEvaluator = bundles.macroEvaluator, savedScroll = viewModel.sessionScrolls,
                scaffoldCaches = viewModel.scaffoldCaches,
                presentationPipeline = viewModel.presentationPipeline,
                onMenuClick = onMenuClick,
                onNewChatClick = onNewChatClick ?: viewModel::onNewChat, onRegenerate = viewModel::onRegenerate,
                onSwipeVersion = viewModel::onSwipeVersion, onDeleteMessage = viewModel::onDeleteMessage,
                onEditMessage = viewModel::onEditMessage,
                onExpandEdit = expandEditCallback,
                onLoadPage = viewModel::onLoadPage, onWarmPages = viewModel::onWarmPages, onJumpToLatest = viewModel::onJumpToLatest,
                // 后台中心子代理弹窗点行 → 进子代理会话页（app 壳接线；原配置区入口已退役）
                onOpenSubagent = onOpenSubagent,
                onOpenTraceDetail = onOpenTraceDetail,
                browserPane = browserSlot,
                taskBar = {
                    taskBarState?.let { state ->
                        ComposerTaskChipRail(state.tasks, state.expandedKey, state.onSelect)
                    }
                },
                taskOverlay = {
                    taskBarState?.let { state ->
                        ComposerTaskOverlayPanel(state.sessionId, state.tasks, state.expandedKey, onClose = { state.onSelect(null) })
                    }
                },
                slashOverlay = {
                    SlashCommandOverlayPanel(
                        overlay = slashHost.overlay,
                        hazeState = hazeState,
                        onRunCommand = { command -> slashHost.onTrigger(command, "") },
                        onDismiss = slashHost.onDismissOverlay,
                        onCopied = { snackbarState.show(it, com.mine.mio.core.designsystem.component.AppSnackbarType.Success) },
                    )
                },
                configMenuController = configMenuController,
            )
            }
        }
    }
}
