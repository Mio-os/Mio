package com.mine.mio.feature.chat.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioScaffold
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import com.mine.mio.core.domain.session.HistoryPage
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.chat.ChatChromeState
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.composer.ComposerBar
import com.mine.mio.feature.chat.composer.ComposerBindings
import com.mine.mio.feature.chat.composer.ComposerGlass
import com.mine.mio.feature.chat.composer.ConfigBoxMenuController
import com.mine.mio.feature.chat.composer.SlashCommandPopup
import com.mine.mio.feature.chat.composer.LocalComposerGlass
import com.mine.mio.feature.chat.composer.SessionView
import com.mine.mio.feature.chat.composer.rememberConfigBoxMenuController
import com.mine.mio.feature.chat.history.SessionHistoryPane
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.parts.LocalActiveProcessSheetMessageId
import com.mine.mio.feature.chat.message.parts.LocalOpenProcessSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetHost
import com.mine.mio.feature.chat.message.parts.resolveSheetMessageAfterSessionChange
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 会话视图（对话 ↔ 轨迹 ↔ 统计）转场：与会话切换同频，先清场再轻量同向落位
private const val viewExitMillis = 85
private const val viewEnterDelayMillis = 45
private const val viewEnterMillis = 165
private const val composerExitSlideMillis = 110
private const val composerEnterSlideDelayMillis = 35
private const val composerEnterSlideMillis = 180
private val viewSwitchShift = 14.dp

