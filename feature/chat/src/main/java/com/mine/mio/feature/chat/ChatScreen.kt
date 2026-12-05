package com.mine.mio.feature.chat

import androidx.activity.compose.BackHandler
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.feature.chat.component.ChatScaffoldContent
import com.mine.mio.feature.chat.component.ChatScreenFrame
import com.mine.mio.feature.chat.composer.ChatPermissions
import com.mine.mio.feature.chat.composer.ComposerTaskChipRail
import com.mine.mio.feature.chat.composer.ComposerTaskOverlayPanel
import com.mine.mio.feature.chat.composer.SlashCommandOverlayPanel
import com.mine.mio.feature.chat.composer.parseSlashDraftQuery
import com.mine.mio.feature.chat.composer.rememberComposerTaskBarState
import com.mine.mio.feature.chat.composer.rememberConfigBoxMenuController
import com.mine.mio.feature.chat.composer.rememberSlashCommandHostState
import com.mine.mio.feature.chat.message.LocalStreamScrollPause
import com.mine.mio.feature.chat.navigation.SessionConfigRoute
import com.mine.mio.feature.chat.navigation.SessionConfigTarget
import com.mine.mio.feature.chat.notify.rememberChatNotificationGate
import com.mine.mio.feature.chat.voice.rememberVoiceInputWiring
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.androidx.compose.koinViewModel

