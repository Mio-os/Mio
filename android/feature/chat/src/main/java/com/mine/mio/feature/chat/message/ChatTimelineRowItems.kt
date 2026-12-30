package com.mine.mio.feature.chat.message

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.MioEaseOut
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.ContinuousRoundedCornerShape
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.LocalEffectiveEffectPreferences
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.cornerShapeFor
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.LocalChatRuntimeDeps
import com.mine.mio.feature.chat.message.parts.AssistantBodyItems
import com.mine.mio.feature.chat.message.parts.LocalMessagePhase
import com.mine.mio.feature.chat.message.parts.MessagePhase
import com.mine.mio.feature.chat.message.parts.ReplyImageAttachment
import com.mine.mio.feature.chat.message.parts.TurnProcessPill
import com.mine.mio.feature.chat.message.parts.richtext.LocalContentDocumentKey
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownBlocksSliceContent
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownSegmentSliceContent
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.pipeline.a2uiOrdinals
import com.mine.mio.feature.chat.pipeline.contentDocumentKeys

private val RowBubbleVerticalPadding = 10.dp
private val RowSliceHalfGap = 6.dp
private val RowBlockSpacing = 6.dp
private val RowZeroCorner = 0.dp
private const val RowBodyRevealMillis = 140
private val BubbleZeroProbeSize = Size(100f, 100f)
private val BubbleZeroProbeDensity = Density(1f)
private const val BubbleZeroCornerEpsilonPx = 0.01f

private fun CornerBasedShape.isZeroCornerBubble(): Boolean =
    topStart.toPx(BubbleZeroProbeSize, BubbleZeroProbeDensity) <= BubbleZeroCornerEpsilonPx &&
        topEnd.toPx(BubbleZeroProbeSize, BubbleZeroProbeDensity) <= BubbleZeroCornerEpsilonPx &&
        bottomEnd.toPx(BubbleZeroProbeSize, BubbleZeroProbeDensity) <= BubbleZeroCornerEpsilonPx &&
        bottomStart.toPx(BubbleZeroProbeSize, BubbleZeroProbeDensity) <= BubbleZeroCornerEpsilonPx

// 聊天流消息表面显隐唯一权威计算入口：
// 统一合取用户「显示消息气泡」偏好、宿主有效偏好投影与当前风格包 `suspensions.suspendMessageBubble`，
// 保证所有时间线行（助手/用户/底栏/摘要/事件触发卡）与选区容器 100% 同步无撕裂。
@Composable
internal fun effectiveMessageSurfaceVisible(config: MessageDisplayConfig): Boolean =
    config.messageBubble &&
        LocalEffectiveEffectPreferences.current.messageBubble &&
        !LocalMioStyleKit.current.suspensions.suspendMessageBubble

// 聊天内嵌内容表面（代码块/折叠卡/表格/图片框/摘要/事件卡/交付卡）显隐唯一权威计算入口：
// 若风格包暂挂标准消息气泡但通过 `preserveInnerContentSurfacesWhenBubbleSuspended = true` 自绘硬框舞台，
// 在用户原始气泡偏好 `config.userMessageBubblePreference` 为 true 时保留内部已编译表面（即使 `applyEffectivePreferences` 已将 `config.messageBubble` 投影为 false），
// 防止真实 ChatScreen 链路下代码块/表格反被 `.untinted()` 擦成透明无边框。
@Composable
internal fun effectiveInnerContentSurfaceVisible(config: MessageDisplayConfig): Boolean {
    if (effectiveMessageSurfaceVisible(config)) return true
    val kit = LocalMioStyleKit.current
    return config.userMessageBubblePreference &&
        kit.suspensions.suspendMessageBubble &&
        kit.chatStageRenderer.preserveInnerContentSurfacesWhenBubbleSuspended
}

