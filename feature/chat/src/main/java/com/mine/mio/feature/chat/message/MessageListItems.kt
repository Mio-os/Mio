package com.mine.mio.feature.chat.message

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
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.FlowExecution
import com.mine.mio.feature.chat.message.parts.BubbleParts
import com.mine.mio.feature.chat.message.parts.LocalFinishingReplies
import com.mine.mio.feature.chat.message.parts.LocalFinishingReply
import com.mine.mio.feature.chat.message.parts.LocalMessagePhase
import com.mine.mio.feature.chat.message.parts.MessagePhase
import com.mine.mio.feature.chat.message.parts.resolveMessagePhase
import com.mine.mio.feature.chat.message.parts.richtext.BodyLoadMoreRow
import com.mine.mio.feature.chat.message.parts.richtext.LocalPreparedMarkdown
import com.mine.mio.feature.chat.message.parts.richtext.LocalPreparedMarkdownWindow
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
    versions: Map<String, List<String>>,
    generating: Boolean,
    config: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
    macroEvaluator: DisplayMacroEvaluator?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    onExpandEdit: ((String, String) -> Unit)? = null,
    // 完成折盒读位延后（仅作用末条）
    ttsController: TtsPlaybackController? = null,
    ttsState: TtsPlaybackState? = null,
    // 等待指示器：请求在途无 chunk 期间为真
    awaiting: Boolean = false,
    awaitingNode: String? = null,
    awaitingRetry: String? = null,
    // 取证槽位号（逐气泡坐标探针的来源标）
    probeSlot: Int = 0,
    flowRunsByMessage: Map<String, FlowExecution> = emptyMap(),
    readOnly: Boolean = false,
    newerCount: Int = 0,
    rows: List<MessageReadRow>,
    pages: RestoredBodyPages? = null,
    pageScope: CoroutineScope,
) {
    // 头像涌动：仅命中「正在流式/交接中的末尾助手消息」（流式回复经 withLive 叠加恒在数据链尾）
    val lastMessageId = messages.lastOrNull()?.id
    itemsIndexed(
        rows,
        key = { _, row -> row.key(messages) },
        contentType = { _, row ->
            val message = messages[row.index]
            row.slice?.section ?: if (message.role == ChatRole.User && message.source != MessageSource.USER) "trigger" else "message"
        },
    ) { rowIndex, row ->
        val index = row.index
        val message = messages[index]
        // 取证（随全局 ProbeGate）：条目首次进屏组合时刻（冷组合成本归属判据）
        if (ProbeGate.ON) remember(row.key(messages)) {
            val slice = row.slice
            ChatScrollProbe.ev("item首组合") { "idx=$index id=${message.id.takeLast(6)} part=${slice?.part} type=${slice?.section} range=${slice?.range}" }
            true
        }
        val flowRun = flowRunsByMessage[message.id]
        val isLast = rowIndex == rows.lastIndex
        val topStage = LocalTopStageAnchor.current
        val section = row.slice?.section
        val gap = if (section == null || section == ReadSlice.Tail) Dimens.spacingM else 0.dp
        val spacing = if (isLast || gap == 0.dp) Modifier else Modifier.padding(bottom = gap)
        val rowModifier = if (isLast) spacing.topStageMinHeight(topStage) else spacing
        if (row.history == null && pages != null && (section == ReadSlice.LoadBefore || section == ReadSlice.LoadAfter)) {
            val earlier = section == ReadSlice.LoadBefore
            BodyLoadMoreRow(
                if (earlier) pages.remainingBefore else pages.remainingAfter,
                autoPrefetch = !pages.loading, earlier = earlier,
                messageId = message.id,
            ) { pages.request(pageScope, earlier) }
            return@itemsIndexed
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
                    if (flowRun != null) BubbleParts(emptyList(), false, config, flowRun.replyId, flowRun = flowRun)
                    if (isLast) TailGeneratingIndicator(awaiting, awaitingNode, awaitingRetry)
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
            val prepared = LocalPreparedMarkdownWindow.current[message.id]?.takeIf { it.message.parts == message.parts }
            val finishing = message.id in LocalFinishingReplies.current
            val phase = resolveMessagePhase(message, isLast, generating, finishing)
            CompositionLocalProvider(
                LocalReadBodySlice provides row.slice,
                LocalHistoryBodyPages provides row.history,
                LocalPreparedMarkdown provides prepared,
                LocalMessagePhase provides phase,
                LocalFinishingReply provides (phase == MessagePhase.HandingOff),
                LocalStreamTailKey provides message.id.takeIf {
                    phase.isActive && isLast && section == null && message.role == ChatRole.Assistant
                },
            ) {
                MessageBubble(
                    message = message,
                    versions = versions[message.id],
                    modifier = Modifier
                        .traceBubbleBounds(probeSlot, message.id)
                        .topStageAnchorMeasure(topStage, message.id),
                    onRegenerate = onRegenerate,
                    onSwipeVersion = onSwipeVersion,
                    onDelete = onDelete,
                    onEdit = onEdit,
                    onExpandEdit = onExpandEdit,
                    config = config,
                    skin = skin,
                    macroEvaluator = macroEvaluator,
                    // 显示深度：从最新往回数，最新 = 0（ST script.js:1806）
                    depth = messages.size - 1 - index + newerCount,
                    surging = phase.isActive && config.avatarSurge &&
                        message.role == ChatRole.Assistant && message.id == lastMessageId,
                    // 流式/交接中的末条：由 MessagePhase 统一收口快捷栏、头像与正文节奏
                    streaming = phase == MessagePhase.Streaming || (generating && isLast),
                    // 读位延后折：只在「末条刚结束、用户还在读」的窗口里生效
                    // 朗读相位与开关（text 由气泡侧从 parts 提取——朗读面与复制面同源）
                    ttsPhase = ttsPhase,
                    flowRun = flowRun.takeIf { message.role == ChatRole.Assistant },
                    readOnly = readOnly,
                    onListen = remember(ttsController, message.id, ttsPhase != null) {
                        if (ttsPhase != null && ttsController != null) {
                            { text: String -> ttsController.toggle(message.id, text) }
                        } else {
                            null
                        }
                    },
                )
                if (flowRun != null && message.role == ChatRole.User) {
                    InlineNonBodyContent { BubbleParts(emptyList(), false, config, flowRun.replyId, flowRun = flowRun) }
                }
            }
            if (isLast) InlineNonBodyContent { TailGeneratingIndicator(awaiting, awaitingNode, awaitingRetry) }
        }
    }
    // 空列表没有宿主，仍可在正文区显示零高度等待提示。
    if (messages.isEmpty() && awaiting) {
        item(key = GeneratingIndicatorItemKey) {
            InlineNonBodyContent { TailGeneratingIndicator(true, awaitingNode, awaitingRetry) }
        }
    }
}

// 等待指示器 item 的稳定 key（与消息 id 不冲突）
private const val GeneratingIndicatorItemKey = "generating-indicator"
