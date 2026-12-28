package com.mine.mio.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.motion.MioEaseOut
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.feature.chat.message.parts.AssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.BubbleParts
import com.mine.mio.feature.chat.message.parts.DeliverableBar
import com.mine.mio.feature.chat.message.parts.TurnProcessPill
import com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.hasVisibleAssistantBody
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.LocalMessagePhase
import com.mine.mio.feature.chat.message.parts.MessagePhase
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalEffectiveEffectPreferences
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 头像与正文间距（私有，仅本文件使用）
internal val AvatarBubbleGap = 8.dp
// 正文/思考容器与操作行之间的行距（操作行自身尺寸已随拆分移居 MessageActions.kt）
private val ActionRowGap = 2.dp
// 思考容器与正文容器之间的行距（外层 spacedBy(4.dp)，两容器不再被大气泡包裹）
private val BlockSpacing = 4.dp
// 统计行/快捷栏显隐动画时长（§3.9：首现原地长出、消失一律缓收；AnimatedVisibility 展开+淡入语义）
private const val ChromeEnterMillis = 220
private const val ChromeExitMillis = 300
// 流式正文首次显现时的纯透明度柔化时长（零 scale(0)、零高度跳变干扰 StickToBottomSpring）
private const val BodyRevealMillis = 140

