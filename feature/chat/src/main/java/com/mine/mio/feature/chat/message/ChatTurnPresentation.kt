package com.mine.mio.feature.chat.message

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.feature.chat.message.parts.AssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.TurnTimelineSource
import com.mine.mio.feature.chat.message.parts.extractTurnProcessTimeline
import com.mine.mio.feature.chat.message.parts.hasVisibleAssistantBody
import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.pipeline.groupMessageParts
import java.util.Locale

// 气泡组合定位：单条气泡 / 组合首条 / 组合中间方块（四边 4dp）/ 组合末条。
internal enum class BubbleGroupPosition { Solo, First, Middle, Last }

// 本条与下一可见条之间的垂直留白级别：跨回合常规 12dp / 组合气泡 2dp / 纯过程头接续正文 8dp。
internal enum class NextRowSpacing { TurnGap, FusedBubbleGap, HeaderToBodyGap }

// 对齐桌面端定向准直角（用户右上角 6dp、助手左上角 6dp），并与 Mio CardGroup 20dp/4dp 组合式气泡统一。
internal val BubbleTailCorner = 6.dp

internal fun chatBubbleShape(
    isUser: Boolean,
    position: BubbleGroupPosition,
    outerCorner: Dp = Dimens.cardGroupCorner,
    innerCorner: Dp = Dimens.cardGroupInnerCorner,
    tailCorner: Dp = BubbleTailCorner,
    @Suppress("UNUSED_PARAMETER") cornerCurve: CornerCurve = CornerCurve.Circular,
): CornerBasedShape {
    // 聊天气泡始终走硬件 SkRRect 快路径（RoundedCornerShape），避免滚屏时 Path 轮廓打废 RenderNode 裁剪与阴影加速。
    fun build(topStart: Dp, topEnd: Dp, bottomEnd: Dp, bottomStart: Dp): CornerBasedShape =
        RoundedCornerShape(
            topStart = topStart,
            topEnd = topEnd,
            bottomEnd = bottomEnd,
            bottomStart = bottomStart,
        )
    return when (position) {
        BubbleGroupPosition.Solo -> if (isUser) {
            build(topStart = outerCorner, topEnd = tailCorner, bottomEnd = outerCorner, bottomStart = outerCorner)
        } else {
            build(topStart = tailCorner, topEnd = outerCorner, bottomEnd = outerCorner, bottomStart = outerCorner)
        }
        BubbleGroupPosition.First -> if (isUser) {
            build(topStart = outerCorner, topEnd = tailCorner, bottomEnd = innerCorner, bottomStart = innerCorner)
        } else {
            build(topStart = tailCorner, topEnd = outerCorner, bottomEnd = innerCorner, bottomStart = innerCorner)
        }
        BubbleGroupPosition.Middle -> build(innerCorner, innerCorner, innerCorner, innerCorner)
        BubbleGroupPosition.Last -> build(
            topStart = innerCorner,
            topEnd = innerCorner,
            bottomEnd = outerCorner,
            bottomStart = outerCorner,
        )
    }
}

@Immutable
internal data class TurnRowPresentation(
    val showHeader: Boolean = true,
    val bubblePosition: BubbleGroupPosition = BubbleGroupPosition.Solo,
    val nextSpacing: NextRowSpacing = NextRowSpacing.TurnGap,
    val suppressStandaloneEventCard: Boolean = false,
    val isSummaryMessage: Boolean = false,
    val turnHeadMessageId: String? = null,
    val turnEndIndex: Int = -1,
    val turnTimeline: AssistantProcessTimeline = AssistantProcessTimeline.Empty,
    val turnSurging: Boolean = false,
    val turnActive: Boolean = false,
    val showBottomActions: Boolean = true,
    val showDeliverables: Boolean = true,
    val turnCopyableText: String? = null,
    val turnDeliverables: List<ChatMessagePart.Deliverable> = emptyList(),
    val turnStatsMessage: ChatMessage? = null,
    val hasVisibleBody: Boolean = true,
    val renderRow: Boolean = true,
)

@Immutable
internal data class TurnSheetState(
    val turnHeadMessageId: String,
    val timeline: AssistantProcessTimeline,
    val isLiveStreaming: Boolean,
)

