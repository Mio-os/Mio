package com.mine.mio.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.message.parts.BubbleParts
import com.mine.mio.feature.chat.message.parts.DeliverableBar
import com.mine.mio.feature.chat.message.parts.LocalMessagePhase
import com.mine.mio.feature.chat.message.parts.MessagePhase
import com.mine.mio.feature.chat.message.parts.SummaryBlock
import com.mine.mio.feature.chat.message.parts.richtext.LocalContentDocumentKey
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.pipeline.contentDocumentKeys

private val SecondaryActionGap = 2.dp
private val SecondaryBlockSpacing = 6.dp
private const val SecondaryChromeEnterMillis = 220
private const val SecondaryChromeExitMillis = 300

// 3. 助手回合底栏行：交付栏 + 快捷栏 + 统计行（历史定稿直出零 Transition，流式末尾保留原地展开动效）。
@Composable
internal fun TurnFooterRowItem(
    row: ChatTimelineRow.TurnFooter,
    message: ChatMessage,
    versions: List<String>?,
    config: MessageDisplayConfig,
    actions: MessageListActions,
    sessionBusy: Boolean,
    ttsPhase: TtsPlaybackPhase?,
    onListen: ((String) -> Unit)?,
    readOnly: Boolean,
    modifier: Modifier = Modifier,
) {
    val animateChrome = remember(row.turnHeadMessageId) { FooterAnimationFlag(row.turnActive) }
    if (row.turnActive && !animateChrome.value) animateChrome.value = true

    val context = LocalContext.current
    val actionCopy = row.copyableText ?: remember(message.parts) { message.parts.copyableText() }
    val hasCopyable = actionCopy.isNotBlank()
    val copyCb = remember(context, actionCopy) { { copyTextToClipboard(context, actionCopy) } }
    val retryCb = remember(actions.onRegenerate, row.turnHeadMessageId) { { actions.onRegenerate(row.turnHeadMessageId) } }
    val listenPhase = ttsPhase?.takeIf { hasCopyable }
    val listenCb = remember(onListen, actionCopy) { onListen?.let { play -> { play(actionCopy) } } }

    CompositionLocalProvider(LocalMessageSurfaceVisible provides effectiveInnerContentSurfaceVisible(config)) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(SecondaryActionGap),
            horizontalAlignment = Alignment.Start,
        ) {
            if (row.deliverables.isNotEmpty()) {
                DisableSelection { DeliverableBar(row.deliverables) }
            }
            if (!animateChrome.value) {
                if (!row.turnActive && !readOnly) {
                    DisableSelection {
                        MessageActions(
                            messageId = message.id,
                            message = message,
                            versions = versions,
                            hasCopyableText = hasCopyable,
                            isGreeting = row.isGreeting,
                            sessionBusy = sessionBusy,
                            onCopy = copyCb,
                            onRegenerate = retryCb,
                            onSwipeVersion = actions.onSwipeVersion,
                            ttsPhase = listenPhase,
                            onListen = listenCb,
                        )
                    }
                }
            } else {
                AnimatedVisibility(
                    visible = !row.turnActive && !readOnly,
                    enter = expandVertically(mioTween(SecondaryChromeEnterMillis), expandFrom = Alignment.Top) +
                        fadeIn(mioTween(SecondaryChromeEnterMillis)),
                    exit = shrinkVertically(mioTween(SecondaryChromeExitMillis)) + fadeOut(mioTween(SecondaryChromeExitMillis)),
                ) {
                    DisableSelection {
                        MessageActions(
                            messageId = message.id,
                            message = message,
                            versions = versions,
                            hasCopyableText = hasCopyable,
                            isGreeting = row.isGreeting,
                            sessionBusy = sessionBusy,
                            onCopy = copyCb,
                            onRegenerate = retryCb,
                            onSwipeVersion = actions.onSwipeVersion,
                            ttsPhase = listenPhase,
                            onListen = listenCb,
                        )
                    }
                }
            }
            if (config.tokenStats) {
                if (row.liveStatsEnabled || (row.turnActive && row.statsMessage != null)) {
                    if (!animateChrome.value) {
                        DisableSelection { LiveTurnStatsSlot(row.turnHeadMessageId, row.statsMessage) }
                    } else {
                        val statsVisibility = remember { MutableTransitionState(true) }
                        statsVisibility.targetState = true
                        AnimatedVisibility(
                            visibleState = statsVisibility,
                            enter = expandVertically(mioTween(SecondaryChromeEnterMillis), expandFrom = Alignment.Top) +
                                fadeIn(mioTween(SecondaryChromeEnterMillis)),
                            exit = shrinkVertically(mioTween(SecondaryChromeExitMillis)) + fadeOut(mioTween(SecondaryChromeExitMillis)),
                        ) {
                            DisableSelection { LiveTurnStatsSlot(row.turnHeadMessageId, row.statsMessage) }
                        }
                    }
                } else {
                    val statsMessage = row.statsMessage
                    if (statsMessage != null) {
                        val hasStats = statsMessage.usage != null || statsMessage.stats != null
                        if (!animateChrome.value) {
                            if (hasStats) DisableSelection { MessageStatsLine(statsMessage, singleLineFixedHeight = false) }
                        } else {
                            val statsVisibility = remember { MutableTransitionState(hasStats) }
                            statsVisibility.targetState = hasStats
                            AnimatedVisibility(
                                visibleState = statsVisibility,
                                enter = expandVertically(mioTween(SecondaryChromeEnterMillis), expandFrom = Alignment.Top) +
                                    fadeIn(mioTween(SecondaryChromeEnterMillis)),
                                exit = shrinkVertically(mioTween(SecondaryChromeExitMillis)) + fadeOut(mioTween(SecondaryChromeExitMillis)),
                            ) {
                                DisableSelection { MessageStatsLine(statsMessage, singleLineFixedHeight = false) }
                            }
                        }
                    }
                }
            }
        }
    }
}

