package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.LruMap
import com.mine.minechat.feature.chat.composer.ComposerBar
import com.mine.minechat.feature.chat.composer.ComposerBindings
import com.mine.minechat.feature.chat.composer.ComposerGlass
import com.mine.minechat.feature.chat.composer.LocalComposerGlass
import com.mine.minechat.feature.chat.composer.PromptModeViewModel
import com.mine.minechat.feature.chat.composer.TodoCard
import com.mine.minechat.feature.chat.message.DisplaySkinHandle
import com.mine.minechat.feature.chat.message.LoadOlderChip
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.SavedScrollStore
import org.koin.androidx.compose.koinViewModel

// 聊天页内容骨架：Scaffold + 顶栏（普通 / 简洁悬浮两形态）+ ComposerBar + 会话切换转场；无状态纯函数，状态与回调由 ChatScreen 壳层下发
@Composable
internal fun ChatScaffoldContent(
    uiState: ChatUiState,
    composer: ComposerBindings,
    displayConfig: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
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
    onLoadOlder: () -> Unit,
    // 顶栏布局：简洁（悬浮圆按钮，默认）/ 普通（标题顶栏）
    chatHeaderStyle: ChatHeaderStyle = ChatHeaderStyle.Simple,
    // 后台中心子代理弹窗点行 → 进子代理会话页（app 壳接线；默认空 = 预览/无路由场景）
    onOpenSubagent: (String) -> Unit = {},
    // 任务清单卡可被会话作用域页替换（子代理页复用本骨架时不读全局 selectedSessionId）
    todoCard: @Composable () -> Unit = { TodoCard() },
    // 排队条（生成中的 followup）：与 todoCard 同槽；默认空实现（子代理页不显示）
    queueCard: @Composable () -> Unit = {},
) {
    // 转场快照：按会话缓存（LruMap 加帽），跨 AnimatedContent 切换存活，供退出动画读旧内容
    val contentCache = remember { LruMap<String, CachedContent>(contentCacheMax) }
    val currentSid = uiState.sessionId.orEmpty()

    // 每次 recompose 把「当前会话」内容刷进快照（只写当前槽，旧槽保留）；守卫用引用同一性而非 ==，
    // 流式期每 chunk 都是新 List 实例该写就写，值未变的普通重组一条不写
    val cachedNow = contentCache[currentSid]
    if (cachedNow == null || cachedNow.messages !== uiState.messages || cachedNow.versions !== uiState.versions) {
        contentCache[currentSid] = CachedContent(uiState.messages, uiState.versions)
    }

    val promptModeViewModel: PromptModeViewModel = koinViewModel()
    val effectiveConfig by promptModeViewModel.effectiveConfig.collectAsStateWithLifecycle()
    // 玻璃配置广播：待发送/任务清单卡读 LocalComposerGlass 接输入框同槽表面（记 key 防每重组换新实例）
    val composerGlass = remember(composer.hazeState) {
        ComposerGlass(composer.hazeState)
    }

    CompositionLocalProvider(
        LocalComposerGlass provides composerGlass,
        // 表面引擎：玻璃偏好页面级注入一次，消息树/输入栏/顶栏/菜单全树读 LocalSurfaceEngine
        LocalSurfaceEngine provides rememberSurfaceEngine(composer.glassBlur),
    ) {
    Scaffold(
        containerColor = Color.Transparent,
        // 全出血关键：contentWindowInsets 默认含系统状态栏，简洁形态显式清空，由本层两级自行让位；
        // 普通形态保持默认（topBar 有实体高度，innerPadding.top 语义本就正确）
        contentWindowInsets = if (chatHeaderStyle == ChatHeaderStyle.Simple) {
            WindowInsets(0)
        } else {
            ScaffoldDefaults.contentWindowInsets
        },
        topBar = {
            // 顶栏两形态：普通 = 占布局高度的顶栏；简洁 = 悬浮叠进 content Box，topBar 槽留空
            if (chatHeaderStyle == ChatHeaderStyle.Normal) {
                ChatTopBarNormal(
                    uiState = uiState,
                    composer = composer,
                    effectiveConfig = effectiveConfig,
                    onMenuClick = onMenuClick,
                    onNewChatClick = onNewChatClick,
                    onOpenSubagent = onOpenSubagent,
                )
            }
        },
        bottomBar = {
            Column {
                // 排队条（生成中 followup）：与任务卡同槽，排队消息不进 Chat
                queueCard()
                // 任务清单进度卡：清单非空才出现（高度动画住卡内侧）
                todoCard()
                ComposerBar(
                    draft = uiState.draft, attachments = uiState.attachments,
                    generating = uiState.generating, awaitingFirstToken = uiState.awaitingFirstToken,
                    bindings = composer,
                    effectiveConfig = effectiveConfig,
                )
            }
        },
    ) { innerPadding ->
        // 简洁形态 = 全出血两层让位：① 容器内衬清零（视口铺到屏幕最顶）；② 首项起点 = 状态栏 + 悬浮顶栏高度，只推后起点不阻挡滚动穿越
        // 普通形态原样沿用 innerPadding
        val statusBarTop = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
        val floatingTopBarSpace = chatTopBarFloatingHeight + Dimens.spacingS
        val listInnerPadding = if (chatHeaderStyle == ChatHeaderStyle.Simple) {
            PaddingValues(
                start = innerPadding.calculateStartPadding(LocalLayoutDirection.current),
                // 关键：容器 top 恒 0 —— 视口铺到屏幕最顶，消息才能从状态栏底下穿过
                top = 0.dp,
                end = innerPadding.calculateEndPadding(LocalLayoutDirection.current),
                bottom = innerPadding.calculateBottomPadding(),
            )
        } else {
            innerPadding
        }
        // 首项起点内衬：状态栏 + 悬浮顶栏两条，只作用于 contentPadding（不缩视口）
        val listContentTopInset = if (chatHeaderStyle == ChatHeaderStyle.Simple) {
            statusBarTop + floatingTopBarSpace
        } else {
            0.dp
        }
        // 顶部同层浮层（分页浮条）要让开整条：普通形态顶栏已占布局高度，简洁形态要自己躲
        val overlayTopPadding = listInnerPadding.calculateTopPadding() + listContentTopInset +
            if (chatHeaderStyle == ChatHeaderStyle.Simple) Dimens.spacingS else Dimens.spacingM
        // 内容槽 = 骨架内容 + 分页浮条 overlay：浮条不进 LazyColumn item（会平移下标、污染位置记忆与预取阈值）
        Box {
            ChatSessionSwitcher(
                uiState = uiState, contentCache = contentCache, displayConfig = displayConfig,
                skin = skin, macroEvaluator = macroEvaluator, savedScroll = savedScroll,
                onRegenerate = onRegenerate, onSwipeVersion = onSwipeVersion,
                onDeleteMessage = onDeleteMessage, onEditMessage = onEditMessage,
                onExpandEdit = onExpandEdit,
                onLoadOlder = onLoadOlder,
                innerPadding = listInnerPadding,
                contentTopInset = listContentTopInset,
            )
            LoadOlderChip(
                visible = uiState.loadingOlder,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    // 简洁形态顶栏不占布局高度 ⇒ 浮条按浮动顶栏常量让位，避免压在圆按钮上
                    .padding(top = overlayTopPadding),
            )
            // 简洁形态顶栏：叠在内容之上（零布局高度），命中区为侧栏按钮与右侧胶囊
            if (chatHeaderStyle == ChatHeaderStyle.Simple) {
                ChatTopBarSimple(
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
            onLoadOlder = {},
            chatHeaderStyle = ChatHeaderStyle.Simple,
        )
    }
}