internal fun normalizedMessageSource(message: ChatMessage): String =
    message.source.trim().lowercase(Locale.ROOT).ifEmpty { MessageSource.USER }

internal fun isEventTriggerMessage(message: ChatMessage): Boolean =
    message.role == ChatRole.User && normalizedMessageSource(message) != MessageSource.USER

internal fun isIntraTurnEventMessage(message: ChatMessage): Boolean {
    if (message.role != ChatRole.User) return false
    return when (normalizedMessageSource(message)) {
        MessageSource.GOAL -> true
        MessageSource.SUBAGENT, MessageSource.JOB -> message.receiptPlacement == ReceiptPlacement.SAME_RUN
        else -> false
    }
}

internal fun isSummaryMessage(message: ChatMessage): Boolean =
    message.parts.any { it is ChatMessagePart.Summary }

private sealed interface OpenTurnEntry {
    data class Assistant(
        val index: Int,
        val message: ChatMessage,
        val renderParts: List<ChatMessagePart>,
        val blocks: List<MessagePartBlock>,
        val hasVisibleBody: Boolean,
        val hasProcess: Boolean,
        val isActive: Boolean,
    ) : OpenTurnEntry

    data class IntraTurnEvent(
        val index: Int,
        val message: ChatMessage,
    ) : OpenTurnEntry
}

private class OpenAssistantTurn(val identity: String) {
    val entries = mutableListOf<OpenTurnEntry>()
}

private fun effectiveModelIdentity(message: ChatMessage, config: MessageDisplayConfig): String =
    config.modelIndex[message.modelId]?.wireId?.takeIf(String::isNotBlank)
        ?: message.modelId?.takeIf(String::isNotBlank)
        ?: config.modelWireName.ifBlank { config.modelName }

private fun hasOnlyTrailingEmptyAssistants(messages: List<ChatMessage>, afterIndex: Int): Boolean {
    if (afterIndex >= messages.lastIndex) return true
    for (i in (afterIndex + 1)..messages.lastIndex) {
        val m = messages[i]
        if (m.role != ChatRole.Assistant || isSummaryMessage(m) || m.parts.any { it !is ChatMessagePart.NativeState }) return false
    }
    return true
}

