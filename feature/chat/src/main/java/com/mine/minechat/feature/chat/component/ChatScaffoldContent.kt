package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.feature.chat.composer.SessionView
import com.mine.minechat.feature.chat.history.SessionHistoryPane
import com.mine.minechat.feature.chat.navigation.LocalSessionDirectoryEditor
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.LruMap
import com.mine.minechat.feature.chat.composer.ComposerBar
import com.mine.minechat.feature.chat.composer.ComposerBindings
import com.mine.minechat.feature.chat.composer.ComposerGlass
import com.mine.minechat.feature.chat.composer.LocalComposerGlass
import com.mine.minechat.feature.chat.message.DisplaySkinHandle
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.SavedScrollStore

// 聊天页内容骨架：Scaffold + 悬浮顶栏+ ComposerBar + 会话切换转场；无状态纯函数，状态与回调由 ChatScreen 壳层下发
@Composable
internal fun ChatScaffoldContent(
    uiState: ChatUiState,
    composer: ComposerBindings,
    displayConfig: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
    skinReady: Boolean = true,
    macroEvaluator: DisplayMacroEvaluator? = null,
    // 会话维度滚动位置记忆（像素级 index+offset 对）：寄存域在进程级宿主，本层只透传给 MessageList；默认 null = 无记忆
    savedScroll: SavedScrollStore? = null,
    onMenuClick: () -> Unit,
    onNewChatClick: () -> Unit,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onEditMessage: (String, String) -> Unit,
    // 编辑进全屏编辑器（app 层注入导航）；null ⇒ 消息更多面板里退回内置小框
    onExpandEdit: ((String, String) -> Unit)? = null,
    // 分页：拼接更早一页（顶部预取 / 浮条共用同一入口）
    onLoadPage: (Boolean) -> Unit,
    onWarmPages: (Boolean) -> Unit = {},
    onJumpToLatest: () -> Unit = {},
    // 后台中心子代理弹窗点行 → 进子代理会话页（app 壳接线；默认空 = 预览/无路由场景）
    onOpenSubagent: (String) -> Unit = {},
    taskBar: @Composable () -> Unit = {},
    browserPane: (@Composable (Modifier) -> Unit)? = null,
    effectiveConfig: SessionConfig? = null,
    configOwner: SessionConfigOwner? = null,
    homeWindow: HomeChatWindow? = null,
    returning: HomeChatWindow.Window? = null,
) {
    // 转场快照：按会话缓存（LruMap 加帽），跨 AnimatedContent 切换存活，供退出动画读旧内容
    var view by rememberSaveable(configOwner) { mutableStateOf(SessionView.Chat) }
    var editDirectory by rememberSaveable(configOwner) { mutableStateOf(false) }
    var focusRun by rememberSaveable(configOwner) { mutableStateOf<String?>(null) }
    val contentCache = remember { LruMap<String, CachedContent>(contentCacheMax) }

    // 任务栏与输入框共用输入区表面配置。
    val composerGlass = remember(composer.hazeState) {
        ComposerGlass(composer.hazeState)
    }

    CompositionLocalProvider(
        LocalComposerGlass provides composerGlass,
        // 表面引擎：玻璃偏好页面级注入一次，消息树/输入栏/顶栏/菜单全树读 LocalSurfaceEngine
        LocalSurfaceEngine provides rememberSurfaceEngine(composer.glassBlur),
    ) {
        Box {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0),
                bottomBar = {
                    if (view == SessionView.Chat) Column {
                        taskBar()
                        ComposerBar(
                            draft = uiState.draft, attachments = uiState.attachments,
                            generating = uiState.generating, awaitingFirstToken = uiState.awaitingFirstToken,
                            bindings = composer,
                        )
                    }
                },
            ) { innerPadding ->
                // 简洁顶栏只改变首项位置，浏览器独立叠放，不参与聊天布局测量。
                val statusBarTop = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
                val floatingTopBarSpace = chatTopBarFloatingHeight + Dimens.spacingS
                Box {
                    if (view == SessionView.Chat) ChatSessionSwitcher(
                        homeWindow = homeWindow, returning = returning,
                        uiState = uiState, contentCache = contentCache, displayConfig = displayConfig,
                        skin = skin, skinReady = skinReady, macroEvaluator = macroEvaluator, savedScroll = savedScroll,
                        onRegenerate = onRegenerate, onSwipeVersion = onSwipeVersion,
                        onDeleteMessage = onDeleteMessage, onEditMessage = onEditMessage,
                        onExpandEdit = onExpandEdit,
                        onLoadPage = onLoadPage, onWarmPages = onWarmPages, onJumpToLatest = onJumpToLatest,
                        innerPadding = innerPadding,
                        contentTopInset = statusBarTop + floatingTopBarSpace,
                    )
                    else androidx.compose.runtime.key(configOwner) {
                        SessionHistoryPane(uiState.sessionId, view, statusBarTop + floatingTopBarSpace, focusRun) { run ->
                            focusRun = run; view = SessionView.Trace
                        }
                    }
                    // 简洁形态顶栏：叠在内容之上（零布局高度），命中区为侧栏按钮与右侧胶囊
                    ChatTopBar(
                        view = view, select = { focusRun = null; view = it }, editDirectory = { editDirectory = true },
                        composer = composer,
                        effectiveConfig = effectiveConfig,
                        onMenuClick = onMenuClick,
                        onNewChatClick = onNewChatClick,
                        onOpenSubagent = onOpenSubagent,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            // 状态栏（edge-to-edge）让位：悬浮顶栏必须自己躲开刘海/状态栏
                            .windowInsetsPadding(WindowInsets.statusBars),
                    )
                }
            }
            if (editDirectory && configOwner != null) LocalSessionDirectoryEditor.current(configOwner) { editDirectory = false }
            if (view == SessionView.Chat) browserPane?.invoke(Modifier.matchParentSize())
        }
    }
}

// 会话切换转场（覆盖淡入 + 无缓存首切两段式）拆独立文件 ChatSessionSwitcher.kt，CachedContent 快照随迁

@Preview(showBackground = true)
@Composable
private fun ChatScaffoldContentPreview() {
    MineChatTheme {
        ChatScaffoldContent(
            uiState = ChatUiState(),
            composer = ComposerBindings(modelName = "gpt-4o"),
            displayConfig = MessageDisplayConfig(),
            skin = null,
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
