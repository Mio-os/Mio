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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.LocalColdStartReady
import com.mine.mio.feature.chat.ChatChromeState
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.toChromeState
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageGenerationState
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.message.MessageListActions
import com.mine.mio.feature.chat.message.MessagePagingState
import com.mine.mio.feature.chat.message.SessionLoadingSkeleton
import com.mine.mio.feature.chat.message.parts.LocalSentImageSizes
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

// 冷会话加载骨架延迟阈值：短于 120ms 命中本地/磁盘回包时不闪骨架
private const val sessionSkeletonDelayMillis = 120L

// 极简纯只读会话切换壳：
// - 热切命中 preparedPages 时原位保留同一 MessageList / LazyColumn 复用池，第 0 帧直出零闪烁；
// - 冷切未命中（waiting）时正常卸载旧列表（由 DisposableEffect 自然保存旧滚动位，零 alpha=0f 隐身保活、零盲操穿透、零语义残留）。
@Composable
internal fun ChatSessionSwitcher(
    chrome: ChatChromeState,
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
    // 逻辑槽位状态（纯函数 + SideEffect 提交）：
    // 新聊天首发原地转正（null → realId 且携带 sentMessageId）沿用同一 instanceId，其余切换递增 instanceId。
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
    val prepared = preparedPages[slotKey] ?: preparedPages[""].takeIf { isAdopted }
    val hasMessages = prepared?.messages?.isNotEmpty() == true || chrome.hasMessages
    val waiting = prepared == null || (sid != null && chrome.sessionLoading && !hasMessages)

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

    Box(modifier = Modifier.fillMaxSize()) {
        if (!waiting) {
            val paging = remember(
                prepared.hasOlder,
                prepared.newerCount,
                prepared.canLoadNewer,
                chrome.loadingOlder,
                onLoadPage,
                onWarmPages,
                onJumpToLatest,
            ) {
                MessagePagingState(
                    hasOlder = prepared.hasOlder,
                    newerCount = prepared.newerCount,
                    loadingOlder = chrome.loadingOlder,
                    onLoadPage = { older -> if (older || prepared.canLoadNewer) onLoadPage(older) },
                    onWarmPages = onWarmPages,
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
            val generation = MessageGenerationState(
                generating = chrome.generating,
                awaitingFirstToken = chrome.awaitingFirstToken,
                flowNode = chrome.flowNode,
                activityLabel = chrome.activityLabel,
                retrying = chrome.retrying,
                skipInitialIndicatorEnter = isAdopted,
            )
            CompositionLocalProvider(LocalSentImageSizes provides prepared.sentImageSizes) {
                MessageList(
                    messages = prepared.messages,
                    versions = prepared.versions,
                    preparedMessages = prepared.bodies,
                    generation = generation,
                    paging = paging,
                    actions = actions,
                    innerPadding = innerPadding,
                    config = displayConfig,
                    sessionId = sid,
                    instanceKey = currentInstanceId,
                    savedScroll = savedScroll,
                    restoreCold = chrome.coldSessionRestore,
                    contentTopInset = contentTopInset,
                    sentMessageId = chrome.sentMessageId,
                )
            }
        } else if (stage == SessionSlotStage.Skeleton) {
            SessionLoadingSkeleton(innerPadding = innerPadding, contentTopInset = contentTopInset)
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
