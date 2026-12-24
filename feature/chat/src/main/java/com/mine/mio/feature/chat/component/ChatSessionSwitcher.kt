package com.mine.mio.feature.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.LocalColdStartReady
import com.mine.mio.feature.chat.ChatChromeState
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.toChromeState
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageGenerationState
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.message.MessageListActions
import com.mine.mio.feature.chat.message.MessagePagingState
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import com.mine.mio.feature.chat.message.SessionLoadingSkeleton
import com.mine.mio.feature.chat.message.parts.LocalSentImageSizes
import com.mine.mio.feature.chat.pipeline.CachedContent
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

// 冷会话加载骨架延迟阈值：短于 120ms 命中磁盘/本地回包时不闪骨架
private const val sessionSkeletonDelayMillis = 120L

// 纯只读会话切换转场壳：零 koinInject、零组合期 submit() 与缓存写副作用；
// 将 preparedPagesFlow 的收集收口在本层内部，流式吐字期间仅重组消息列表，绝不向上牵连 ChatScreen / 顶栏 / 输入栏。
@Composable
internal fun ChatSessionSwitcher(
    chrome: ChatChromeState,
    contentCache: LruMap<String, CachedContent>,
    preparedPagesFlow: StateFlow<Map<String, PreparedChatContent>>,
    displayConfig: MessageDisplayConfig,
    savedScroll: SavedScrollStore?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onEditMessage: (String, String) -> Unit,
    onUnfoldSummary: (String) -> Unit = {},
    onExpandEdit: ((String, String) -> Unit)? = null,
    onLoadPage: (Boolean) -> Unit,
    onWarmPages: (Boolean) -> Unit,
    onJumpToLatest: () -> Unit,
    innerPadding: PaddingValues,
    contentTopInset: Dp = 0.dp,
) {
    val preparedPages by preparedPagesFlow.collectAsStateWithLifecycle()
    ChatSessionSwitcherContent(
        chrome = chrome,
        contentCache = contentCache,
        preparedPages = preparedPages,
        displayConfig = displayConfig,
        savedScroll = savedScroll,
        onRegenerate = onRegenerate,
        onSwipeVersion = onSwipeVersion,
        onDeleteMessage = onDeleteMessage,
        onEditMessage = onEditMessage,
        onUnfoldSummary = onUnfoldSummary,
        onExpandEdit = onExpandEdit,
        onLoadPage = onLoadPage,
        onWarmPages = onWarmPages,
        onJumpToLatest = onJumpToLatest,
        innerPadding = innerPadding,
        contentTopInset = contentTopInset,
    )
}

@Composable
internal fun ChatSessionSwitcher(
    uiState: ChatUiState,
    contentCache: LruMap<String, CachedContent>,
    preparedPages: Map<String, PreparedChatContent>,
    displayConfig: MessageDisplayConfig,
    savedScroll: SavedScrollStore?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onEditMessage: (String, String) -> Unit,
    onUnfoldSummary: (String) -> Unit = {},
    onExpandEdit: ((String, String) -> Unit)? = null,
    onLoadPage: (Boolean) -> Unit,
    onWarmPages: (Boolean) -> Unit,
    onJumpToLatest: () -> Unit,
    innerPadding: PaddingValues,
    contentTopInset: Dp = 0.dp,
) {
    ChatSessionSwitcherContent(
        chrome = uiState.toChromeState(ringWindow = 0),
        contentCache = contentCache,
        preparedPages = preparedPages,
        displayConfig = displayConfig,
        savedScroll = savedScroll,
        onRegenerate = onRegenerate,
        onSwipeVersion = onSwipeVersion,
        onDeleteMessage = onDeleteMessage,
        onEditMessage = onEditMessage,
        onUnfoldSummary = onUnfoldSummary,
        onExpandEdit = onExpandEdit,
        onLoadPage = onLoadPage,
        onWarmPages = onWarmPages,
        onJumpToLatest = onJumpToLatest,
        innerPadding = innerPadding,
        contentTopInset = contentTopInset,
    )
}

