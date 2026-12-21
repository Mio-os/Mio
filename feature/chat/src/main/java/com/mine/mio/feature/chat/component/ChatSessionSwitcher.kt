package com.mine.mio.feature.chat.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.platform.LocalDensity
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

// 会话切换转场：先干脆清场（85ms）再微幅上浮淡入（45ms 错峰 + 165ms），消除文字重影与慢热两段式
private const val sessionSwitchFadeOutMillis = 85
private const val sessionSwitchFadeInDelayMillis = 45
private const val sessionSwitchFadeInMillis = 165
private const val sessionContentRevealMillis = 140
private const val sessionSkeletonDelayMillis = 120L
private val sessionEnterShift = 8.dp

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
    // 逻辑槽位追踪器：区分「懒创建空聊天首发原地转正（null → realId 且携带 sentMessageId）」与「跨会话切换」：
    // - 首发转正保持同一个 instanceId，AnimatedContent 零双槽叠影、MessageList/LazyColumn 零冷重建；
    // - 真正跨会话切换（含从空新聊天点抽屉切去既有会话）才递增 instanceId 播标准转场，且退场旧槽冻结离场前 generation 快照。
    val slotTracker = remember { SessionSlotTracker(chrome.sessionId) }
    val currentInstanceId = slotTracker.sync(chrome.sessionId, chrome.sentMessageId)
    val adoptedSessionId = slotTracker.adoptedSessionId
    val targetSlot = remember(currentInstanceId, chrome.coldSessionRestore) {
        SessionContentSlot(currentInstanceId, chrome.coldSessionRestore)
    }
    val enterShiftPx = with(LocalDensity.current) { sessionEnterShift.roundToPx() }
    AnimatedContent(
        targetState = targetSlot,
        contentKey = { it.instanceId },
        transitionSpec = {
            if (targetState.coldRestore) {
                (EnterTransition.None togetherWith ExitTransition.None) using null
            } else {
                val enter = fadeIn(
                    tween(sessionSwitchFadeInMillis, delayMillis = sessionSwitchFadeInDelayMillis, easing = FastOutSlowInEasing),
                ) + slideInVertically(
                    tween(sessionSwitchFadeInMillis, delayMillis = sessionSwitchFadeInDelayMillis, easing = FastOutSlowInEasing),
                ) { enterShiftPx }
                val exit = fadeOut(tween(sessionSwitchFadeOutMillis, easing = FastOutSlowInEasing))
                (enter togetherWith exit) using null
            }
        },
        label = "session-switch",
    ) { slot ->
        val active = slot.instanceId == currentInstanceId
        val slotState = remember(slot.instanceId) {
            SlotBoundSnapshot(
                sessionId = chrome.sessionId,
                generation = MessageGenerationState(),
            )
        }
        if (active) {
            slotState.sessionId = chrome.sessionId
        }
        val sid = slotState.sessionId
        val slotKey = sid.orEmpty()
        val isAdopted = sid != null && sid == adoptedSessionId
        if (active) {
            slotState.generation = MessageGenerationState(
                generating = chrome.generating,
                awaitingFirstToken = chrome.awaitingFirstToken,
                flowNode = chrome.flowNode,
                activityLabel = chrome.activityLabel,
                retrying = chrome.retrying,
                skipInitialIndicatorEnter = isAdopted,
            )
        }
        val cached = contentCache[slotKey]
        val loading = active && chrome.sessionLoading
        val prepared = preparedPages[slotKey] ?: preparedPages[""].takeIf { isAdopted }
        val hasCachedMessages = cached?.messages?.isNotEmpty() == true || (active && chrome.hasMessages)
        val waiting = prepared == null || (sid != null && loading && !hasCachedMessages)
        var showSkeleton by remember(slot.instanceId) { mutableStateOf(false) }
        LaunchedEffect(slot.instanceId, waiting) {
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
        if (active && stage != SessionSlotStage.Blank) {
            SideEffect { onColdStartReady?.invoke() }
        }
        val content: @Composable (SessionSlotStage) -> Unit = { currentStage ->
            when (currentStage) {
                SessionSlotStage.Blank -> Box(Modifier.fillMaxSize())
                SessionSlotStage.Skeleton -> SessionLoadingSkeleton(innerPadding = innerPadding, contentTopInset = contentTopInset)
                SessionSlotStage.Ready -> if (prepared != null) {
                    CompositionLocalProvider(
                        LocalSentImageSizes provides prepared.sentImageSizes,
                    ) {
                        val generation = slotState.generation
                        val paging = remember(
                            active,
                            prepared.hasOlder,
                            prepared.newerCount,
                            prepared.canLoadNewer,
                            chrome.loadingOlder,
                            onLoadPage,
                            onWarmPages,
                            onJumpToLatest,
                        ) {
                            MessagePagingState(
                                hasOlder = active && prepared.hasOlder,
                                newerCount = if (active) prepared.newerCount else 0,
                                loadingOlder = active && chrome.loadingOlder,
                                onLoadPage = { older -> if (active && (older || prepared.canLoadNewer)) onLoadPage(older) },
                                onWarmPages = { older -> if (active) onWarmPages(older) },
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
                            instanceKey = slot.instanceId,
                            savedScroll = savedScroll,
                            restoreCold = slot.coldRestore,
                            contentTopInset = contentTopInset,
                            sentMessageId = chrome.sentMessageId?.takeIf { active },
                        )
                    }
                }
            }
        }
        // 仅按冷恢复决定是否包裹 Crossfade（不可随 isAdopted 在线切换分支，避免首发转正瞬间整棵卸载重建）。
        if (slot.coldRestore) {
            content(stage)
        } else {
            Crossfade(
                targetState = stage,
                animationSpec = tween(sessionContentRevealMillis, easing = FastOutSlowInEasing),
                label = "session-content-reveal",
                content = content,
            )
        }
    }
}

private enum class SessionSlotStage { Blank, Skeleton, Ready }

// 转场中的槽按逻辑实例 ID 锚定：首发原地转正沿用同一 instanceId，跨会话切换才分配新 ID。
private data class SessionContentSlot(val instanceId: Long, val coldRestore: Boolean)

private class SessionSlotTracker(initialSessionId: String?) {
    var lastSessionId: String? = initialSessionId
    var instanceId: Long = 1L
    var adoptedSessionId: String? = null

    fun sync(currentSessionId: String?, currentSentMessageId: String?): Long {
        if (currentSessionId != lastSessionId) {
            val isDraftAdoption = lastSessionId == null && currentSessionId != null && currentSentMessageId != null
            if (isDraftAdoption) {
                adoptedSessionId = currentSessionId
            } else {
                adoptedSessionId = null
                instanceId += 1L
            }
            lastSessionId = currentSessionId
        }
        return instanceId
    }
}

private class SlotBoundSnapshot(
    var sessionId: String?,
    var generation: MessageGenerationState,
)