// 唯一气泡形状派生入口：真实消费 StylePack.tokens.shapes.bubble 与 cornerCurve，
// 支持 0dp 硬框（RectangleShape / 0dp 圆角）、切角族、超椭圆（Squircle）及长文切片 openTop/openBottom 无缝拼接。
internal fun chatBubbleShapeForPack(
    tokens: StylePackTokens,
    isUser: Boolean,
    position: BubbleGroupPosition,
    openTop: Boolean = false,
    openBottom: Boolean = false,
): Shape {
    val shapes = tokens.shapes
    val bubbleToken = shapes.bubble
    if (bubbleToken !is CornerBasedShape) {
        return shapes.bubbleSlice(openTop = openTop, openBottom = openBottom)
    }
    if (bubbleToken.isZeroCornerBubble() || (openTop && openBottom)) {
        return RectangleShape
    }
    val outer = shapes.groupOuterCorner
    val inner = shapes.groupInnerCorner
    val tail = shapes.bubbleTailCorner
    val topStart = when {
        openTop -> RowZeroCorner
        position == BubbleGroupPosition.Solo || position == BubbleGroupPosition.First -> if (isUser) outer else tail
        else -> inner
    }
    val topEnd = when {
        openTop -> RowZeroCorner
        position == BubbleGroupPosition.Solo || position == BubbleGroupPosition.First -> if (isUser) tail else outer
        else -> inner
    }
    val bottomEnd = when {
        openBottom -> RowZeroCorner
        position == BubbleGroupPosition.Solo || position == BubbleGroupPosition.Last -> outer
        else -> inner
    }
    val bottomStart = when {
        openBottom -> RowZeroCorner
        position == BubbleGroupPosition.Solo || position == BubbleGroupPosition.Last -> outer
        else -> inner
    }
    if (bubbleToken !is RoundedCornerShape && bubbleToken !is ContinuousRoundedCornerShape) {
        return bubbleToken.copy(
            topStart = CornerSize(topStart),
            topEnd = CornerSize(topEnd),
            bottomEnd = CornerSize(bottomEnd),
            bottomStart = CornerSize(bottomStart),
        )
    }
    val effectiveCurve = if (bubbleToken is ContinuousRoundedCornerShape) {
        CornerCurve.Squircle
    } else {
        shapes.cornerCurve
    }
    return cornerShapeFor(
        curve = effectiveCurve,
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
    )
}

// 1. 独立回合顶栏行：32dp 单层毛玻璃/实底圆形头像 + 名称/时间 + 右侧 TurnProcessPill。
@Composable
internal fun TurnHeaderRowItem(
    row: ChatTimelineRow.TurnHeader,
    message: ChatMessage,
    prepared: PreparedMessage,
    config: MessageDisplayConfig,
    actions: MessageListActions,
    sessionBusy: Boolean,
    ttsPhase: TtsPlaybackPhase?,
    onListen: ((String) -> Unit)?,
    readOnly: Boolean,
    modifier: Modifier = Modifier,
) {
    val showPill = !row.isUser && row.pillSummary.hasProcess
    val headerContent: @Composable () -> Unit = {
        DisableSelection {
            MessageHeader(
                isUser = row.isUser,
                config = config,
                createdAt = message.createdAt,
                surging = row.surging,
                modelId = message.modelId,
                trailing = if (showPill) {
                    {
                        TurnProcessPill(
                            summary = row.pillSummary,
                            turnHeadMessageId = row.turnHeadMessageId,
                            hazeState = config.hazeState,
                        )
                    }
                } else {
                    null
                },
            )
        }
    }
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = if (row.isUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (!row.isUser && row.pureProcessTurn) {
            val context = LocalContext.current
            val menuEnabled = !row.turnActive
            val ownCopy = remember(message.parts, menuEnabled) {
                if (menuEnabled) message.parts.copyableText() else ""
            }
            val copyCb = remember(context, ownCopy) { { copyTextToClipboard(context, ownCopy) } }
            val retryCb = remember(actions.onRegenerate, row.turnHeadMessageId) { { actions.onRegenerate(row.turnHeadMessageId) } }
            val listenCb = remember(onListen, ownCopy) { onListen?.let { play -> { play(ownCopy) } } }
            MessageBubbleContent(
                message = message,
                displayedParts = prepared.parts,
                enabled = menuEnabled,
                sessionBusy = sessionBusy,
                isGreeting = row.isGreeting,
                readOnly = readOnly,
                config = config,
                ttsPhase = ttsPhase?.takeIf { ownCopy.isNotBlank() },
                onCopy = copyCb.takeIf { ownCopy.isNotBlank() },
                onRetry = retryCb,
                onListen = listenCb,
                onExpandEdit = actions.onExpandEdit,
                onEdit = actions.onEdit,
                onDelete = actions.onDelete,
                allowEdit = ownCopy.isNotBlank(),
                rowKey = row.stableKey,
                content = headerContent,
            )
        } else {
            headerContent()
        }
    }
}