// O(N) 纯函数计算可见消息切片的回合（Turn）呈现计划：
// - 一回合仅首条可见助手项显示唯一头像行，并在顶栏右侧挂整回合聚合「流程」胶囊；
// - 真实用户发言与盘中 Steer 插话（role=User && source=user）、SCHEDULE/EXTERNAL/MEMORY/NEW_RUN、Summary 及 Model 模式换模型均开启新回合；
// - GOAL 与 SAME_RUN 回执折入当前已开回合的「流程」底抽屉，消除气泡间散落卡片；
// - 同回合多条助手正文气泡自动采用 Mio CardGroup 20dp/4dp/2dp 组合融合形态，每条用户消息独立呈 PC 定向准直角气泡。
internal fun computeTurnPresentations(
    messages: List<ChatMessage>,
    preparedMessages: Map<String, PreparedMessage> = emptyMap(),
    generating: Boolean = false,
    newerCount: Int = 0,
    config: MessageDisplayConfig = MessageDisplayConfig(),
): List<TurnRowPresentation> {
    if (messages.isEmpty()) return emptyList()
    val out = Array(messages.size) { idx -> TurnRowPresentation(turnEndIndex = idx) }
    var openAssistantTurn: OpenAssistantTurn? = null

    fun flushAssistantTurn() {
        val turn = openAssistantTurn ?: return
        openAssistantTurn = null
        val assistantEntries = turn.entries.filterIsInstance<OpenTurnEntry.Assistant>()
        if (assistantEntries.isEmpty()) {
            // 兜底：无可见助手承载时，事件退回独立触发卡（零信息丢失）
            turn.entries.filterIsInstance<OpenTurnEntry.IntraTurnEvent>().forEach { ev ->
                out[ev.index] = TurnRowPresentation(
                    showHeader = false,
                    suppressStandaloneEventCard = false,
                    turnEndIndex = ev.index,
                    renderRow = true,
                )
            }
            return
        }

        val headEntry = assistantEntries.first()
        val turnEndIndex = turn.entries.maxOf { entry ->
            when (entry) {
                is OpenTurnEntry.Assistant -> entry.index
                is OpenTurnEntry.IntraTurnEvent -> entry.index
            }
        }
        val sources = turn.entries.map { entry ->
            when (entry) {
                is OpenTurnEntry.Assistant -> TurnTimelineSource.Assistant(entry.message.id, entry.blocks)
                is OpenTurnEntry.IntraTurnEvent -> TurnTimelineSource.IntraTurnEvent(entry.message)
            }
        }
        val turnActive = generating && newerCount == 0 && (
            assistantEntries.any { it.isActive } || hasOnlyTrailingEmptyAssistants(messages, turnEndIndex)
        )
        val turnTimeline = extractTurnProcessTimeline(sources, isTurnActive = turnActive)
        val turnSurging = config.avatarSurge && turnActive
        val bodyEntries = assistantEntries.filter { it.hasVisibleBody }
        val allDeliverables = assistantEntries.flatMap { entry ->
            entry.renderParts.filterIsInstance<ChatMessagePart.Deliverable>()
        }
        val combinedCopy = if (bodyEntries.size > 1) {
            bodyEntries.mapNotNull { it.message.parts.copyableText().takeIf(String::isNotBlank) }
                .joinToString("\n\n")
                .takeIf(String::isNotBlank)
        } else {
            null
        }
        val tailEntry = bodyEntries.lastOrNull() ?: headEntry
        val aggregatedStatsMsg = aggregateTurnStatsMessage(assistantEntries.map { it.message }, tailEntry.message)

        // 1. 回合内折入事件：不渲染独立触发卡（内容已归档至本回合 ProcessExecutionSheet）。
        turn.entries.filterIsInstance<OpenTurnEntry.IntraTurnEvent>().forEach { ev ->
            out[ev.index] = TurnRowPresentation(
                showHeader = false,
                suppressStandaloneEventCard = true,
                turnHeadMessageId = headEntry.message.id,
                turnEndIndex = turnEndIndex,
                showBottomActions = false,
                showDeliverables = false,
                hasVisibleBody = false,
                renderRow = false,
            )
        }

        // 2. 纯过程助手消息：仅回合头保留顶栏（左头像 + 右流程胶囊，零空气泡壳）；非头纯过程续跑归 0px。
        assistantEntries.filter { !it.hasVisibleBody }.forEach { entry ->
            val isHead = entry.index == headEntry.index
            val isActionTail = entry.index == tailEntry.index
            out[entry.index] = TurnRowPresentation(
                showHeader = isHead,
                bubblePosition = BubbleGroupPosition.Solo,
                nextSpacing = if (isHead && bodyEntries.isNotEmpty()) {
                    NextRowSpacing.HeaderToBodyGap
                } else {
                    NextRowSpacing.TurnGap
                },
                turnHeadMessageId = headEntry.message.id,
                turnEndIndex = turnEndIndex,
                turnTimeline = if (isHead) turnTimeline else AssistantProcessTimeline.Empty,
                turnSurging = isHead && turnSurging,
                turnActive = turnActive,
                showBottomActions = isActionTail,
                showDeliverables = isActionTail && allDeliverables.isNotEmpty(),
                turnDeliverables = if (isActionTail) allDeliverables else emptyList(),
                turnStatsMessage = if (isActionTail) aggregatedStatsMsg else null,
                hasVisibleBody = false,
                renderRow = isHead,
            )
        }

        // 3. 含可见正文/卡片的助手消息：应用 Mio CardGroup 20dp/4dp/2dp 组合融合，动作与统计收口在尾气泡下方。
        bodyEntries.forEachIndexed { pos, entry ->
            val isHead = entry.index == headEntry.index
            val isLastBody = pos == bodyEntries.lastIndex
            out[entry.index] = TurnRowPresentation(
                showHeader = isHead,
                bubblePosition = groupPositionOf(pos, bodyEntries.size),
                nextSpacing = if (isLastBody) NextRowSpacing.TurnGap else NextRowSpacing.FusedBubbleGap,
                turnHeadMessageId = headEntry.message.id,
                turnEndIndex = turnEndIndex,
                turnTimeline = if (isHead) turnTimeline else AssistantProcessTimeline.Empty,
                turnSurging = isHead && turnSurging,
                turnActive = turnActive,
                showBottomActions = isLastBody,
                showDeliverables = isLastBody && allDeliverables.isNotEmpty(),
                turnCopyableText = if (isLastBody) combinedCopy else null,
                turnDeliverables = if (isLastBody) allDeliverables else emptyList(),
                turnStatsMessage = if (isLastBody) aggregatedStatsMsg else null,
                hasVisibleBody = true,
                renderRow = true,
            )
        }
    }

    messages.forEachIndexed { index, message ->
        if (isSummaryMessage(message)) {
            flushAssistantTurn()
            out[index] = TurnRowPresentation(
                showHeader = false,
                bubblePosition = BubbleGroupPosition.Solo,
                nextSpacing = NextRowSpacing.TurnGap,
                isSummaryMessage = true,
                turnHeadMessageId = message.id,
                turnEndIndex = index,
                showBottomActions = true,
                showDeliverables = false,
                hasVisibleBody = true,
                renderRow = true,
            )
            return@forEachIndexed
        }

        if (message.role == ChatRole.User) {
            if (!isEventTriggerMessage(message)) {
                // 真实用户消息或盘中 Steer 插话：必封旧助手回合，开启新回合界线；每条用户消息独立呈 PC 定向准直角气泡与操作栏。
                flushAssistantTurn()
                if (message.parts.none { it !is ChatMessagePart.NativeState }) {
                    out[index] = TurnRowPresentation(
                        showHeader = false,
                        turnEndIndex = index,
                        showBottomActions = false,
                        hasVisibleBody = false,
                        renderRow = false,
                    )
                } else {
                    out[index] = TurnRowPresentation(
                        showHeader = config.userAvatar,
                        bubblePosition = BubbleGroupPosition.Solo,
                        nextSpacing = NextRowSpacing.TurnGap,
                        turnHeadMessageId = message.id,
                        turnEndIndex = index,
                        showBottomActions = true,
                        showDeliverables = false,
                        hasVisibleBody = true,
                        renderRow = true,
                    )
                }
            } else if (isIntraTurnEventMessage(message) && openAssistantTurn != null) {
                // 回合内 GOAL / SAME_RUN 续跑事件：折入当前已开回合，零散装中间卡片。
                openAssistantTurn!!.entries.add(OpenTurnEntry.IntraTurnEvent(index, message))
            } else {
                // SCHEDULE / EXTERNAL / MEMORY / NEW_RUN 或分页顶孤立事件：独立事件触发卡并开启新回合。
                flushAssistantTurn()
                out[index] = TurnRowPresentation(
                    showHeader = false,
                    suppressStandaloneEventCard = false,
                    turnEndIndex = index,
                    showBottomActions = false,
                    hasVisibleBody = true,
                    renderRow = true,
                )
            }
            return@forEachIndexed
        }

        // 助手消息（非 Summary）
        val prepared = preparedMessages[message.id]
            ?.takeIf { it.matchesDisplay(message, config.markdownEnabled) }
        val renderParts = prepared?.parts ?: message.parts
        val blocks = prepared?.blocks ?: renderParts.groupMessageParts()
        val hasBody = hasVisibleAssistantBody(renderParts)
        val hasProcess = blocks.any { it is MessagePartBlock.ThinkingBlock }
        val hasDeliverables = renderParts.any { it is ChatMessagePart.Deliverable }
        val isActive = generating && newerCount == 0 && index == messages.lastIndex
        val canRender = message.parts.isNotEmpty() && (hasBody || hasProcess || hasDeliverables)
        if (!canRender) {
            out[index] = TurnRowPresentation(
                showHeader = false,
                turnEndIndex = index,
                showBottomActions = false,
                showDeliverables = false,
                hasVisibleBody = false,
                renderRow = false,
            )
            return@forEachIndexed
        }

        val identity = if (config.assistantHeader == AssistantHeaderDisplay.Model) {
            effectiveModelIdentity(message, config)
        } else {
            "assistant"
        }
        val currentTurn = openAssistantTurn
        if (currentTurn != null && currentTurn.identity != identity) {
            flushAssistantTurn()
        }
        val targetTurn = openAssistantTurn ?: OpenAssistantTurn(identity).also { openAssistantTurn = it }
        targetTurn.entries.add(
            OpenTurnEntry.Assistant(
                index = index,
                message = message,
                renderParts = renderParts,
                blocks = blocks,
                hasVisibleBody = hasBody,
                hasProcess = hasProcess,
                isActive = isActive,
            ),
        )
    }

    flushAssistantTurn()
    return out.toList()
}

