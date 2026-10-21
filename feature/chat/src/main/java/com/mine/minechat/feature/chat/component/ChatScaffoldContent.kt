package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarPlacement
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.message.LocalSnackbarState
import com.mine.minechat.feature.chat.LruMap
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.composer.ComposerBar
import com.mine.minechat.feature.chat.composer.ComposerBindings
import com.mine.minechat.feature.chat.composer.TodoCard
import com.mine.minechat.feature.chat.message.DisplaySkinHandle
import com.mine.minechat.feature.chat.message.LoadOlderChip
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.SavedScrollStore

/**
 * 聊天页内容骨架（自 ChatScreen.kt 拆出守行数上限）：Scaffold + 透明顶栏（[ChatTopBar]）
 * + 底部 [ComposerBar] + 会话切换转场（[ChatSessionSwitcher]）。无状态纯函数：状态与回调全部由
 * [ChatScreen 壳层] 下发；composer 专属回调/配置经 [ComposerBindings] 捆绑包整体过手（本层零拆包）。
 * 2026-09-26 ④ B批拆包：顶栏拆 [ChatTopBar]、会话切换器拆 [ChatSessionSwitcher]、
 * 签名 30 参 → 13 参（18 个 composer 专属参数收进捆绑包；有效 134 → ~44）。
 * 2026-09-27 阶段 5：内容槽改包 [Box]，顶部叠「正在加载更早」浮条（[LoadOlderChip]，**不进列表 item**），
 * [onLoadOlder] 经切换器透传给列表（旧槽不吃当前会话的分页态，同 `generating` 闸）。
 * 2026-10-02：提示条自 Scaffold snackbarHost 底部槽迁入内容 [Box] 顶部 overlay（Top 放置 + 玻璃一闸联动）。
 */
@Composable
internal fun ChatScaffoldContent(
    uiState: ChatUiState,
    composer: ComposerBindings,
    snackbarState: AppSnackbarState,
    displayConfig: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
    macroEvaluator: DisplayMacroEvaluator? = null,
    // 会话维度滚动位置记忆（像素级 index+offset 对，见 SavedScrollStore）：**寄存域在进程级宿主**
    // （跨 Home 真换页的 chat pane dispose 存活 + 跨进程落盘，见 ChatGenerationHost.sessionScrolls），
    // 本层只透传给 MessageList；默认 null = 无记忆（预览 / 未接线时退化为纯内存行为）
    savedScroll: SavedScrollStore? = null,
    onMenuClick: () -> Unit,
    onNewChatClick: () -> Unit,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onEditMessage: (String, String) -> Unit,
    // 阶段 5 分页：拼接更早一页（顶部预取 / 浮条共用同一入口；`hasOlder` 在 uiState 里）
    onLoadOlder: () -> Unit,
) {
    // 转场快照（像素级滚动记忆自 2026-09-25 Phase 3 起寄存于进程级宿主，见参数 savedScroll）：按会话缓存，跨 AnimatedContent 切换
    // 存活（普通 map 即可，无需响应式）。丢一次只是会话切换淡变不重播，无副作用 → 仍留本层 remember。
    // 2026-09-25 Phase 4：改 [LruMap] 加帽（见 [contentCacheMax]）+ 写入前**引用同一性**守卫。
    val contentCache = remember { LruMap<String, CachedContent>(contentCacheMax) }
    val currentSid = uiState.sessionId.orEmpty()

    // 每次 recompose 把「当前会话」内容刷进快照（只写当前槽，旧槽保留，供退出动画读旧内容）。
    // 先 get 一次：① 触碰 LRU 新鲜度 ⇒ 当前会话**永不成为逐出对象**（容量 4 > 2 槽，本就不会）；② 省掉同值重写。
    // 守卫用**引用同一性**而非 `==`：流式期每 chunk 都是新 List 实例 ⇒ 该写就写（对象极小，远低于同 chunk
    // 的解析成本）；而值未变的普通重组（如输入框打字引发）则一条不写。
    val cachedNow = contentCache[currentSid]
    if (cachedNow == null || cachedNow.messages !== uiState.messages || cachedNow.versions !== uiState.versions) {
        contentCache[currentSid] = CachedContent(uiState.messages, uiState.versions)
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            ChatTopBar(uiState = uiState, onMenuClick = onMenuClick, onNewChatClick = onNewChatClick)
        },
        bottomBar = {
            Column {
                // 任务清单进度卡（T2）：清单非空才出现（高度动画住卡内侧，见 TodoCard）
                TodoCard()
                ComposerBar(
                    draft = uiState.draft, attachments = uiState.attachments,
                    generating = uiState.generating, awaitingFirstToken = uiState.awaitingFirstToken,
                    bindings = composer,
                )
            }
        },
    ) { innerPadding ->
        // 内容槽 = 骨架内容 + 分页浮条 overlay + 顶部提示条：浮条**不进 LazyColumn item**（加 item 会整体平移下标，
        // 污染位置记忆与预取阈值，理由见 [LoadOlderChip]）；顶栏下方的位置由本层自消费 innerPadding 给出
        // 提示条通道（二十拍 2026-10-18）：消息树深处（代码卡长按复制等）经 [LocalSnackbarState] 直接发条
        CompositionLocalProvider(LocalSnackbarState provides snackbarState) {
            Box {
            ChatSessionSwitcher(
                uiState = uiState, contentCache = contentCache, displayConfig = displayConfig,
                skin = skin, macroEvaluator = macroEvaluator, savedScroll = savedScroll,
                onRegenerate = onRegenerate, onSwipeVersion = onSwipeVersion,
                onDeleteMessage = onDeleteMessage, onEditMessage = onEditMessage,
                onLoadOlder = onLoadOlder,
                innerPadding = innerPadding,
            )
            LoadOlderChip(
                visible = uiState.loadingOlder,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = innerPadding.calculateTopPadding() + Dimens.spacingM),
            )
            // 提示条（2026-10-02 自 Scaffold snackbarHost 底部槽迁入）：内容区顶部悬浮，同 LoadOlderChip 模式——
            // 聊天页视线焦点与键盘都在底部，报错落顶部更易被观察且 IME 免疫；语义双色恒 MineSolid 配方
            // （玻璃线已退出 snackbar 槽，方案 D7），glassBlur 仅选风格包；与分页浮条同现时本条 z 序在上（3s 瞬时重叠可接受）
            AppSnackbarHost(
                state = snackbarState,
                placement = AppSnackbarPlacement.Top,
                glassBlur = composer.glassBlur,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = innerPadding.calculateTopPadding()),
            )
            }
        }
    }
}