@Composable
private fun ChatSessionSwitcherContent(
    chrome: ChatChromeState,
    contentCache: LruMap<String, CachedContent>,
    preparedPages: Map<String, PreparedChatContent>,
    displayConfig: MessageDisplayConfig,
    savedScroll: SavedScrollStore?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onEditMessage: (String, String) -> Unit,
    onUnfoldSummary: (String) -> Unit = {},
    onExpandEdit: ((String, String) -> Unit)? = null,
    onLoadPage: (Boolean) -> Unit,
    onWarmPages: (Boolean) -> Unit,
    onJumpToLatest: () -> Unit,
    innerPadding: PaddingValues,
    // 悬浮顶栏内衬（只推首项起点，见 MessageListBody KDoc）
    contentTopInset: Dp = 0.dp,
) {
    // 逻辑槽位状态计算（纯函数 + SideEffect 提交，严格遵守 Compose 可中止重组契约）：
    // - 懒创建空聊天首发原地转正（null → realId 且携带 sentMessageId）保持同一个 instanceId；
    // - 跨会话切换递增 instanceId 驱动独立会话态与首帧直出，无全屏离屏 FBO alpha 动画与首帧闪白。
    val committedSlot = remember { SwitcherRef(SessionSlotState(chrome.sessionId, 1L, null)) }
    val slotState = nextSessionSlotState(committedSlot.value, chrome.sessionId, chrome.sentMessageId)
    if (slotState != committedSlot.value) {
        SideEffect { committedSlot.value = slotState }
    }
    val currentInstanceId = slotState.instanceId
    val adoptedSessionId = slotState.adoptedSessionId

    val sid = chrome.sessionId
    val slotKey = sid.orEmpty()
    val isAdopted = sid != null && sid == adoptedSessionId
    val cached = contentCache[slotKey]
    val prepared = preparedPages[slotKey] ?: preparedPages[""].takeIf { isAdopted }
    val hasCachedMessages = cached?.messages?.isNotEmpty() == true || chrome.hasMessages
    val waiting = prepared == null || (sid != null && chrome.sessionLoading && !hasCachedMessages)

    var showSkeleton by remember(currentInstanceId) { mutableStateOf(false) }
    LaunchedEffect(currentInstanceId, waiting) {
        if (waiting) {
            delay(sessionSkeletonDelayMillis)
            showSkeleton = true
        } else {
            showSkeleton = false
        }
    }

    val stage = when {
        !waiting -> SessionSlotStage.Ready
        showSkeleton -> SessionSlotStage.Skeleton
        else -> SessionSlotStage.Blank
    }
    val onColdStartReady = LocalColdStartReady.current
    if (stage != SessionSlotStage.Blank) {
        SideEffect { onColdStartReady?.invoke() }
    }

    // 记住最近一次已提交的就绪载荷（仅在 SideEffect 提交期写回，组合体内零可变写副作用）：
    // 切换到冷未缓存会话的短暂 waiting 窗口内不卸载底层列表，隐藏绘制并清除无障碍语义，
    // 顶层挂载全屏指针拦截层彻底阻断盲操触摸穿透，同时通知 MessageList 立刻同步快照旧会话滚动位。
    val committedHost = remember { SwitcherRef<ReadyHostSnapshot?>(null) }
    val readySnapshot = if (!waiting) {
        ReadyHostSnapshot(
            prepared = prepared,
            sessionId = sid,
            instanceId = currentInstanceId,
            coldRestore = chrome.coldSessionRestore,
            generation = MessageGenerationState(
                generating = chrome.generating,
                awaitingFirstToken = chrome.awaitingFirstToken,
                flowNode = chrome.flowNode,
                activityLabel = chrome.activityLabel,
                retrying = chrome.retrying,
                skipInitialIndicatorEnter = isAdopted,
            ),
            loadingOlder = chrome.loadingOlder,
            sentMessageId = chrome.sentMessageId,
        )
    } else {
        null
    }
    if (readySnapshot != null) {
        SideEffect { committedHost.value = readySnapshot }
    }
    val activeSnapshot = readySnapshot ?: committedHost.value

    Box(modifier = Modifier.fillMaxSize()) {
        if (activeSnapshot != null) {
            val readyPrepared = activeSnapshot.prepared
            val visibleNow = !waiting
            val latestVisibleNow by rememberUpdatedState(visibleNow)
            // 不把 visibleNow 放进 paging 键，防止冷切进入 waiting 瞬间把隐身旧会话的 newerCount/回调全部改写、
            // 触发隐身底层 MessageList / LazyColumn 无效重组；回调内通过 latestVisibleNow 门控。
            val paging = remember(
                readyPrepared.hasOlder,
                readyPrepared.newerCount,
                readyPrepared.canLoadNewer,
                activeSnapshot.loadingOlder,
                onLoadPage,
                onWarmPages,
                onJumpToLatest,
            ) {
                MessagePagingState(
                    hasOlder = readyPrepared.hasOlder,
                    newerCount = readyPrepared.newerCount,
                    loadingOlder = activeSnapshot.loadingOlder,
                    onLoadPage = { older -> if (latestVisibleNow && (older || readyPrepared.canLoadNewer)) onLoadPage(older) },
                    onWarmPages = { older -> if (latestVisibleNow) onWarmPages(older) },
                    onJumpToLatest = onJumpToLatest,
                )
            }
            val actions = remember(onRegenerate, onSwipeVersion, onDeleteMessage, onEditMessage, onUnfoldSummary, onExpandEdit) {
                MessageListActions(
                    onRegenerate = onRegenerate,
                    onSwipeVersion = onSwipeVersion,
                    onDelete = onDeleteMessage,
                    onEdit = onEditMessage,
                    onUnfoldSummary = onUnfoldSummary,
                    onExpandEdit = onExpandEdit,
                )
            }
            // 常驻 graphicsLayer 仅切换 alpha（alpha=1f 走默认 Auto 零离屏 FBO），避免冷切时结构性插拔 RenderNode。
            val hostModifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (visibleNow) 1f else 0f }
                .then(if (visibleNow) Modifier else Modifier.clearAndSetSemantics {})
            Box(modifier = hostModifier) {
                CompositionLocalProvider(
                    LocalSentImageSizes provides readyPrepared.sentImageSizes,
                ) {
                    MessageList(
                        messages = readyPrepared.messages,
                        versions = readyPrepared.versions,
                        preparedMessages = readyPrepared.bodies,
                        generation = activeSnapshot.generation,
                        paging = paging,
                        actions = actions,
                        innerPadding = innerPadding,
                        config = displayConfig,
                        sessionId = activeSnapshot.sessionId,
                        instanceKey = activeSnapshot.instanceId,
                        savedScroll = savedScroll,
                        restoreCold = activeSnapshot.coldRestore,
                        contentTopInset = contentTopInset,
                        sentMessageId = activeSnapshot.sentMessageId,
                        active = visibleNow,
                    )
                }
            }
        }
        if (waiting) {
            // 覆盖整个 waiting 窗口（含前 120ms Blank 与后续 Skeleton），在 Initial 通道吃掉全部指针事件，
            // 彻底杜绝盲操点击、长按与滑动穿透到底层隐身保活的旧会话。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    },
            ) {
                if (stage == SessionSlotStage.Skeleton) {
                    SessionLoadingSkeleton(innerPadding = innerPadding, contentTopInset = contentTopInset)
                }
            }
        }
    }
}

private enum class SessionSlotStage { Blank, Skeleton, Ready }

private class SwitcherRef<T>(var value: T)

private data class SessionSlotState(
    val sessionId: String?,
    val instanceId: Long,
    val adoptedSessionId: String?,
)

private fun nextSessionSlotState(
    committed: SessionSlotState,
    currentSessionId: String?,
    currentSentMessageId: String?,
): SessionSlotState {
    if (currentSessionId == committed.sessionId) return committed
    val isDraftAdoption = committed.sessionId == null && currentSessionId != null && currentSentMessageId != null
    return if (isDraftAdoption) {
        committed.copy(
            sessionId = currentSessionId,
            adoptedSessionId = currentSessionId,
        )
    } else {
        SessionSlotState(
            sessionId = currentSessionId,
            instanceId = committed.instanceId + 1L,
            adoptedSessionId = null,
        )
    }
}

private data class ReadyHostSnapshot(
    val prepared: PreparedChatContent,
    val sessionId: String?,
    val instanceId: Long,
    val coldRestore: Boolean,
    val generation: MessageGenerationState,
    val loadingOlder: Boolean,
    val sentMessageId: String?,
)