// 底抽屉单源解析：仅截取目标消息所属硬边界切片计算单回合时间线，避免流式每帧 O(N) 重扫全部历史会话。
internal fun resolveTurnSheetState(
    messages: List<ChatMessage>,
    preparedMessages: Map<String, PreparedMessage> = emptyMap(),
    targetMessageId: String,
    generating: Boolean = false,
    newerCount: Int = 0,
    config: MessageDisplayConfig = MessageDisplayConfig(),
): TurnSheetState? {
    val idx = messages.indexOfFirst { it.id == targetMessageId }
    if (idx < 0) return null
    var start = idx
    while (start > 0 && !isHardTurnBoundary(messages[start - 1])) {
        start--
    }
    var end = idx
    while (end < messages.lastIndex && !isHardTurnBoundary(messages[end + 1])) {
        end++
    }
    val slice = messages.subList(start, end + 1)
    val sliceTouchesTail = end == messages.lastIndex
    val presentations = computeTurnPresentations(
        messages = slice,
        preparedMessages = preparedMessages,
        generating = generating && sliceTouchesTail,
        newerCount = if (sliceTouchesTail) newerCount else 1,
        config = config,
    )
    val localIdx = idx - start
    val targetPres = presentations[localIdx]
    val headId = targetPres.turnHeadMessageId ?: targetMessageId
    val headLocalIdx = slice.indexOfFirst { it.id == headId }.takeIf { it >= 0 } ?: localIdx
    val headPres = presentations[headLocalIdx]
    return TurnSheetState(
        turnHeadMessageId = headId,
        timeline = headPres.turnTimeline,
        isLiveStreaming = headPres.turnActive,
    )
}