// 活跃回合实时统计叶子读点：仅本函数订阅 LiveTurnStatsHolder，避免 150ms 统计刷新牵连 TurnFooterRowItem 重组。
@Composable
private fun LiveTurnStatsSlot(
    turnHeadMessageId: String,
    fallbackMessage: ChatMessage?,
) {
    val statsMessage = LocalLiveTurnStats.current?.statsFor(turnHeadMessageId) ?: fallbackMessage ?: return
    MessageStatsLine(statsMessage, singleLineFixedHeight = true)
}

// 4. 用户气泡行（用户正文 + 附件 + 快捷操作行；置顶舞台时整行即为锚点）。
@Composable
internal fun UserBubbleRowItem(
    row: ChatTimelineRow.UserBubble,
    message: ChatMessage,
    prepared: PreparedMessage,
    config: MessageDisplayConfig,
    actions: MessageListActions,
    sessionBusy: Boolean,
    readOnly: Boolean,
    modifier: Modifier = Modifier,
) {
    val phase = if (row.isPending) MessagePhase.Pending else MessagePhase.Settled
    val context = LocalContext.current
    val copyText = remember(message.parts) { message.parts.copyableText() }
    val copyCb = remember(context, copyText) { { copyTextToClipboard(context, copyText) } }
    val retryCb = remember(actions.onRegenerate, message.id) { { actions.onRegenerate(message.id) } }

    CompositionLocalProvider(
        LocalMessagePhase provides phase,
        LocalBodyStreaming provides false,
        LocalMessageSurfaceVisible provides effectiveInnerContentSurfaceVisible(config),
    ) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(SecondaryActionGap),
            horizontalAlignment = Alignment.End,
        ) {
            MessageBubbleContent(
                message = message,
                displayedParts = prepared.parts,
                enabled = true,
                sessionBusy = sessionBusy,
                isGreeting = false,
                readOnly = readOnly,
                config = config,
                ttsPhase = null,
                onCopy = copyCb.takeIf { copyText.isNotBlank() },
                onRetry = retryCb,
                onListen = null,
                onExpandEdit = actions.onExpandEdit,
                onEdit = actions.onEdit,
                onDelete = actions.onDelete,
                allowEdit = true,
                rowKey = row.stableKey,
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(SecondaryBlockSpacing),
                    horizontalAlignment = Alignment.End,
                ) {
                    BubbleParts(
                        prepared = prepared,
                        isUser = true,
                        config = config,
                        messageId = message.id,
                        bubblePosition = BubbleGroupPosition.Solo,
                        onUnfoldSummary = actions.onUnfoldSummary.takeIf { !sessionBusy && !readOnly },
                    )
                }
            }
            if (!readOnly) {
                DisableSelection {
                    MessageActions(
                        messageId = message.id,
                        message = message,
                        versions = null,
                        hasCopyableText = copyText.isNotBlank(),
                        isGreeting = false,
                        sessionBusy = sessionBusy,
                        onCopy = copyCb,
                        onRegenerate = retryCb,
                        onSwipeVersion = actions.onSwipeVersion,
                        ttsPhase = null,
                        onListen = null,
                    )
                }
            }
        }
    }
}

// 5. 独立摘要卡行（无头像、无外层气泡，底部仅提供复制操作）。
@Composable
internal fun SummaryCardRowItem(
    row: ChatTimelineRow.SummaryCard,
    message: ChatMessage,
    prepared: PreparedMessage,
    config: MessageDisplayConfig,
    actions: MessageListActions,
    sessionBusy: Boolean,
    readOnly: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val copyText = remember(message.parts) { message.parts.copyableText() }
    val copyCb = remember(context, copyText) { { copyTextToClipboard(context, copyText) } }
    val docKeys = remember(row.messageId, prepared.parts) { contentDocumentKeys(row.messageId, prepared.parts) }
    val onUnfold = remember(actions.onUnfoldSummary, row.messageId, sessionBusy, readOnly) {
        if (!sessionBusy && !readOnly) {
            { actions.onUnfoldSummary(row.messageId) }
        } else {
            null
        }
    }

    CompositionLocalProvider(
        LocalMessagePhase provides MessagePhase.Settled,
        LocalBodyStreaming provides false,
        LocalMessageSurfaceVisible provides effectiveInnerContentSurfaceVisible(config),
        LocalReadPart provides ReadPart(row.messageId, row.partIndex),
        LocalContentDocumentKey provides docKeys.getOrNull(row.partIndex),
    ) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(SecondaryActionGap),
            horizontalAlignment = Alignment.Start,
        ) {
            ProvideRichContentContext(row.messageId, row.partIndex, config.mermaidEnabled) {
                SummaryBlock(
                    part = row.part,
                    config = config,
                    preparedArtifact = prepared.artifact(row.partIndex, row.part.content, config.latexEnabled),
                    onUnfold = onUnfold,
                )
            }
            if (!readOnly) {
                DisableSelection {
                    MessageActions(
                        messageId = message.id,
                        message = message,
                        versions = null,
                        hasCopyableText = copyText.isNotBlank(),
                        isGreeting = false,
                        sessionBusy = sessionBusy,
                        onCopy = copyCb,
                        onRegenerate = {},
                        onSwipeVersion = actions.onSwipeVersion,
                        ttsPhase = null,
                        onListen = null,
                    )
                }
            }
        }
    }
}

private class FooterAnimationFlag(var value: Boolean)