// 聊天页内容骨架：Scaffold + 悬浮顶栏+ ComposerBar + 会话切换转场；无状态纯函数，状态与回调由 ChatScreen 壳层下发
@Composable
internal fun ChatScaffoldContent(
    chrome: ChatChromeState,
    composer: ComposerBindings,
    displayConfig: MessageDisplayConfig,
    preparedPagesFlow: StateFlow<Map<String, PreparedChatContent>> = remember { MutableStateFlow(emptyMap()) },
    // 会话维度滚动位置记忆（像素级 index+offset 对）：寄存域在进程级宿主，本层只透传给 MessageList；默认 null = 无记忆
    savedScroll: SavedScrollStore? = null,
    onMenuClick: () -> Unit,
    onNewChatClick: () -> Unit,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onEditMessage: (String, String) -> Unit,
    onUnfoldSummary: (String) -> Unit = {},
    // 编辑进全屏编辑器（app 层注入导航）；null ⇒ 消息更多面板里退回内置小框
    onExpandEdit: ((String, String) -> Unit)? = null,
    // 分页：拼接更早一页（顶部预取 / 浮条共用同一入口）
    onLoadPage: (Boolean) -> Unit,
    onWarmPages: (Boolean) -> Unit = {},
    onJumpToLatest: () -> Unit = {},
    // 后台中心子代理弹窗点行 → 进子代理会话页（app 壳接线；默认空 = 预览/无路由场景）
    onOpenSubagent: (String) -> Unit = {},
    onOpenTraceDetail: (String, com.mine.mio.core.domain.session.TraceRecord) -> Unit = { _, _ -> },
    taskBar: @Composable () -> Unit = {},
    taskOverlay: @Composable () -> Unit = {},
    slashOverlay: @Composable () -> Unit = {},
    configMenuController: ConfigBoxMenuController = rememberConfigBoxMenuController(),
    browserPane: (@Composable (Modifier) -> Unit)? = null,
    effectiveConfig: SessionConfig? = null,
    configOwner: SessionConfigOwner? = null,
    historyCache: LruMap<String, HistoryPage> = remember { LruMap(12) },
    messageListChromeHazeState: HazeState? = null,
) {
    // 轨迹/统计页缓存由进程级 ChatGenerationHost 寄存，跨 Nav3 压栈保活，节点切换自动清场
    var view by rememberSaveable(configOwner) { mutableStateOf(SessionView.Chat) }
    // 执行过程底抽屉宿主状态（整页唯一 ModalBottomSheet 实例）：
    // 懒创建新聊天原地转正（null -> realSessionId）保持抽屉打开，仅跨真实会话切换时自动清零。
    var activeProcessSheetMessageId by rememberSaveable { mutableStateOf<String?>(null) }
    var lastSheetSessionId by remember { mutableStateOf(chrome.sessionId) }
    if (chrome.sessionId != lastSheetSessionId) {
        activeProcessSheetMessageId = resolveSheetMessageAfterSessionChange(
            currentMessageId = activeProcessSheetMessageId,
            previousSessionId = lastSheetSessionId,
            nextSessionId = chrome.sessionId,
        )
        lastSheetSessionId = chrome.sessionId
    }
    val openProcessSheet = remember { { id: String -> activeProcessSheetMessageId = id } }

    // 切离对话视图时收起键盘与过程抽屉，避免输入法或浮层压在轨迹/统计列表上
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(view) {
        if (view != SessionView.Chat) {
            keyboard?.hide()
            activeProcessSheetMessageId = null
        }
    }

    // 任务栏与输入框共用输入区表面配置。
    val composerGlass = remember(composer.hazeState) {
        ComposerGlass(composer.hazeState)
    }

    CompositionLocalProvider(
        LocalComposerGlass provides composerGlass,
        LocalOpenProcessSheet provides openProcessSheet,
        LocalActiveProcessSheetMessageId provides activeProcessSheetMessageId,
    ) {
        Box {
            var bottomBarHeightPx by remember { mutableIntStateOf(0) }
            MioScaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0),
                bottomBar = {
                    AnimatedVisibility(
                        visible = view == SessionView.Chat,
                        enter = fadeIn(mioTween(viewEnterMillis, delayMillis = viewEnterDelayMillis, easing = FastOutSlowInEasing)) +
                            slideInVertically(
                                mioTween(composerEnterSlideMillis, delayMillis = composerEnterSlideDelayMillis, easing = FastOutSlowInEasing),
                            ) { it / 2 },
                        exit = fadeOut(mioTween(viewExitMillis, easing = FastOutSlowInEasing)) +
                            slideOutVertically(mioTween(composerExitSlideMillis, easing = FastOutSlowInEasing)) { it / 2 },
                    ) {
                        Column(
                            modifier = Modifier.onSizeChanged { bottomBarHeightPx = it.height },
                        ) {
                            taskBar()
                            ComposerBar(
                                draft = chrome.draft, attachments = chrome.attachments,
                                generating = chrome.generating,
                                awaitingFirstToken = chrome.awaitingFirstToken,
                                bindings = composer,
                            )
                        }
                    }
                },
            ) { innerPadding ->
                // 简洁顶栏只改变首项位置，浏览器独立叠放，不参与聊天布局测量。
                val density = LocalDensity.current
                val statusBarTop = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
                val floatingTopBarSpace = LocalMioStyleKit.current.chatStageRenderer.topBarHeight + MaterialTheme.mioSpacing.s
                val viewShiftPx = with(density) { viewSwitchShift.roundToPx() }
                val motion = androidx.compose.material3.MaterialTheme.mioMotion
                val reducedMotion = LocalReducedMotion.current
                Box {
                    AnimatedContent(
                        targetState = view,
                        modifier = Modifier
                            .clipToBounds()
                            .then(
                                if (messageListChromeHazeState != null) {
                                    Modifier.hazeSource(messageListChromeHazeState, zIndex = 1f)
                                } else {
                                    Modifier
                                },
                            ),
                        transitionSpec = {
                            val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                            val enter = fadeIn(motion.tweenSpec(viewEnterMillis, delayMillis = viewEnterDelayMillis, easing = FastOutSlowInEasing, reducedMotion = reducedMotion)) +
                                slideInHorizontally(motion.tweenSpec(viewEnterMillis, delayMillis = viewEnterDelayMillis, easing = FastOutSlowInEasing, reducedMotion = reducedMotion)) {
                                    viewShiftPx * dir
                                }
                            val exit = fadeOut(motion.tweenSpec(viewExitMillis, easing = FastOutSlowInEasing, reducedMotion = reducedMotion)) +
                                slideOutHorizontally(motion.tweenSpec(viewExitMillis, easing = FastOutSlowInEasing, reducedMotion = reducedMotion)) { -viewShiftPx * dir }
                            (enter togetherWith exit) using null
                        },
                        label = "session-view-switch",
                    ) { targetView ->
                        if (targetView == SessionView.Chat) ChatSessionSwitcher(
                            chrome = chrome, preparedPagesFlow = preparedPagesFlow,
                            displayConfig = displayConfig, savedScroll = savedScroll,
                            onRegenerate = onRegenerate, onSwipeVersion = onSwipeVersion,
                            onDeleteMessage = onDeleteMessage, onEditMessage = onEditMessage,
                            onUnfoldSummary = onUnfoldSummary,
                            onExpandEdit = onExpandEdit,
                            onLoadPage = onLoadPage, onWarmPages = onWarmPages, onJumpToLatest = onJumpToLatest,
                            innerPadding = innerPadding,
                            contentTopInset = statusBarTop + floatingTopBarSpace,
                        )
                        else {
                            var paneSessionId by remember { mutableStateOf(chrome.sessionId) }
                            if (targetView == view) paneSessionId = chrome.sessionId
                            SessionHistoryPane(
                                sessionId = paneSessionId,
                                view = targetView,
                                top = statusBarTop + floatingTopBarSpace,
                                cachedPage = paneSessionId?.let { historyCache[it] },
                                onPageLoaded = { sid, page -> historyCache[sid] = page },
                                onOpenTraceDetail = onOpenTraceDetail,
                            )
                        }
                    }
                    // 简洁形态顶栏：纯平通透叠在内容之上（零顶部渐隐遮罩、零布局高度），由当前 StylePack.chatStageRenderer 承载表面与状态栏让位
                    ChatTopBar(
                        sessionId = chrome.sessionId,
                        view = view, select = { view = it },
                        composer = composer,
                        effectiveConfig = effectiveConfig,
                        configOwner = configOwner,
                        onMenuClick = onMenuClick,
                        onNewChatClick = onNewChatClick,
                        onOpenSubagent = onOpenSubagent,
                        configMenuController = configMenuController,
                        topInsetHeight = statusBarTop,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                    if (view == SessionView.Chat) {
                        val gateWorkspaceId = resolveGateWorkspaceId(effectiveConfig, configOwner)
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .padding(top = statusBarTop + floatingTopBarSpace),
                            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                        ) {
                            WorkspaceHooksGateHost(workspaceId = gateWorkspaceId)
                            WorkspaceProjectSkillsGateHost(workspaceId = gateWorkspaceId)
                        }
                    }
                }
            }
            // 独立上层悬浮层：承载 5 类任务展开卡与斜杠命令面板，锚定在输入栏与小胶囊条正上方，
            // 不参与 Scaffold.bottomBar 高度测量，展开/收起零顶起聊天记录。
            if (view == SessionView.Chat) {
                val overlayBottom = with(LocalDensity.current) { bottomBarHeightPx.toDp() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = overlayBottom),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        taskOverlay()
                        slashOverlay()
                        SlashCommandPopup(
                            draft = chrome.draft,
                            commands = composer.slashCommands,
                            hazeState = composer.hazeState,
                            onCommandClick = composer.onSlashCommandClick,
                        )
                    }
                }
            }
            if (view == SessionView.Chat) browserPane?.invoke(Modifier.matchParentSize())
            val sheetMessageId = activeProcessSheetMessageId
            if (sheetMessageId != null && view == SessionView.Chat) {
                ProcessExecutionSheetHost(
                    messageId = sheetMessageId,
                    sessionId = chrome.sessionId,
                    generating = chrome.generating,
                    sessionLoading = chrome.sessionLoading,
                    preparedPagesFlow = preparedPagesFlow,
                    displayConfig = displayConfig,
                    onDismiss = { activeProcessSheetMessageId = null },
                )
            }
        }
    }
}

// 会话切换转场与快照定义在 ChatSessionSwitcher.kt，预热缓存定义在 PreparedChatContent.kt

internal fun resolveGateWorkspaceId(
    effectiveConfig: SessionConfig?,
    configOwner: SessionConfigOwner?,
): String? =
    effectiveConfig?.workspaceId?.takeIf(String::isNotBlank)
        ?: configOwner?.workspaceId?.takeIf(String::isNotBlank)

@Preview(showBackground = true)
@Composable
private fun ChatScaffoldContentPreview() {
    MioTheme {
        ChatScaffoldContent(
            chrome = ChatChromeState(),
            composer = ComposerBindings(modelName = "gpt-4o"),
            displayConfig = MessageDisplayConfig(),
            onMenuClick = {},
            onNewChatClick = {},
            onRegenerate = {},
            onSwipeVersion = { _, _ -> },
            onDeleteMessage = {},
            onEditMessage = { _, _ -> },
            onLoadPage = {},
        )
    }
}