private fun isHardTurnBoundary(message: ChatMessage): Boolean {
    if (isSummaryMessage(message)) return true
    if (message.role == ChatRole.User) return !isIntraTurnEventMessage(message)
    return false
}

// 流式前缀缓存：以最后一个硬回合边界为界拆分已定稿历史前缀与末尾活跃回合；
// 60Hz 流式增量期间历史前缀仅做引用比对（零历史 Turn 时间线重算与分配），输出与全量计算严格等价。
internal class TurnPresentationCache {
    private var cachedPrefixMessages: List<ChatMessage> = emptyList()
    private var cachedPrefixPrepared: List<PreparedMessage?> = emptyList()
    private var cachedConfigKey: Any? = null
    private var cachedPrefixResult: List<TurnRowPresentation> = emptyList()

    fun resolve(
        messages: List<ChatMessage>,
        preparedMessages: Map<String, PreparedMessage>,
        generating: Boolean,
        newerCount: Int,
        config: MessageDisplayConfig,
    ): List<TurnRowPresentation> {
        if (messages.isEmpty()) return emptyList()
        var lastHard = messages.lastIndex
        while (lastHard >= 0 && !isHardTurnBoundary(messages[lastHard])) {
            lastHard--
        }
        val tailStart = lastHard + 1
        if (tailStart <= 0) {
            return computeTurnPresentations(messages, preparedMessages, generating, newerCount, config)
        }
        val configKey = listOf(
            config.assistantHeader,
            config.userAvatar,
            config.avatarSurge,
            config.modelName,
            config.modelWireName,
            config.modelIndex,
            config.markdownEnabled,
        )
        val prefixHit = cachedConfigKey == configKey &&
            cachedPrefixMessages.size == tailStart &&
            run {
                var same = true
                for (i in 0 until tailStart) {
                    val m = messages[i]
                    if (m !== cachedPrefixMessages[i] || preparedMessages[m.id] !== cachedPrefixPrepared[i]) {
                        same = false
                        break
                    }
                }
                same
            }
        if (!prefixHit) {
            val prefixMsgs = messages.subList(0, tailStart).toList()
            val prefixPrep = List(tailStart) { i -> preparedMessages[prefixMsgs[i].id] }
            cachedPrefixResult = computeTurnPresentations(
                messages = prefixMsgs,
                preparedMessages = preparedMessages,
                generating = false,
                newerCount = 1,
                config = config,
            )
            cachedPrefixMessages = prefixMsgs
            cachedPrefixPrepared = prefixPrep
            cachedConfigKey = configKey
        }
        if (tailStart >= messages.size) return cachedPrefixResult
        val tailRaw = computeTurnPresentations(
            messages = messages.subList(tailStart, messages.size),
            preparedMessages = preparedMessages,
            generating = generating,
            newerCount = newerCount,
            config = config,
        )
        val out = ArrayList<TurnRowPresentation>(messages.size)
        out.addAll(cachedPrefixResult)
        for (item in tailRaw) {
            out.add(if (item.turnEndIndex >= 0) item.copy(turnEndIndex = item.turnEndIndex + tailStart) else item)
        }
        return out
    }
}