// 仅全新出现的整批流式气泡执行淡入；流式前缀剥离出的已冻结切片与活跃尾块此前已在屏上可见，严禁从 alpha=0 重演淡入导致闪烁。
internal fun shouldRevealAssistantBubbleRow(row: ChatTimelineRow.AssistantBubble): Boolean =
    row.isMessageActive && row.slice is AssistantBubbleSlice.WholeBatch && !row.openTop && !row.openBottom

// 2. 助手正文气泡行（单消息单泡 + 跨消息续跑组合 + 长文切片无缝拼接，零二次虚拟化）。
@Composable
internal fun AssistantBubbleRowItem(
    row: ChatTimelineRow.AssistantBubble,
    message: ChatMessage,
    prepared: PreparedMessage,
    config: MessageDisplayConfig,
    actions: MessageListActions,
    sessionBusy: Boolean,
    ttsPhase: TtsPlaybackPhase?,
    onListen: ((String) -> Unit)?,
    readOnly: Boolean,
    modifier: Modifier = Modifier,
) {
    val phase = if (row.isMessageActive) MessagePhase.Streaming else MessagePhase.Settled
    val bodyStreaming = phase.isActive
    val kit = LocalMioStyleKit.current
    val instantMotion = LocalReducedMotion.current || kit.tokens.motion.paradigm == MotionParadigm.Instant
    val shouldReveal = !instantMotion && shouldRevealAssistantBubbleRow(row)
    var revealDone by remember(row.stableKey) { mutableStateOf(!shouldReveal) }
    val revealAlpha = if (!revealDone) remember(row.stableKey) { Animatable(0f) } else null
    val revealSpec = mioTween<Float>(durationMillis = RowBodyRevealMillis, easing = MioEaseOut)
    if (revealAlpha != null) {
        LaunchedEffect(revealAlpha) {
            revealAlpha.animateTo(1f, revealSpec)
            revealDone = true
        }
    }
    val revealMod = if (revealAlpha != null) Modifier.graphicsLayer { alpha = revealAlpha.value } else Modifier

    val context = LocalContext.current
    val menuEnabled = !bodyStreaming && !row.turnActive
    val ownCopy = remember(message.parts, menuEnabled) {
        if (menuEnabled) message.parts.copyableText() else ""
    }
    val copyCb = remember(context, ownCopy) { { copyTextToClipboard(context, ownCopy) } }
    val retryCb = remember(actions.onRegenerate, row.turnHeadMessageId) { { actions.onRegenerate(row.turnHeadMessageId) } }
    val listenCb = remember(onListen, ownCopy) { onListen?.let { play -> { play(ownCopy) } } }

    val renderParts = prepared.parts
    val docKeys = remember(row.messageId, renderParts) { contentDocumentKeys(row.messageId, renderParts) }
    val a2uiOrdinals = remember(renderParts) { renderParts.a2uiOrdinals() }
    val a2uiHost = if (renderParts.any { it is ChatMessagePart.A2ui }) {
        LocalChatRuntimeDeps.current.a2uiHostOf?.invoke(row.messageId)
    } else {
        null
    }

    val haze = config.hazeState
    val sliceShape = chatBubbleShapeForPack(
        tokens = kit.tokens,
        isUser = false,
        position = row.bubblePosition,
        openTop = row.openTop,
        openBottom = row.openBottom,
    )
    // 长单批被拆成无缝多切片时统一拉满容器宽，保证上下切片左右边线 0.0px 对齐；短气泡保持自然包裹宽度。
    val isSliced = row.openTop || row.openBottom
    val widthMod = if (isSliced) Modifier.fillMaxWidth() else Modifier
    val topPad = if (row.openTop) RowSliceHalfGap else RowBubbleVerticalPadding
    val bottomPad = if (row.openBottom) RowSliceHalfGap else RowBubbleVerticalPadding
    val surfaceVisible = effectiveMessageSurfaceVisible(config)
    val innerContentSurfaceVisible = effectiveInnerContentSurfaceVisible(config)

    CompositionLocalProvider(
        LocalMessagePhase provides phase,
        LocalBodyStreaming provides bodyStreaming,
        LocalMessageSurfaceVisible provides innerContentSurfaceVisible,
    ) {
        Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            MessageBubbleContent(
                message = message,
                displayedParts = renderParts,
                enabled = menuEnabled,
                sessionBusy = sessionBusy,
                isGreeting = row.isGreeting,
                readOnly = readOnly,
                config = config,
                ttsPhase = ttsPhase?.takeIf { ownCopy.isNotBlank() },
                onCopy = copyCb.takeIf { ownCopy.isNotBlank() },
                onRetry = retryCb,
                onListen = listenCb,
                onExpandEdit = actions.onExpandEdit,
                onEdit = actions.onEdit,
                onDelete = actions.onDelete,
                allowEdit = true,
                rowKey = row.stableKey,
            ) {
                kit.chatStageRenderer.MessageFrame(
                    isUser = false,
                    openTop = row.openTop,
                    openBottom = row.openBottom,
                    isSliced = isSliced,
                    surfaceVisible = surfaceVisible,
                    hazeState = haze,
                    shape = sliceShape,
                    modifier = widthMod.then(revealMod),
                ) {
                    Column(
                        modifier = widthMod.padding(
                            start = Dimens.spacingM,
                            end = Dimens.spacingM,
                            top = topPad,
                            bottom = bottomPad,
                        ),
                    ) {
                        when (val slice = row.slice) {
                            is AssistantBubbleSlice.WholeBatch -> {
                                if (slice.items.isNotEmpty()) {
                                    AssistantBodyItems(
                                        items = slice.items,
                                        prepared = prepared,
                                        config = config,
                                        messageId = row.messageId,
                                        a2uiHost = a2uiHost,
                                        a2uiOrdinals = a2uiOrdinals,
                                        contentKeys = docKeys,
                                        onUnfoldSummary = actions.onUnfoldSummary.takeIf { !sessionBusy && !readOnly },
                                    )
                                }
                                if (slice.replyImage != null) {
                                    InlineNonBodyContent {
                                        ReplyImageAttachment(
                                            slice.replyImage,
                                            topSpacing = if (slice.items.isNotEmpty()) RowBlockSpacing else RowZeroCorner,
                                        )
                                    }
                                }
                            }
                            is AssistantBubbleSlice.MarkdownSegment -> {
                                CompositionLocalProvider(
                                    LocalReadPart provides ReadPart(row.messageId, slice.partIndex),
                                    LocalContentDocumentKey provides docKeys.getOrNull(slice.partIndex),
                                ) {
                                    ProvideRichContentContext(row.messageId, slice.partIndex, config.mermaidEnabled) {
                                        MarkdownSegmentSliceContent(
                                            segment = slice.segment,
                                            artifact = slice.artifact,
                                            bodyStreaming = bodyStreaming,
                                            hazeState = haze,
                                            htmlEnabled = config.htmlEnabled,
                                        )
                                    }
                                }
                            }
                            is AssistantBubbleSlice.MarkdownBlocks -> {
                                if (slice.leadingItems.isNotEmpty()) {
                                    AssistantBodyItems(
                                        items = slice.leadingItems,
                                        prepared = prepared,
                                        config = config,
                                        messageId = row.messageId,
                                        a2uiHost = a2uiHost,
                                        a2uiOrdinals = a2uiOrdinals,
                                        contentKeys = docKeys,
                                        onUnfoldSummary = actions.onUnfoldSummary.takeIf { !sessionBusy && !readOnly },
                                    )
                                    Spacer(Modifier.height(RowBlockSpacing))
                                }
                                CompositionLocalProvider(
                                    LocalReadPart provides ReadPart(row.messageId, slice.partIndex),
                                    LocalContentDocumentKey provides docKeys.getOrNull(slice.partIndex),
                                ) {
                                    ProvideRichContentContext(row.messageId, slice.partIndex, config.mermaidEnabled) {
                                        MarkdownBlocksSliceContent(
                                            blocks = slice.blocks,
                                            startIndex = slice.startIndex,
                                            artifact = slice.artifact,
                                            bodyStreaming = bodyStreaming,
                                            hazeState = haze,
                                            htmlEnabled = config.htmlEnabled,
                                        )
                                    }
                                }
                            }
                            is AssistantBubbleSlice.AuxiliaryItems -> {
                                if (slice.items.isNotEmpty()) {
                                    AssistantBodyItems(
                                        items = slice.items,
                                        prepared = prepared,
                                        config = config,
                                        messageId = row.messageId,
                                        a2uiHost = a2uiHost,
                                        a2uiOrdinals = a2uiOrdinals,
                                        contentKeys = docKeys,
                                        onUnfoldSummary = actions.onUnfoldSummary.takeIf { !sessionBusy && !readOnly },
                                    )
                                }
                                if (slice.replyImage != null) {
                                    InlineNonBodyContent {
                                        ReplyImageAttachment(
                                            slice.replyImage,
                                            topSpacing = if (slice.items.isNotEmpty()) RowBlockSpacing else RowZeroCorner,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
