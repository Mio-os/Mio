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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalColdStartReady
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.message.DisplaySkinHandle
import com.mine.mio.feature.chat.message.LocalHomeTextRecovery
import com.mine.mio.feature.chat.message.LocalMainTailId
import com.mine.mio.feature.chat.message.LocalPendingTail
import com.mine.mio.feature.chat.message.LocalTailChange
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageGenerationState
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.message.MessageListActions
import com.mine.mio.feature.chat.message.MessagePagingState
import com.mine.mio.feature.chat.message.SavedScrollStore
import com.mine.mio.feature.chat.message.SessionLoadingSkeleton
import com.mine.mio.feature.chat.message.parts.LocalSentImageSizes
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.rememberTailChange
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

// 会话切换转场：先干脆清场（85ms）再微幅上浮淡入（45ms 错峰 + 165ms），消除文字重影与慢热两段式
private const val sessionSwitchFadeOutMillis = 85
private const val sessionSwitchFadeInDelayMillis = 45
private const val sessionSwitchFadeInMillis = 165
private const val sessionContentRevealMillis = 140
private const val sessionSkeletonDelayMillis = 120L
private val sessionEnterShift = 8.dp

// 会话切换：旧槽读 contentCache 快照干脆淡出，新槽优先命中 preparedCache 首帧直出；
// 冷会话加载超过阈值才显骨架，避免快载时一闪而过。冷启动恢复直接落位。
@Composable
internal fun ChatSessionSwitcher(
    uiState: ChatUiState,
    contentCache: LruMap<String, CachedContent>,
    displayConfig: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
    skinReady: Boolean,
    macroEvaluator: DisplayMacroEvaluator?,
    savedScroll: SavedScrollStore?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onEditMessage: (String, String) -> Unit,
    onExpandEdit: ((String, String) -> Unit)? = null,
    onLoadPage: (Boolean) -> Unit,
    onWarmPages: (Boolean) -> Unit,
    onJumpToLatest: () -> Unit,
    innerPadding: PaddingValues,
    // 悬浮顶栏内衬（只推首项起点，见 MessageListBody KDoc）
    contentTopInset: Dp = 0.dp,
    homeWindow: HomeChatWindow? = null,
    returning: HomeChatWindow.Window? = null,
    pipeline: ChatPresentationPipeline? = null,
) {
    val currentSid = uiState.sessionId.orEmpty()
    val previous = contentCache[currentSid]
    if (previous == null || previous.messages !== uiState.messages || previous.versions !== uiState.versions ||
        previous.liveReplyId != uiState.liveReplyId
    ) {
        contentCache[currentSid] = CachedContent(uiState.messages, uiState.versions, uiState.liveReplyId)
    }
    val targetSlot = remember(uiState.sessionId, uiState.coldSessionRestore) {
        SessionContentSlot(uiState.sessionId, uiState.coldSessionRestore)
    }
    val enterShiftPx = with(LocalDensity.current) { sessionEnterShift.roundToPx() }
    val finalMarkdown: FinalMarkdownCache = koinInject()
    val media: MediaRepository = koinInject()
    val fallbackScope = rememberCoroutineScope()
    val activePipeline = pipeline ?: remember(finalMarkdown, media, fallbackScope) {
        ChatPresentationPipeline(scope = fallbackScope, cache = finalMarkdown, media = media)
    }
    val preparedPages by activePipeline.pages.collectAsStateWithLifecycle()
    AnimatedContent(
        targetState = targetSlot,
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
        val sid = slot.sessionId
        val cached = contentCache[sid.orEmpty()] ?: CachedContent(uiState.messages, uiState.versions, uiState.liveReplyId)
        val active = sid == uiState.sessionId
        val loading = active && uiState.sessionLoading
        val inputs = MarkdownDisplayInputs(
            latex = displayConfig.latexEnabled,
            skin = skin,
            macro = macroEvaluator,
            markdown = displayConfig.markdownEnabled,
        )
        if (displayConfig.markdownEnabled && sid != null && active) {
            DisposableEffect(finalMarkdown, sid, inputs) {
                finalMarkdown.show(sid, inputs)
                onDispose { finalMarkdown.hide(sid, inputs) }
            }
        }
        val read = returning?.takeIf { it.session == sid }?.read
        val recovery = (returning ?: homeWindow?.returnSource)?.takeIf { it.session == sid }?.recovery
        val sentBeforeReturn = remember(sid, read) { uiState.sentMessageId.takeIf { read != null } }
        val homeRead = remember(sid, read) { read?.resolve(cached.messages) }
        val savedAnchor = if (read == null) sid?.let { savedScroll?.get(it) } else homeRead
        val slotKey = sid.orEmpty()
        val liveSlotPage = preparedPages[slotKey]
        val prepared = if (active) {
            activePipeline.submit(
                PresentationRequest(
                    sessionId = sid,
                    content = cached,
                    inputs = inputs,
                    saved = savedAnchor,
                    generating = uiState.generating,
                    cold = slot.coldRestore,
                    loading = loading || !skinReady,
                    hasOlder = uiState.hasOlder,
                    newerCount = uiState.newerCount,
                    homeWindow = homeWindow,
                    returning = returning,
                ),
            ) ?: liveSlotPage
        } else {
            liveSlotPage
        }
        val waiting = prepared == null || sid != null && loading && cached.messages.isEmpty()
        var showSkeleton by remember(sid) { mutableStateOf(false) }
        LaunchedEffect(sid, waiting) {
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
                    recovery?.observePublication(prepared.messages)
                    CompositionLocalProvider(
                        LocalMainTailId provides prepared.messages.lastOrNull()?.id?.takeIf { active && homeWindow != null && prepared.newerCount == 0 },
                        LocalTailChange provides (if (active && homeWindow != null && prepared.newerCount == 0)
                            rememberTailChange(sid, prepared.messages.lastOrNull()) else null),
                        LocalHomeTextRecovery provides recovery,
                        LocalPendingTail provides (recovery?.pending(prepared.messages.lastOrNull()) == true),
                        LocalHomeChatWindow provides homeWindow.takeIf { active },
                        LocalDepartureRead provides read,
                        LocalSentImageSizes provides prepared.sentImageSizes,
                    ) {
                        val generation = remember(
                            active,
                            uiState.generating,
                            uiState.awaitingFirstToken,
                            uiState.flowNode,
                            uiState.activityLabel,
                            uiState.retrying,
                        ) {
                            if (active) {
                                MessageGenerationState(
                                    generating = uiState.generating,
                                    awaitingFirstToken = uiState.awaitingFirstToken,
                                    flowNode = uiState.flowNode,
                                    activityLabel = uiState.activityLabel,
                                    retrying = uiState.retrying,
                                )
                            } else {
                                MessageGenerationState()
                            }
                        }
                        val paging = remember(
                            active,
                            prepared.hasOlder,
                            prepared.newerCount,
                            prepared.canLoadNewer,
                            uiState.loadingOlder,
                            onLoadPage,
                            onWarmPages,
                            onJumpToLatest,
                        ) {
                            MessagePagingState(
                                hasOlder = active && prepared.hasOlder,
                                newerCount = if (active) prepared.newerCount else 0,
                                loadingOlder = active && uiState.loadingOlder,
                                onLoadPage = { older -> if (active && (older || prepared.canLoadNewer)) onLoadPage(older) },
                                onWarmPages = { older -> if (active) onWarmPages(older) },
                                onJumpToLatest = onJumpToLatest,
                            )
                        }
                        val actions = remember(onRegenerate, onSwipeVersion, onDeleteMessage, onEditMessage, onExpandEdit) {
                            MessageListActions(
                                onRegenerate = onRegenerate,
                                onSwipeVersion = onSwipeVersion,
                                onDelete = onDeleteMessage,
                                onEdit = onEditMessage,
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
                            savedScroll = savedScroll,
                            restoreCold = slot.coldRestore || returning != null && sid == returning.session,
                            contentTopInset = contentTopInset,
                            sentMessageId = uiState.sentMessageId?.takeIf { active && it != sentBeforeReturn },
                        )
                    }
                }
            }
        }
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

// 转场中的槽保留各自的选中来源，退出时维持原渲染结构。
private data class SessionContentSlot(val sessionId: String?, val coldRestore: Boolean)

// 转场快照：某会话的消息 + 版本，供 AnimatedContent 旧槽在退出动画期间渲染旧内容
internal data class CachedContent(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val liveReplyId: String? = null,
)
