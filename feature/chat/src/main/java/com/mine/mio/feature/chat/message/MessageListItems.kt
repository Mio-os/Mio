package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.viewstate.SavedBodyBlock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import com.mine.mio.core.designsystem.theme.Dimens
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.parts.LocalMessagePhase
import com.mine.mio.feature.chat.message.parts.MessagePhase
import com.mine.mio.feature.chat.message.parts.resolveMessagePhase
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.audio.TtsPlaybackController
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.audio.TtsPlaybackState

// 消息列表条目 DSL（正向布局：消息时间正序，新内容在底；纯消息项，无底锚）。
// ⚠ 新消息插入不自动进视口（key 锚定保旧位）——跟随中的可见性由钉底效应按探出量补滚，是功能不是冗余。
// 等待指示器画在末条下面的留白，随末条滚动，显隐不改变列表结构。
internal fun LazyListScope.messageItems(
    messages: List<ChatMessage>,
    preparedMessages: Map<String, PreparedMessage> = emptyMap(),
    versions: Map<String, List<String>>,
    generating: Boolean,
    config: MessageDisplayConfig,
    actions: MessageListActions = MessageListActions(),
    sessionBusy: Boolean = generating,
    hasUserMessage: Boolean = true,
    // 完成折盒读位延后（仅作用末条）
    ttsController: TtsPlaybackController? = null,
    ttsState: TtsPlaybackState? = null,
    // 等待指示器：请求在途无 chunk、触顶压缩阻塞态或重试期间为真
    awaiting: Boolean = false,
    awaitingRetry: String? = null,
    awaitingStatus: String? = null,
    skipInitialIndicatorEnter: Boolean = false,
    // 悬浮实时执行胶囊在场时互斥卸载尾行转圈，杜绝同帧双活进度指示器。
    suppressTailIndicator: Boolean = false,
    // 取证槽位号（逐气泡坐标探针的来源标）
    probeSlot: Int = 0,
    readOnly: Boolean = false,
    newerCount: Int = 0,
    rows: List<MessageReadRow>,
    restoredAnchorId: String? = null,
    restoredBlock: SavedBodyBlock? = null,
) {
    // 头像涌动：仅命中「正在流式/交接中的末尾助手消息」（流式回复经 withLive 叠加恒在数据链尾）
    val lastMessageId = messages.lastOrNull()?.id
    itemsIndexed(
        rows,
        key = { _, row -> row.key(messages) },
        contentType = { rowIndex, row ->
            messageRowContentType(messages[row.index], streaming = generating && rowIndex == rows.lastIndex)
        },
    ) { rowIndex, row ->
        val index = row.index
        val message = messages[index]
        // 取证（随全局 ProbeGate）：条目首次进屏组合时刻（冷组合成本归属判据）
        if (ProbeGate.scrollTraceOn) remember(row.key(messages)) {
            ChatScrollProbe.ev("item首组合") { "idx=$index id=${message.id.takeLast(6)}" }
            true
        }
        val isLast = rowIndex == rows.lastIndex
        val topStage = LocalTopStageAnchor.current
        val spacing = if (isLast) Modifier else Modifier.padding(bottom = Dimens.spacingM)
        val rowModifier = if (isLast && config.pinUserMessage) {
            spacing.topStageMinHeight(topStage, message.id)
        } else {
            spacing
        }
        // 事件驱动唤醒（role=User 但 source≠user：定时/目标续跑/子代理回报/后台作业/外部调用）：
        // 渲染触发卡（DSH turn-trigger）——不走气泡 chrome（无操作/统计/朗读行），下方回复照常气泡
        if (message.role == ChatRole.User && message.source != MessageSource.USER) {
            InlineNonBodyContent {
                Column(rowModifier) {
                    EventTriggerCard(
                        message = message,
                        config = config,
                        modifier = Modifier
                            .traceBubbleBounds(probeSlot, message.id)
                            .topStageAnchorMeasure(topStage, message.id),
                    )
                    if (isLast && !suppressTailIndicator) {
                        TailGeneratingIndicator(awaiting, awaitingRetry, awaitingStatus, skipInitialIndicatorEnter)
                    }
                }
            }
            return@itemsIndexed
        }
        // 相位按角色给：每条助手消息都有听按钮（用户行不需要朗读）；null = 不显示。
        // 非本条的加载/播放中一律视作空闲；流式中的末条操作行是占位，天然不露按钮。
        val ttsPhase = if (message.role == ChatRole.Assistant && ttsController != null) {
            if (ttsState?.activeMessageId == message.id) ttsState.phase else TtsPlaybackPhase.Idle
        } else {
            null
        }
        Column(rowModifier) {
            val depth = messages.size - 1 - index + newerCount
            val prepared = preparedMessages[message.id]
                ?.takeIf { it.matchesDisplay(message, config.markdownEnabled) }
                ?: remember(message, config.markdownEnabled, config.latexEnabled, depth) {
                    PreparedMessage.plain(message, config.markdownEnabled, config.latexEnabled, depth)
                }
            val phase = resolveMessagePhase(message, isLast, generating)
            CompositionLocalProvider(
                LocalRestoredReadBlock provides restoredBlock.takeIf { message.id == restoredAnchorId },
                LocalMessagePhase provides phase,
            ) {
                val isGreeting = !hasUserMessage && message.role == ChatRole.Assistant
                MessageBubble(
                    message = message,
                    prepared = prepared,
                    versions = if (isGreeting) versions[message.id] else null,
                    modifier = Modifier
                        .traceBubbleBounds(probeSlot, message.id)
                        .topStageAnchorMeasure(topStage, message.id),
                    onRegenerate = actions.onRegenerate,
                    onSwipeVersion = actions.onSwipeVersion,
                    onDelete = actions.onDelete,
                    onEdit = actions.onEdit,
                    onUnfoldSummary = actions.onUnfoldSummary,
                    onExpandEdit = actions.onExpandEdit,
                    config = config,
                    surging = phase.isActive && config.avatarSurge &&
                        message.role == ChatRole.Assistant && message.id == lastMessageId,
                    // 流式/交接中的末条：由 MessagePhase 统一收口快捷栏、头像与正文节奏
                    streaming = phase == MessagePhase.Streaming || (generating && isLast),
                    sessionBusy = sessionBusy,
                    isGreeting = isGreeting,
                    // 读位延后折：只在「末条刚结束、用户还在读」的窗口里生效
                    // 朗读相位与开关（text 由气泡侧从 parts 提取——朗读面与复制面同源）
                    ttsPhase = ttsPhase,
                    readOnly = readOnly,
                    onListen = remember(ttsController, message.id, ttsPhase != null) {
                        if (ttsPhase != null && ttsController != null) {
                            { text: String -> ttsController.toggle(message.id, text) }
                        } else {
                            null
                        }
                    },
                )
            }
            if (isLast && !suppressTailIndicator) InlineNonBodyContent {
                TailGeneratingIndicator(awaiting, awaitingRetry, awaitingStatus, skipInitialIndicatorEnter)
            }
        }
    }
    // 空列表没有宿主，仍可在正文区显示零高度等待提示。
    if (messages.isEmpty() && awaiting && !suppressTailIndicator) {
        item(key = GeneratingIndicatorItemKey) {
            InlineNonBodyContent {
                TailGeneratingIndicator(true, awaitingRetry, awaitingStatus, skipInitialIndicatorEnter)
            }
        }
    }
}

// 等待指示器 item 的稳定 key（与消息 id 不冲突）
private const val GeneratingIndicatorItemKey = "generating-indicator"

internal const val AssistantRichTextCharsThreshold = 600

// 区分轻量/重型消息行 contentType，供 Compose LazyLayoutPrefetchState 精确统计每类行的平均组合与测量耗时；
// 流式生成中的助手消息恒定归为 assistant_rich，避免流式增长跨越 600 字阈值中途切 contentType。
internal fun messageRowContentType(message: ChatMessage, streaming: Boolean = false): String {
    if (message.role == ChatRole.User) {
        return if (message.source != MessageSource.USER) "trigger" else "user_message"
    }
    if (streaming) return "assistant_rich"
    var textChars = 0
    for (part in message.parts) {
        when (part) {
            is ChatMessagePart.Text -> {
                textChars += part.content.length
                if (textChars >= AssistantRichTextCharsThreshold) return "assistant_rich"
            }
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