// 判断末尾生成中的回合是否已在顶栏右侧展示「正在运行中」的流程胶囊（用以互斥卸载尾行重复转圈；
// 仅在 hasRunningStep == true 时抑制，工具结束后等下一轮模型首字时仍保留尾行转圈防假死；
// 末尾若尾随尚未落 chunk 的空助手占位消息，回溯到当前活跃回合再查回合头，避免同帧双活进度）。
internal fun hasActiveTurnHeaderProcess(
    presentations: List<TurnRowPresentation>,
    messages: List<ChatMessage>,
    generating: Boolean,
    newerCount: Int,
): Boolean {
    if (!generating || newerCount > 0 || messages.isEmpty() || presentations.size != messages.size) return false
    var idx = messages.lastIndex
    while (idx >= 0) {
        val m = messages[idx]
        if (m.role == ChatRole.Assistant && !isSummaryMessage(m) && m.parts.none { it !is ChatMessagePart.NativeState }) {
            idx--
        } else {
            break
        }
    }
    if (idx < 0) return false
    val lastPres = presentations[idx]
    val headId = lastPres.turnHeadMessageId ?: return false
    val headIdx = messages.indexOfFirst { it.id == headId }
    if (headIdx < 0) return false
    val headPres = presentations[headIdx]
    return headPres.renderRow && headPres.showHeader && headPres.turnTimeline.hasRunningStep
}

private fun groupPositionOf(index: Int, size: Int): BubbleGroupPosition = when {
    size <= 1 -> BubbleGroupPosition.Solo
    index == 0 -> BubbleGroupPosition.First
    index == size - 1 -> BubbleGroupPosition.Last
    else -> BubbleGroupPosition.Middle
}

private fun aggregateTurnStatsMessage(
    turnMessages: List<ChatMessage>,
    tailMessage: ChatMessage,
): ChatMessage? {
    val withStats = turnMessages.filter { it.usage != null || it.stats != null }
    if (withStats.isEmpty()) return null
    if (withStats.size == 1) return withStats.single()
    var promptTokens = 0
    var cachedTokens = 0
    var completionTokens = 0
    var hasUsage = false
    var requestCount = 0
    var modelTimeMs = 0L
    var toolTimeMs = 0L
    var ttftSumMs = 0L
    var ttftCount = 0
    var interrupted = false
    var hasStats = false
    for (msg in withStats) {
        msg.usage?.let { u ->
            hasUsage = true
            promptTokens += u.promptTokens
            cachedTokens += u.cachedTokens
            completionTokens += u.completionTokens
        }
        msg.stats?.let { st ->
            hasStats = true
            requestCount += st.requestCount
            modelTimeMs += st.modelTimeMs
            toolTimeMs += st.toolTimeMs
            ttftSumMs += st.ttftSumMs
            ttftCount += st.ttftCount
            if (st.interrupted) interrupted = true
        }
    }
    return tailMessage.copy(
        usage = if (hasUsage) TokenUsage(promptTokens, cachedTokens, completionTokens) else null,
        stats = if (hasStats) GenerationStats(requestCount, modelTimeMs, toolTimeMs, ttftSumMs, ttftCount, interrupted) else null,
    )
}