// 聊天页纯 UI 薄壳：零底层仓库直连，只消费 ChatViewModel 吐出的 uiState 与 shellState，并转发交互事件。
@Composable
fun ChatScreen(
    viewModel: ChatViewModel = koinViewModel(),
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
    val shell by viewModel.shellState.collectAsStateWithLifecycle()
    // 进程级接线（定时唤醒/事件喂回）懒启动：首个聊天页进场才构造宿主整张图，冷启动不再付。
    LaunchedEffect(Unit) { ChatWiring.ensureStarted() }
    val foreground = LocalNavForeground.current
    val returning = remember(viewModel, uiState.sessionId, foreground) {
        if (foreground) viewModel.captureHomeReturn() else null
    }
    LaunchedEffect(foreground) { if (foreground) viewModel.finishHomeReturn() }

    // 毛玻璃采样源：标在独立背景层 AssistantBackground 上（[ChatScreenFrame] 内），供输入框 / 气泡的 hazeBlur 采样
    val hazeState = rememberHazeState()
    val displayConfig = remember(shell.displayConfigBase, hazeState) {
        shell.displayConfigBase.copy(hazeState = hazeState)
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val pushSidebar = shell.effectSettings.sidebarMode == SidebarMode.Push
    val scope = rememberCoroutineScope()
    val expandEditCallback = chatMessageEditor(viewModel, onPushTextEditorRoute)
    val notifyGate = rememberChatNotificationGate(viewModel.notifier)
    val contextRing = remember(uiState.messages, shell.ringWindow) {
        computeContextRing(uiState.messages, shell.ringWindow)
    }
    val snackbarState = rememberChatSnackbar(viewModel, uiState.sessionId)
    val voiceWiring = rememberVoiceInputWiring(viewModel.voiceInput, snackbarState, viewModel::onVoiceResult)
    val voiceState by voiceWiring.state.collectAsStateWithLifecycle()
    val configOwner = shell.configOwner
    val effectiveConfig = rememberSessionConfig(configOwner)
    val configMenuController = rememberConfigBoxMenuController()
    val permissions = ChatPermissions(uiState.sessionId.orEmpty(), enabled = onSessionSelect == null)
    val openSessionConfig = remember(onOpenSessionConfig, configOwner) {
        { target: SessionConfigTarget, config: SessionConfig? ->
            onOpenSessionConfig(SessionConfigRoute(target, configOwner), config)
        }
    }
    val slashRegistry = remember {
        org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.mine.mio.core.domain.command.SlashCommandRegistry>()
    }
    val slashHost = rememberSlashCommandHostState(
        registry = slashRegistry,
        draft = uiState.draft,
        sessionId = configOwner.sessionId,
        assistantId = shell.currentAssistantId,
        modelId = shell.currentModelId,
        onOpenPermissionMenu = configMenuController::openPermission,
        onClearDraft = { viewModel.onDraftChange("") },
        onSendExpanded = { expanded -> viewModel.onDraftChange(expanded); notifyGate(); viewModel.onSendClick() },
        onNotice = { snackbarState.show(it, AppSnackbarType.Success) },
        onError = { snackbarState.show(it, AppSnackbarType.Error) },
        onReloadSession = viewModel::reloadDisplayed,
    )
    val onHome = remember(viewModel, onHomeClick) { { viewModel.openHome(onHomeClick) } }
    val composer = rememberComposerBindings(
        viewModel = viewModel,
        notifyGate = notifyGate,
        modelName = shell.modelName,
        permissions = permissions,
        thinking = shell.thinking,
        contextRing = contextRing,
        hazeState = hazeState,
        effectSettings = shell.effectSettings,
        sessionId = configOwner.sessionId.orEmpty(),
        onHomeClick = onHome,
        chatModels = shell.chatModels,
        currentModelId = shell.currentModelId,
        onModelSelect = viewModel::onModelSelect,
        onOpenSessionConfig = openSessionConfig,
        onOpenSessionMemory = onOpenSessionMemory,
        onOpenSessionAutomation = onOpenSessionAutomation,
        voice = voiceWiring,
        slashCommands = slashHost.commands,
        onSlashCommandClick = slashHost.onTrigger,
    )

    // 侧边栏打开时返回键优先关抽屉，避免落到返回栈把根页 Chat pop 掉退出 App。
    BackHandler(enabled = drawerState.isOpen && foreground) { scope.launch { drawerState.close() } }

    // 抽屉打开（菜单钮或左缘手势）即收键盘：侧边栏是导航面，不该压在键盘底下继续显示。
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(drawerState) {
        snapshotFlow { drawerState.targetValue }.collect { target ->
            if (target == DrawerValue.Open) keyboard?.hide()
        }
    }

    val onMenuClick = remember(scope, drawerState) { { scope.launch { drawerState.open() }; Unit } }
    val pendingSwitch = remember { arrayOfNulls<Job>(1) }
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
    LaunchedEffect(slashDraftActive) { if (slashDraftActive) taskBarState?.onSelect(null) }
    LaunchedEffect(slashHost.overlay) { if (slashHost.overlay != null) taskBarState?.onSelect(null) }

    ChatScreenMounts(
        viewModel = viewModel,
        snackbarState = snackbarState,
        fontSettings = shell.fontSettings,
        keepScreenOn = foreground && (uiState.generating || voiceState.isRecording),
    ) {
        ChatScreenFrame(
            currentAssistant = shell.currentAssistant,
            hazeState = hazeState,
            drawerState = drawerState,
            pushSidebar = pushSidebar,
            onSessionClick = { id ->
                if (id == uiState.sessionId) scope.launch { drawerState.close() }
                else if (onSessionSelect != null) { onSessionSelect(id); scope.launch { drawerState.close() } }
                else {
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
            CompositionLocalProvider(LocalStreamScrollPause provides viewModel::setStreamScrollPaused) {
                ChatScaffoldContent(
                    uiState = uiState,
                    composer = composer,
                    effectiveConfig = effectiveConfig,
                    configOwner = configOwner,
                    displayConfig = displayConfig,
                    skin = shell.displaySkin,
                    skinReady = shell.skinReady,
                    homeWindow = viewModel.homeWindow,
                    returning = returning,
                    macroEvaluator = viewModel.macroEvaluator,
                    savedScroll = viewModel.sessionScrolls,
                    scaffoldCaches = viewModel.scaffoldCaches,
                    presentationPipeline = viewModel.presentationPipeline,
                    onMenuClick = onMenuClick,
                    onNewChatClick = onNewChatClick ?: viewModel::onNewChat,
                    onRegenerate = viewModel::onRegenerate,
                    onSwipeVersion = viewModel::onSwipeVersion,
                    onDeleteMessage = viewModel::onDeleteMessage,
                    onEditMessage = viewModel::onEditMessage,
                    onExpandEdit = expandEditCallback,
                    onLoadPage = viewModel::onLoadPage,
                    onWarmPages = viewModel::onWarmPages,
                    onJumpToLatest = viewModel::onJumpToLatest,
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
                            onCopied = { snackbarState.show(it, AppSnackbarType.Success) },
                        )
                    },
                    configMenuController = configMenuController,
                )
            }
        }
    }
}
