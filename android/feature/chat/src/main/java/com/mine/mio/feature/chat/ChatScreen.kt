package com.mine.mio.feature.chat

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.LocalEffectiveEffectPreferences
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.resolveEffectiveEffectPreferences
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.feature.chat.background.hasActiveChatRichBackground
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
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.androidx.compose.koinViewModel

internal enum class ChatChromeHazeSource { None, BackgroundOnly, LiveContent }

internal data class ChatBlurRouting(
    val backgroundSourceActive: Boolean,
    val messageListChromeSourceActive: Boolean,
    val bubbleHazeActive: Boolean,
    val chromeHazeSource: ChatChromeHazeSource,
)

internal fun resolveChatBlurRouting(
    target: ChromeBlurTarget,
    hasRichBackground: Boolean,
): ChatBlurRouting = when (target) {
    ChromeBlurTarget.None -> ChatBlurRouting(
        backgroundSourceActive = false,
        messageListChromeSourceActive = false,
        bubbleHazeActive = false,
        chromeHazeSource = ChatChromeHazeSource.None,
    )
    ChromeBlurTarget.BackgroundOnly -> if (hasRichBackground) {
        ChatBlurRouting(
            backgroundSourceActive = true,
            messageListChromeSourceActive = false,
            bubbleHazeActive = true,
            chromeHazeSource = ChatChromeHazeSource.BackgroundOnly,
        )
    } else {
        ChatBlurRouting(
            backgroundSourceActive = false,
            messageListChromeSourceActive = false,
            bubbleHazeActive = false,
            chromeHazeSource = ChatChromeHazeSource.None,
        )
    }
    ChromeBlurTarget.LiveContent -> ChatBlurRouting(
        backgroundSourceActive = true,
        messageListChromeSourceActive = true,
        bubbleHazeActive = true,
        chromeHazeSource = ChatChromeHazeSource.LiveContent,
    )
}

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
    browserPane: (@Composable (String, Modifier, (String) -> Unit, (Boolean) -> Unit) -> Unit)? = null,
) {
    val chrome by viewModel.chromeState.collectAsStateWithLifecycle()
    val shell by viewModel.shellState.collectAsStateWithLifecycle()
    // 进程级接线（定时唤醒/事件喂回）懒启动：首个聊天页进场才构造宿主整张图，冷启动不再付。
    LaunchedEffect(Unit) { ChatWiring.ensureStarted() }
    val foreground = LocalNavForeground.current

    // Route A/B 模糊分离：仅读 StyleKit 能力引脚（chromeBlurTarget）与非破坏性暂挂投影（LocalEffectiveEffectPreferences），
    // Route B 无富背景时传 null 触发颗粒+发丝降级；Route A 独立 chromeHazeState（背景 zIndex=0，消息列表 zIndex=1）。
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val hostEffective = LocalEffectiveEffectPreferences.current
    val kitSuspensions = LocalMioStyleKit.current.suspensions
    val activeSuspensions = remember(hostEffective.suspensions, kitSuspensions) {
        PreferenceSuspensions(
            suspendWallpaper = hostEffective.suspensions.suspendWallpaper || kitSuspensions.suspendWallpaper,
            suspendAvatarSurge = hostEffective.suspensions.suspendAvatarSurge || kitSuspensions.suspendAvatarSurge,
            suspendMessageAnimation = hostEffective.suspensions.suspendMessageAnimation || kitSuspensions.suspendMessageAnimation,
            suspendScrollBounce = hostEffective.suspensions.suspendScrollBounce || kitSuspensions.suspendScrollBounce,
            suspendMessageBubble = hostEffective.suspensions.suspendMessageBubble || kitSuspensions.suspendMessageBubble,
            suspendColorSchemeTransition = hostEffective.suspensions.suspendColorSchemeTransition || kitSuspensions.suspendColorSchemeTransition,
        )
    }
    val effectiveEffects = remember(shell.effectSettings, activeSuspensions) {
        resolveEffectiveEffectPreferences(
            effectSettings = shell.effectSettings,
            suspensions = activeSuspensions,
        )
    }
    val suspendsWallpaper = !effectiveEffects.showWallpaper || LocalSurfaceEngine.current.suspendsWallpaper
    val chromeBlurTarget = LocalMioStyleKit.current.chromeBlurTarget
    val hasRichBg = hasActiveChatRichBackground(
        settings = shell.chatBackground,
        nodeBackground = shell.nodeBackground,
        isLandscape = isLandscape,
        suspendsWallpaper = suspendsWallpaper,
    )
    val routing = remember(chromeBlurTarget, hasRichBg) {
        resolveChatBlurRouting(chromeBlurTarget, hasRichBg)
    }
    val backgroundHazeState = rememberHazeState()
    val chromeHazeState = rememberHazeState()
    val activeChromeHazeSource: HazeState? =
        if (routing.messageListChromeSourceActive) chromeHazeState else null
    val effectiveBgHaze: HazeState? =
        if (routing.bubbleHazeActive) backgroundHazeState else null
    val chromeHaze: HazeState? = when (routing.chromeHazeSource) {
        ChatChromeHazeSource.None -> null
        ChatChromeHazeSource.BackgroundOnly -> backgroundHazeState
        ChatChromeHazeSource.LiveContent -> chromeHazeState
    }
    val displayConfig = remember(shell.displayConfigBase, effectiveBgHaze, effectiveEffects) {
        applyEffectivePreferences(
            displayConfig = shell.displayConfigBase.copy(hazeState = effectiveBgHaze),
            effective = effectiveEffects,
        )
    }
    val projectedEffectSettings = remember(shell.effectSettings, effectiveEffects) {
        shell.effectSettings.copy(
            avatarSurge = effectiveEffects.avatarSurge,
            messageAnimation = effectiveEffects.messageAnimation,
            scrollBounce = effectiveEffects.scrollBounce,
        )
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    // 浏览器面板激活态（全屏/浮窗在场）：激活期间关掉抽屉边缘手势，横向拖拽（含网页滑块验证）留给 WebView，
    // 最小化态回调 false 不误伤抽屉手势；读取点在 ChatDrawerHost 内，重组范围收敛在抽屉宿主。
    val browserActive = remember { mutableStateOf(false) }
    val pushSidebar = shell.effectSettings.sidebarMode == SidebarMode.Push
    val scope = rememberCoroutineScope()
    val expandEditCallback = chatMessageEditor(viewModel, onPushTextEditorRoute)
    val notifyGate = rememberChatNotificationGate(viewModel.notifier)
    val snackbarState = rememberChatSnackbar(viewModel, chrome.sessionId)
    val voiceWiring = rememberVoiceInputWiring(viewModel.voiceInput, snackbarState, viewModel::onVoiceResult)
    val voiceState by voiceWiring.state.collectAsStateWithLifecycle()
    val configOwner = shell.configOwner
    val effectiveConfig = rememberSessionConfig(configOwner)
    val configMenuController = rememberConfigBoxMenuController()
    val permissions = ChatPermissions(
        sessionId = chrome.sessionId.orEmpty(),
        workspaceId = configOwner.workspaceId,
        enabled = onSessionSelect == null,
    )
    val openSessionConfig = remember(onOpenSessionConfig, configOwner) {
        { target: SessionConfigTarget, config: SessionConfig? ->
            onOpenSessionConfig(SessionConfigRoute(target, configOwner), config)
        }
    }
    val slashHost = rememberSlashCommandHostState(
        registry = viewModel.slashRegistry,
        draft = chrome.draft,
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
    val composer = rememberComposerBindings(
        viewModel = viewModel,
        notifyGate = notifyGate,
        modelName = shell.modelName,
        permissions = permissions,
        thinking = shell.thinking,
        contextRing = chrome.contextRing,
        hazeState = chromeHaze,
        effectSettings = projectedEffectSettings,
        sessionId = configOwner.sessionId.orEmpty(),
        assistants = shell.assistants,
        currentAssistant = shell.currentAssistant,
        onMountAssistant = viewModel::onMountAssistant,
        onHomeClick = onHomeClick,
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
    val browserSlot: (@Composable (Modifier) -> Unit)? = remember(browserPane, chrome.sessionId, viewModel) {
        val sid = chrome.sessionId.orEmpty()
        if (browserPane != null) {
            { modifier -> browserPane(sid, modifier, viewModel::onBrowserTarget) { browserActive.value = it } }
        } else null
    }
    val taskBarState = rememberComposerTaskBarState(
        sessionId = chrome.sessionId,
        viewModel = viewModel,
        activeRunId = chrome.activeRunId,
        canPromote = chrome.flowNode == null,
    )
    val slashDraftActive = parseSlashDraftQuery(chrome.draft) != null
    LaunchedEffect(slashDraftActive) { if (slashDraftActive) taskBarState?.onSelect(null) }
    LaunchedEffect(slashHost.overlay) { if (slashHost.overlay != null) taskBarState?.onSelect(null) }

    ChatScreenMounts(
        viewModel = viewModel,
        snackbarState = snackbarState,
        fontSettings = shell.fontSettings,
        keepScreenOn = foreground && (chrome.generating || voiceState.isRecording),
    ) {
        ChatScreenFrame(
            chatBackground = shell.chatBackground,
            nodeBackground = shell.nodeBackground,
            hazeState = backgroundHazeState,
            backdropHazeState = effectiveBgHaze,
            chromeHazeState = activeChromeHazeSource,
            drawerState = drawerState,
            browserActive = browserActive,
            pushSidebar = pushSidebar,
            onSessionClick = { id ->
                if (id == chrome.sessionId) scope.launch { drawerState.close() }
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
                    chrome = chrome,
                    composer = composer,
                    effectiveConfig = effectiveConfig,
                    configOwner = configOwner,
                    displayConfig = displayConfig,
                    preparedPagesFlow = viewModel.preparedPages,
                    savedScroll = viewModel.sessionScrolls,
                    historyCache = viewModel.historyCache,
                    onMenuClick = onMenuClick,
                    onNewChatClick = onNewChatClick ?: viewModel::onNewChat,
                    onRegenerate = viewModel::onRegenerate,
                    onSwipeVersion = viewModel::onSwipeVersion,
                    onDeleteMessage = viewModel::onDeleteMessage,
                    onEditMessage = viewModel::onEditMessage,
                    onUnfoldSummary = viewModel::onUnfoldSummary,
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
                            hazeState = chromeHaze,
                            onRunCommand = { command -> slashHost.onTrigger(command, "") },
                            onDismiss = slashHost.onDismissOverlay,
                            onCopied = { snackbarState.show(it, AppSnackbarType.Success) },
                        )
                    },
                    configMenuController = configMenuController,
                    messageListChromeHazeState = activeChromeHazeSource,
                )
            }
        }
    }
}