// 单条消息气泡：用户靠右、助手靠左（回合顶栏[左头像名时 + 右流程胶囊] + 纯内容气泡 + 交付栏 + 快捷栏 + 统计栏），
// 气泡形状对齐桌面端定向准直角并与 Mio CardGroup 20dp/4dp 组合式融合统一；
// 渲染只消费上游内容加工车间产出的 PreparedMessage（已含换肤、引用与分块），气泡层零文本处理。
@Composable
internal fun MessageBubble(
    message: ChatMessage,
    versions: List<String>?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    onUnfoldSummary: ((String) -> Unit)? = null,
    onExpandEdit: ((String, String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    config: MessageDisplayConfig = MessageDisplayConfig(),
    prepared: PreparedMessage = remember(message, config.markdownEnabled, config.latexEnabled) {
        PreparedMessage.plain(message, config.markdownEnabled, config.latexEnabled)
    },
    turn: TurnRowPresentation? = null,
    surging: Boolean = false,
    streaming: Boolean = false,
    sessionBusy: Boolean = streaming,
    isGreeting: Boolean = false,
    // 助手消息的朗读相位（null = 用户行/无朗读能力，不显示听按钮）。
    ttsPhase: com.mine.mio.core.audio.TtsPlaybackPhase? = null,
    // 听开关（入参 = 待合成文本）；null = 无朗读能力。
    onListen: ((String) -> Unit)? = null,
    readOnly: Boolean = false,
) {
    val isUser = message.role == ChatRole.User
    if (turn != null && !turn.renderRow) return
    // 空占位门：发送瞬间的空 parts 占位整条不渲染（≈0 高），首内容到达后原地长出。
    if (message.parts.none { it !is ChatMessagePart.NativeState }) return
    val providedPhase = LocalMessagePhase.current
    val phase = when {
        isUser -> if (message.createdAt == 0L) MessagePhase.Pending else MessagePhase.Settled
        providedPhase != MessagePhase.Settled -> providedPhase
        streaming -> MessagePhase.Streaming
        else -> MessagePhase.Settled
    }
    val bodyStreaming = !isUser && phase.isActive
    val turnBusy = turn?.turnActive ?: bodyStreaming
    // 纯展示输入：上游内容加工车间已统一产出换肤（含思考）、内联引用与块分组。
    val renderParts = prepared.parts
    val resolvedTimeline = when {
        isUser -> AssistantProcessTimeline.Empty
        turn != null -> turn.turnTimeline
        else -> remember(prepared.blocks, bodyStreaming) {
            extractAssistantProcessTimeline(prepared.blocks, isTurnActive = bodyStreaming)
        }
    }
    val hasVisibleBody = turn?.hasVisibleBody ?: remember(isUser, renderParts) {
        if (isUser) true else hasVisibleAssistantBody(renderParts)
    }
    val deliverables = turn?.turnDeliverables ?: remember(renderParts) {
        renderParts.filterIsInstance<ChatMessagePart.Deliverable>()
    }
    // 独立调用（turn == null）且既无正文、无过程又无交付物时不渲染空项；列表传入 turn 时以 turn.renderRow 为唯一权威。
    if (turn == null && !isUser && !hasVisibleBody && !resolvedTimeline.hasProcess && deliverables.isEmpty()) return

    // 历史定稿气泡直出快捷栏与统计行（零 AnimatedVisibility / Transition 状态机），流式期进入的末条仍保留原地展开动效。
    val animateChrome = remember(message.id) { ChromeAnimationFlag(turnBusy) }
    if (turnBusy && !animateChrome.value) animateChrome.value = true
    var revealDone by remember(message.id) { mutableStateOf(isUser || !bodyStreaming) }
    val revealAlpha = if (!revealDone && hasVisibleBody) remember(message.id) { Animatable(0f) } else null
    if (revealAlpha != null) {
        LaunchedEffect(revealAlpha) {
            revealAlpha.animateTo(1f, tween(durationMillis = BodyRevealMillis, easing = MioEaseOut))
            revealDone = true
        }
    }
    val bubbleRevealModifier = if (revealAlpha != null) {
        Modifier.graphicsLayer { alpha = revealAlpha.value }
    } else {
        Modifier
    }

    val context = LocalContext.current
    val ownCopyableText = remember(message.parts) { message.parts.copyableText() }
    val actionCopyableText = turn?.turnCopyableText ?: ownCopyableText
    val copyOwn = remember(context, ownCopyableText) { { copyTextToClipboard(context, ownCopyableText) } }
    val copyAction = remember(context, actionCopyableText) { { copyTextToClipboard(context, actionCopyableText) } }
    val retryOwn = remember(onRegenerate, message.id) { { onRegenerate(message.id) } }
    val turnHeadId = turn?.turnHeadMessageId ?: message.id
    val retryAction = remember(onRegenerate, turnHeadId) { { onRegenerate(turnHeadId) } }
    val listenPhaseOwn = ttsPhase?.takeIf { ownCopyableText.isNotBlank() }
    val listenOwn = remember(onListen, ownCopyableText) { onListen?.let { play -> { play(ownCopyableText) } } }
    val listenPhaseAction = ttsPhase?.takeIf { actionCopyableText.isNotBlank() }
    val listenAction = remember(onListen, actionCopyableText) { onListen?.let { play -> { play(actionCopyableText) } } }

    val isSummary = turn?.isSummaryMessage ?: isSummaryMessage(message)
    val showHeader = turn?.showHeader ?: if (isUser) config.userAvatar else !isSummary
    val effectiveSurging = turn?.turnSurging ?: surging
    val bubblePosition = turn?.bubblePosition ?: BubbleGroupPosition.Solo
    val showBottomActions = turn?.showBottomActions ?: true
    val showDeliverables = turn?.showDeliverables ?: true
    val statsMessage = if (turn != null) turn.turnStatsMessage else message

    // 外层 Box = 气泡体，等待提示由消息列表叠在末条下方。
    Box(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        ) {
            if (showHeader) {
                val showHeaderPill = !isUser && resolvedTimeline.hasProcess
                val headerContent: @Composable () -> Unit = {
                    DisableSelection {
                        MessageHeader(
                            isUser = isUser,
                            config = config,
                            createdAt = message.createdAt,
                            surging = effectiveSurging,
                            modelId = message.modelId,
                            trailing = if (showHeaderPill) {
                                {
                                    TurnProcessPill(
                                        timeline = resolvedTimeline,
                                        turnHeadMessageId = turnHeadId,
                                        hazeState = config.hazeState,
                                    )
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
                Column(
                    modifier = if (!isUser) Modifier.fillMaxWidth() else Modifier,
                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
                ) {
                    // 纯过程无正文回合（!hasVisibleBody）：把长按菜单挂到顶栏，确保可长按删除/重试（零永久不可删死角）。
                    if (!isUser && !hasVisibleBody) {
                        MessageBubbleContent(
                            message = message,
                            displayedParts = renderParts,
                            enabled = !streaming && !turnBusy,
                            sessionBusy = sessionBusy,
                            isGreeting = isGreeting,
                            readOnly = readOnly,
                            config = config,
                            ttsPhase = listenPhaseOwn,
                            onCopy = copyOwn.takeIf { ownCopyableText.isNotBlank() },
                            onRetry = retryOwn,
                            onListen = listenOwn,
                            onExpandEdit = onExpandEdit,
                            onEdit = onEdit,
                            onDelete = onDelete,
                            allowEdit = ownCopyableText.isNotBlank(),
                            content = headerContent,
                        )
                    } else {
                        headerContent()
                    }
                    if (hasVisibleBody || (showDeliverables && deliverables.isNotEmpty())) {
                        Spacer(Modifier.height(AvatarBubbleGap))
                    }
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(ActionRowGap),
                horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            ) {
                if (hasVisibleBody || (showDeliverables && deliverables.isNotEmpty())) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(BlockSpacing),
                        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
                    ) {
                        val effectiveSurfaceVisible = config.messageBubble &&
                            LocalEffectiveEffectPreferences.current.messageBubble &&
                            !LocalMioStyleKit.current.suspensions.suspendMessageBubble
                        CompositionLocalProvider(
                            LocalBodyStreaming provides bodyStreaming,
                            // 消息内容表面显隐门：气泡/代码块/图片框与交付薄卡统一随「显示消息气泡」及风格包暂挂同开同关。
                            LocalMessageSurfaceVisible provides effectiveSurfaceVisible,
                        ) {
                            if (hasVisibleBody) {
                                MessageBubbleContent(
                                    message = message,
                                    displayedParts = renderParts,
                                    enabled = !streaming && !bodyStreaming,
                                    sessionBusy = sessionBusy,
                                    isGreeting = isGreeting,
                                    readOnly = readOnly,
                                    config = config,
                                    ttsPhase = listenPhaseOwn,
                                    onCopy = copyOwn.takeIf { ownCopyableText.isNotBlank() },
                                    onRetry = retryOwn,
                                    onListen = listenOwn,
                                    onExpandEdit = onExpandEdit,
                                    onEdit = onEdit,
                                    onDelete = onDelete,
                                    allowEdit = hasVisibleBody || ownCopyableText.isNotBlank(),
                                ) {
                                    // SelectionContainer 叠放直接子项。保持单列根，确保混合附件与正文竖排。
                                    Column(
                                        modifier = bubbleRevealModifier,
                                        verticalArrangement = Arrangement.spacedBy(BlockSpacing),
                                        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
                                    ) {
                                        BubbleParts(
                                            prepared = prepared,
                                            isUser = isUser,
                                            config = config,
                                            messageId = message.id,
                                            bubblePosition = bubblePosition,
                                            onUnfoldSummary = onUnfoldSummary?.takeIf { !sessionBusy && !readOnly },
                                        )
                                    }
                                }
                            }
                            if (showDeliverables && deliverables.isNotEmpty()) {
                                DisableSelection { DeliverableBar(deliverables) }
                            }
                        }
                    }
                }
                // 快捷栏（交付栏之下、统计栏之上；竖序恒定——流式期隐藏，结束后平滑长出；仅在回合尾显示）
                if (showBottomActions) {
                    val hasCopyable = actionCopyableText.isNotBlank()
                    if (!animateChrome.value) {
                        if (!turnBusy && !readOnly) {
                            DisableSelection {
                                MessageActions(
                                    messageId = message.id,
                                    message = message,
                                    versions = versions,
                                    hasCopyableText = hasCopyable,
                                    isGreeting = isGreeting,
                                    sessionBusy = sessionBusy,
                                    onCopy = copyAction,
                                    onRegenerate = retryAction,
                                    onSwipeVersion = onSwipeVersion,
                                    ttsPhase = listenPhaseAction,
                                    onListen = listenAction,
                                )
                            }
                        }
                    } else {
                        AnimatedVisibility(
                            visible = !turnBusy && !readOnly,
                            enter = expandVertically(tween(ChromeEnterMillis), expandFrom = Alignment.Top) +
                                fadeIn(tween(ChromeEnterMillis)),
                            exit = shrinkVertically(tween(ChromeExitMillis)) + fadeOut(tween(ChromeExitMillis)),
                        ) {
                            DisableSelection {
                                MessageActions(
                                    messageId = message.id,
                                    message = message,
                                    versions = versions,
                                    hasCopyableText = hasCopyable,
                                    isGreeting = isGreeting,
                                    sessionBusy = sessionBusy,
                                    onCopy = copyAction,
                                    onRegenerate = retryAction,
                                    onSwipeVersion = onSwipeVersion,
                                    ttsPhase = listenPhaseAction,
                                    onListen = listenAction,
                                )
                            }
                        }
                    }
                }
                // 统计栏（最底；竖序恒定）：流式期实时跳动，统计没到/无统计不占位——首现原地长出，重入不重播
                if (showBottomActions && config.tokenStats && statsMessage != null) {
                    val hasStats = statsMessage.usage != null || statsMessage.stats != null
                    if (!animateChrome.value) {
                        if (hasStats) {
                            DisableSelection { MessageStatsLine(statsMessage) }
                        }
                    } else {
                        val statsVisibility = remember { MutableTransitionState(hasStats) }
                        statsVisibility.targetState = hasStats
                        AnimatedVisibility(
                            visibleState = statsVisibility,
                            enter = expandVertically(tween(ChromeEnterMillis), expandFrom = Alignment.Top) +
                                fadeIn(tween(ChromeEnterMillis)),
                            exit = shrinkVertically(tween(ChromeExitMillis)) + fadeOut(tween(ChromeExitMillis)),
                        ) {
                            DisableSelection { MessageStatsLine(statsMessage) }
                        }
                    }
                }
            }
        }
    }
}

private class ChromeAnimationFlag(var value: Boolean)

@Preview(showBackground = true)
@Composable
private fun MessageBubblePreview() {
    MioTheme {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            MessageBubble(
                ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("帮我看看这段代码有什么问题")), createdAt = 1_700_000_000_000L),
                versions = listOf("u1"),
                onRegenerate = {},
                onSwipeVersion = { _, _ -> },
                onDelete = {},
                onEdit = { _, _ -> },
            )
            MessageBubble(
                ChatMessage(
                    "a1", ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking("先读一下代码，再逐行检查潜在问题……"),
                        ChatMessagePart.Tool("web_search", "……"),
                        ChatMessagePart.Thinking("综合搜索结果，确定最终回复。"),
                        ChatMessagePart.Text("这段代码主要有一个空指针风险。"),
                    ),
                    createdAt = 1_700_000_000_000L,
                    finishedAt = 1_700_000_004_500L,
                    usage = TokenUsage(promptTokens = 1284, cachedTokens = 640, completionTokens = 356),
                ),
                versions = listOf("a1"),
                onRegenerate = {},
                onSwipeVersion = { _, _ -> },
                onDelete = {},
                onEdit = { _, _ -> },
            )
        }
    }
}
