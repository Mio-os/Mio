package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.mio.core.audio.TtsPlaybackController
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.audio.TtsPlaybackState
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.feature.chat.pipeline.PreparedMessage

private val ItemZeroGap = 0.dp
private val ItemActionGap = 2.dp

// 等待指示器 item 的稳定 key（与消息 id 不冲突）
private const val GeneratingIndicatorItemKey = "generating-indicator"

internal const val AssistantRichTextCharsThreshold = 600

// 极简正向拍平列表条目 DSL：
// 每条 ChatTimelineRow 即为一个独立 LazyColumn 项（回合头 / TG 积木泡或无缝切片 / 底栏 / 用户泡 / 摘要 / 事件卡）；
// 等待指示器画在末行下方，随末行滚动且不改变列表项结构。
internal fun LazyListScope.messageItems(
    messages: List<ChatMessage>,
    preparedMessages: Map<String, PreparedMessage> = emptyMap(),
    versions: Map<String, List<String>>,
    generating: Boolean,
    config: MessageDisplayConfig,
    actions: MessageListActions = MessageListActions(),
    sessionBusy: Boolean = generating,
    ttsController: TtsPlaybackController? = null,
    ttsState: TtsPlaybackState? = null,
    awaiting: Boolean = false,
    awaitingRetry: String? = null,
    awaitingStatus: String? = null,
    skipInitialIndicatorEnter: Boolean = false,
    suppressTailIndicator: Boolean = false,
    probeSlot: Int = 0,
    readOnly: Boolean = false,
    newerCount: Int = 0,
    rows: List<ChatTimelineRow>,
) {
    itemsIndexed(
        items = rows,
        key = { _, row -> row.stableKey },
        contentType = { _, row -> row.contentType },
    ) { rowIndex, row ->
        val message = messages.getOrNull(row.messageIndex) ?: return@itemsIndexed
        if (ProbeGate.scrollTraceOn) remember(row.stableKey) {
            ChatScrollProbe.ev("item首组合") { "row=$rowIndex msgIdx=${row.messageIndex} key=${row.stableKey.takeLast(12)}" }
            true
        }
        val isLast = rowIndex == rows.lastIndex
        val topStage = LocalTopStageAnchor.current
        val shapes = LocalMioStyleKit.current.shapes
        val rowGap = when {
            isLast -> ItemZeroGap
            row.gapAfter == ChatRowGap.None -> ItemZeroGap
            row.gapAfter == ChatRowGap.FusedBubbleGap -> shapes.groupItemSpacing
            row.gapAfter == ChatRowGap.HeaderToBodyGap -> AvatarBubbleGap
            row.gapAfter == ChatRowGap.ActionRowGap -> ItemActionGap
            else -> Dimens.spacingM
        }
        val spacing = if (rowGap > ItemZeroGap) Modifier.padding(bottom = rowGap) else Modifier
        val rowModifier = if (isLast && config.pinUserMessage) {
            val pinnedId = topStage?.messageId
            val isAnchorRow = pinnedId != null && row.messageId == pinnedId &&
                rows.indexOfFirst { it.messageId == pinnedId } == rowIndex
            spacing.topStageMinHeight(topStage, row.messageId, isAnchorRow = isAnchorRow)
        } else {
            spacing
        }

        val depth = messages.size - 1 - row.messageIndex + newerCount
        val prepared = preparedMessages[message.id]
            ?.takeIf { it.matchesDisplay(message, config.markdownEnabled) }
            ?: remember(message, config.markdownEnabled, config.latexEnabled, depth) {
                PreparedMessage.plain(message, config.markdownEnabled, config.latexEnabled, depth)
            }

        val ttsPhase = if (message.role == ChatRole.Assistant && ttsController != null) {
            if (ttsState?.activeMessageId == message.id) ttsState.phase else TtsPlaybackPhase.Idle
        } else {
            null
        }
        val onListen = remember(ttsController, message.id, ttsPhase != null) {
            if (ttsPhase != null && ttsController != null) {
                { text: String -> ttsController.toggle(message.id, text) }
            } else {
                null
            }
        }

        Column(rowModifier) {
            when (row) {
                is ChatTimelineRow.TurnHeader -> TurnHeaderRowItem(
                    row = row,
                    message = message,
                    prepared = prepared,
                    config = config,
                    actions = actions,
                    sessionBusy = sessionBusy,
                    ttsPhase = ttsPhase,
                    onListen = onListen,
                    readOnly = readOnly,
                    modifier = Modifier.traceBubbleBounds(probeSlot, row.stableKey),
                )
                is ChatTimelineRow.AssistantBubble -> AssistantBubbleRowItem(
                    row = row,
                    message = message,
                    prepared = prepared,
                    config = config,
                    actions = actions,
                    sessionBusy = sessionBusy,
                    ttsPhase = ttsPhase,
                    onListen = onListen,
                    readOnly = readOnly,
                    modifier = Modifier.traceBubbleBounds(probeSlot, row.stableKey),
                )
                is ChatTimelineRow.TurnFooter -> TurnFooterRowItem(
                    row = row,
                    message = message,
                    versions = if (row.isGreeting) versions[message.id] else null,
                    config = config,
                    actions = actions,
                    sessionBusy = sessionBusy,
                    ttsPhase = ttsPhase,
                    onListen = onListen,
                    readOnly = readOnly,
                    modifier = Modifier.traceBubbleBounds(probeSlot, row.stableKey),
                )
                is ChatTimelineRow.UserBubble -> UserBubbleRowItem(
                    row = row,
                    message = message,
                    prepared = prepared,
                    config = config,
                    actions = actions,
                    sessionBusy = sessionBusy,
                    readOnly = readOnly,
                    modifier = Modifier
                        .traceBubbleBounds(probeSlot, row.stableKey)
                        .topStageAnchorMeasure(topStage, row.messageId),
                )
                is ChatTimelineRow.SummaryCard -> SummaryCardRowItem(
                    row = row,
                    message = message,
                    prepared = prepared,
                    config = config,
                    actions = actions,
                    sessionBusy = sessionBusy,
                    readOnly = readOnly,
                    modifier = Modifier.traceBubbleBounds(probeSlot, row.stableKey),
                )
                is ChatTimelineRow.EventTrigger -> {
                    val innerSurfaceVisible = effectiveInnerContentSurfaceVisible(config)
                    CompositionLocalProvider(LocalMessageSurfaceVisible provides innerSurfaceVisible) {
                        InlineNonBodyContent {
                            EventTriggerCard(
                                message = message,
                                config = config,
                                modifier = Modifier
                                    .traceBubbleBounds(probeSlot, row.stableKey)
                                    .topStageAnchorMeasure(topStage, row.messageId),
                            )
                        }
                    }
                }
            }
            if (isLast && !suppressTailIndicator) {
                InlineNonBodyContent {
                    TailGeneratingIndicator(awaiting, awaitingRetry, awaitingStatus, skipInitialIndicatorEnter)
                }
            }
        }
    }

    // 空列表或尚未产生可见行时，仍在正文区显示零高度等待提示。
    if (rows.isEmpty() && awaiting && !suppressTailIndicator) {
        item(key = GeneratingIndicatorItemKey) {
            InlineNonBodyContent {
                TailGeneratingIndicator(true, awaitingRetry, awaitingStatus, skipInitialIndicatorEnter)
            }
        }
    }
}

// 区分轻量/重型消息行 contentType（保留纯函数口径与既有契约单测一致）。
internal fun messageRowContentType(message: ChatMessage, streaming: Boolean = false): String {
    if (message.role == ChatRole.User) {
        return if (isEventTriggerMessage(message)) "trigger" else "user_message"
    }
    if (streaming) return "assistant_rich"
    var textChars = 0
    for (part in message.parts) {
        when (part) {
            is ChatMessagePart.Text -> {
                textChars += part.content.length
                if (textChars >= AssistantRichTextCharsThreshold) return "assistant_rich"
            }
            is ChatMessagePart.NativeState -> Unit
            is ChatMessagePart.Thinking,
            is ChatMessagePart.Tool,
            is ChatMessagePart.Hook,
            is ChatMessagePart.Image,
            is ChatMessagePart.Document,
            is ChatMessagePart.WebSearch,
            is ChatMessagePart.A2ui,
            is ChatMessagePart.McpApp,
            is ChatMessagePart.Summary,
            is ChatMessagePart.Deliverable -> return "assistant_rich"
        }
    }
    return "assistant_short"
}
