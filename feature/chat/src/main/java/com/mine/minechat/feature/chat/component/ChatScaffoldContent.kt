package com.mine.minechat.feature.chat.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.LruMap
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.composer.ComposerBar
import com.mine.minechat.feature.chat.composer.ComposerBindings
import com.mine.minechat.feature.chat.message.LoadOlderChip
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.MessageList
import com.mine.minechat.feature.chat.message.SavedScrollStore

// 会话切换时旧内容淡出时长（ms）
private const val sessionSwitchFadeOutMillis = 30

/**
 * 转场快照缓存容量（2026-09-25 Phase 4）：AnimatedContent 同时**最多 2 槽**（新 + 退出中的旧），
 * 4 = 2 槽 + 连点余量。只持引用（真正的内存大户是 ChatSessionManager 的 messages/versions，
 * 那边已由 `LruMap(8)` 加帽）⇒ 本帽是**卫生级**，防连点几十次时表无限增长，不当性能修复宣传。
 */
private const val contentCacheMax = 4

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
    displayScripts: List<RegexScript>,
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
            ComposerBar(
                draft = uiState.draft, attachments = uiState.attachments,
                generating = uiState.generating, awaitingFirstToken = uiState.awaitingFirstToken,
                bindings = composer,
            )
        },
    ) { innerPadding ->
        // 内容槽 = 骨架内容 + 分页浮条 overlay + 顶部提示条：浮条**不进 LazyColumn item**（加 item 会整体平移下标，
        // 污染位置记忆与预取阈值，理由见 [LoadOlderChip]）；顶栏下方的位置由本层自消费 innerPadding 给出
        Box {
            ChatSessionSwitcher(
                uiState = uiState, contentCache = contentCache, displayConfig = displayConfig,
                displayScripts = displayScripts, macroEvaluator = macroEvaluator, savedScroll = savedScroll,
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
            // 聊天页视线焦点与键盘都在底部，报错落顶部更易被观察且 IME 免疫；玻璃跟全局 glassBlur 一闸，
            // 采样源搭 composer 捆绑包便车（hazeState）；与分页浮条同现时本条 z 序在上（3s 瞬时重叠可接受）
            AppSnackbarHost(
                state = snackbarState,
                placement = AppSnackbarPlacement.Top,
                glassBlur = composer.glassBlur,
                hazeState = composer.hazeState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = innerPadding.calculateTopPadding()),
            )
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
 * 会话切换 = 覆盖淡入：旧内容从转场第一帧起 30ms 内快速淡出让位（不静止、不拖时间），新内容 140ms 淡入盖住；
 * 旧槽渲染 [contentCache] 的旧会话快照、新槽渲染新会话，避免读全局 messages 导致的残留/闪烁。
 * 2026-09-26 ④ B批拆包自 [ChatScaffoldContent]。
 */
@Composable
private fun ChatSessionSwitcher(
    uiState: ChatUiState,
    contentCache: LruMap<String, CachedContent>,
    displayConfig: MessageDisplayConfig,
    displayScripts: List<RegexScript>,
    macroEvaluator: DisplayMacroEvaluator?,
    savedScroll: SavedScrollStore?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onEditMessage: (String, String) -> Unit,
    onLoadOlder: () -> Unit,
    innerPadding: PaddingValues,
) {
    AnimatedContent(
        targetState = uiState.sessionId,
        transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(sessionSwitchFadeOutMillis)) },
        label = "session-switch",
    ) { sid ->
        val cached = contentCache[sid.orEmpty()] ?: CachedContent(uiState.messages, uiState.versions)
        MessageList(
            messages = cached.messages,
            generating = if (sid == uiState.sessionId) uiState.generating else false,
            awaitingFirstToken = if (sid == uiState.sessionId) uiState.awaitingFirstToken else false,
            versions = cached.versions,
            displayScripts = displayScripts,
            macroEvaluator = macroEvaluator,
            onRegenerate = onRegenerate,
            onSwipeVersion = onSwipeVersion,
            onDelete = onDeleteMessage,
            onEdit = onEditMessage,
            innerPadding = innerPadding,
            config = displayConfig,
            sessionId = sid,
            savedScroll = savedScroll,
            // 旧槽（正在淡出的会话）不吃当前会话的分页态：与 generating / awaitingFirstToken 同款闸
            hasOlder = sid == uiState.sessionId && uiState.hasOlder,
            onLoadOlder = onLoadOlder,
        )
    }
}

/**
 * 转场快照：某会话的消息 + 版本（供 AnimatedContent 旧槽在退出动画期间渲染旧内容）。
 *
 * ⚠ 为何不用「把 `targetState` 直接换成持有内容的 data class」这种更"优雅"的写法（本层就能省掉 map）：
 * data class 的 `equals` 会对 `List<ChatMessage>` **逐元素深比较**，流式期每 chunk 触发一次
 * 全列表比较（正是本缓存要躲的成本），除非再自定义"引用同一性 equals"——把 equals 语义改得与
 * data class 的直觉相反，风险不抵收益。故维持 map + 引用同一性守卫。
 */
private data class CachedContent(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
)

@Preview(showBackground = true)
@Composable
private fun ChatScaffoldContentPreview() {
    MineChatTheme {
        ChatScaffoldContent(
            uiState = ChatUiState(),
            composer = ComposerBindings(modelName = "gpt-4o"),
            snackbarState = rememberAppSnackbarState(),
            displayConfig = MessageDisplayConfig(),
            displayScripts = emptyList(),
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