/**
 * 透明顶栏：标题（空白回退「新聊天」）+ 副标题（可空隐藏）+ 菜单 / 新建按钮。
 * 2026-09-26 ④ B批拆包自 [ChatScaffoldContent]。
 */
@Composable
private fun ChatTopBar(
    uiState: ChatUiState,
    onMenuClick: () -> Unit,
    onNewChatClick: () -> Unit,
) {
    CenterAlignedTopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = uiState.sessionTitle.ifBlank { stringResource(R.string.chat_new_chat_title) },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                uiState.headerSubtitle?.let { subtitle ->
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                        color = LocalContentColor.current.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        navigationIcon = {
            IconButton(onClick = onMenuClick) {
                Icon(
                    imageVector = AppIcons.Chat_Menu,
                    contentDescription = stringResource(R.string.chat_open_menu),
                )
            }
        },
        actions = {
            IconButton(onClick = onNewChatClick) {
                Icon(
                    imageVector = AppIcons.Chat_New,
                    contentDescription = stringResource(R.string.chat_new_chat),
                )
            }
        },
    )
}

/**
 * 会话切换转场 = 覆盖淡入 + 无缓存首切两段式（骨架 → 内容 Crossfade），2026-10-16 拆独立文件
 * `ChatSessionSwitcher.kt`（本文件撞 300 行硬门；转场常量 / [CachedContent] 快照随迁）。
 */

@Preview(showBackground = true)
@Composable
private fun ChatScaffoldContentPreview() {
    MineChatTheme {
        ChatScaffoldContent(
            uiState = ChatUiState(),
            composer = ComposerBindings(modelName = "gpt-4o"),
            snackbarState = rememberAppSnackbarState(),
            displayConfig = MessageDisplayConfig(),
            skin = null,
            onMenuClick = {},
            onNewChatClick = {},
            onRegenerate = {},
            onSwipeVersion = { _, _ -> },
            onDeleteMessage = {},
            onEditMessage = { _, _ -> },
            onLoadOlder = {},
        )
    }
}
