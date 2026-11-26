package com.mine.mio.feature.chat.message.run

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.FlowExecution
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.feature.chat.message.document.PartKeyMapper

/**
 * 纯函数投影：将扁平 [ChatMessage] 时间线按真实 [ChatMessage.runId] 与消息角色归并为外层 [ConversationItem]。
 *
 * 归并规则：
 * 1. 上下文压缩摘要（单 Summary part）独立为 [ConversationItem.SummaryDivider]；
 * 2. 手动用户消息（role == User && source == USER && runId == null）独立为 [ConversationItem.UserTurn]；
 * 3. 拥有相同非空 [ChatMessage.runId] 的连续消息群（触发锚 + 助手段 + 轮内插话/同轮回执 + 续段）归入唯一 [ConversationItem.AgentRun]；
 * 4. 历史无 runId 兜底：非 USER 触发行紧邻其直接助手回复时合并为同一 Run，其余单条助手独立成 Run，绝不跨轮盲并。
 */
internal fun projectConversationItems(
    messages: List<ChatMessage>,
    versions: Map<String, List<String>> = emptyMap(),
    liveMessageId: String? = null,
    activeRunId: String? = null,
    flowsByMessage: Map<String, FlowExecution> = emptyMap(),
): List<ConversationItem> {
    if (messages.isEmpty()) return emptyList()
    val result = ArrayList<ConversationItem>(messages.size)
    var i = 0
    while (i < messages.size) {
        val current = messages[i]
        val summaryPart = current.singleSummaryPart()
        if (summaryPart != null) {
            result += ConversationItem.SummaryDivider("summary:${current.id}", current, summaryPart)
            i++
            continue
        }
        if (current.isManualUserTurn()) {
            result += ConversationItem.UserTurn(
                itemKey = "user:${current.id}",
                message = current,
                versions = versions[current.id],
            )
            i++
            continue
        }
        val groupRunId = current.effectiveRunId(liveMessageId, activeRunId)
        val group = mutableListOf(current)
        var j = i + 1
        if (groupRunId != null) {
            while (j < messages.size) {
                val next = messages[j]
                if (next.singleSummaryPart() != null || next.isManualUserTurn()) break
                val nextRunId = next.effectiveRunId(liveMessageId, activeRunId)
                if (nextRunId == groupRunId) {
                    group += next
                    j++
                } else {
                    break
                }
            }
        } else if (current.role == ChatRole.User && current.source != MessageSource.USER) {
            // 历史无 runId 兼容：非用户触发行紧跟其无 runId 的直接助手回复时并为一泡
            val next = messages.getOrNull(j)
            if (next != null && next.role == ChatRole.Assistant &&
                next.singleSummaryPart() == null &&
                next.effectiveRunId(liveMessageId, activeRunId) == null
            ) {
                group += next
                j++
            }
            // 同轮回执续接（无 runId 旧数据）
            while (j < messages.size) {
                val mid = messages[j]
                if (mid.role == ChatRole.User && mid.receiptPlacement == ReceiptPlacement.SAME_RUN &&
                    mid.effectiveRunId(liveMessageId, activeRunId) == null
                ) {
                    group += mid
                    j++
                    val cont = messages.getOrNull(j)
                    if (cont != null && cont.role == ChatRole.Assistant &&
                        cont.singleSummaryPart() == null &&
                        cont.effectiveRunId(liveMessageId, activeRunId) == null
                    ) {
                        group += cont
                        j++
                    }
                } else {
                    break
                }
            }
        }
        buildAgentRun(group, groupRunId, versions, liveMessageId, flowsByMessage)?.let { result += it }
        i = j
    }
    return result
}

internal fun ChatMessage.hasRenderableContent(): Boolean = parts.any { part ->
    when (part) {
        is ChatMessagePart.Text -> part.content.isNotBlank()
        else -> true
    }
}

private fun ChatMessage.singleSummaryPart(): ChatMessagePart.Summary? =
    if (role == ChatRole.Assistant && parts.size == 1) parts[0] as? ChatMessagePart.Summary else null

private fun ChatMessage.isManualUserTurn(): Boolean =
    role == ChatRole.User && source == MessageSource.USER && runId == null && receiptPlacement == null

private fun ChatMessage.effectiveRunId(liveMessageId: String?, activeRunId: String?): String? =
    runId?.takeIf(String::isNotBlank)
        ?: activeRunId?.takeIf { it.isNotBlank() && id == liveMessageId }

private fun buildAgentRun(
    group: List<ChatMessage>,
    explicitRunId: String?,
    versions: Map<String, List<String>>,
    liveMessageId: String?,
    flowsByMessage: Map<String, FlowExecution>,
): ConversationItem.AgentRun? {
    val first = group.first()
    val trigger = first.takeIf { it.role == ChatRole.User && it.source != MessageSource.USER }
    val bodyMessages = if (trigger != null) group.drop(1) else group
    val segments = bodyMessages.mapNotNull { msg ->
        if (msg.role == ChatRole.Assistant) {
            if (!msg.hasRenderableContent()) return@mapNotNull null
            val mapped = PartKeyMapper.map(msg.parts)
            RunSegment.AssistantSegment(
                message = msg,
                partKeys = mapped.map { it.first },
                isLive = msg.id == liveMessageId,
            )
        } else {
            RunSegment.MidRunInput(msg)
        }
    }
    val flow = group.firstNotNullOfOrNull { flowsByMessage[it.id] }
    // 尚未收到任何可渲染内容（无触发行、无流程态、无非空思考/工具/正文/媒体）时不生成空占位气泡
    if (trigger == null && flow == null && segments.isEmpty()) return null
    val primaryAssistant = segments.lastOrNull { it is RunSegment.AssistantSegment }?.message
    val stableId = explicitRunId ?: primaryAssistant?.id ?: first.id
    val isLive = group.any { it.id == liveMessageId }
    val versionList = primaryAssistant?.let { versions[it.id] }
    return ConversationItem.AgentRun(
        itemKey = "run:$stableId",
        runId = stableId,
        triggerMessage = trigger,
        segments = segments,
        primaryAssistant = primaryAssistant,
        allMessages = group,
        versions = versionList,
        isLive = isLive,
        summary = computeRunSummary(segments, trigger, isLive),
        flowExecution = flow,
    )
}

internal fun computeRunSummary(
    segments: List<RunSegment>,
    trigger: ChatMessage?,
    isLive: Boolean,
): RunSummary {
    var toolCount = 0
    var deliverableCount = 0
    var runningTool: String? = null
    var thinkingActive = false
    var firstThinkStart = 0L
    var lastThinkEnd = 0L
    var interrupted = false
    var preview = ""

    for (seg in segments) {
        if (seg !is RunSegment.AssistantSegment) continue
        if (seg.message.stats?.interrupted == true) interrupted = true
        for (part in seg.message.parts) {
            when (part) {
                is ChatMessagePart.Tool -> {
                    toolCount++
                    if (part.running) runningTool = part.name
                }
                is ChatMessagePart.Thinking -> {
                    if (part.finishedAt == null) thinkingActive = true
                    if (part.createdAt > 0L && (firstThinkStart == 0L || part.createdAt < firstThinkStart)) {
                        firstThinkStart = part.createdAt
                    }
                    val end = part.finishedAt ?: part.createdAt
                    if (end > lastThinkEnd) lastThinkEnd = end
                }
                is ChatMessagePart.Deliverable -> deliverableCount++
                is ChatMessagePart.Text -> {
                    if (preview.isEmpty() && part.content.isNotBlank()) {
                        preview = extractFirstPreviewLine(part.content)
                    }
                }
                else -> Unit
            }
        }
    }
    if (preview.isEmpty() && trigger != null) {
        val triggerText = trigger.parts.filterIsInstance<ChatMessagePart.Text>()
            .joinToString(" ") { it.content }
        if (triggerText.isNotBlank()) preview = extractFirstPreviewLine(triggerText)
    }
    val seconds = if (firstThinkStart > 0L && lastThinkEnd >= firstThinkStart) {
        ((lastThinkEnd - firstThinkStart) / 1000f).coerceAtLeast(0f)
    } else {
        0f
    }
    return RunSummary(
        toolCount = toolCount,
        thinkingSeconds = seconds,
        deliverableCount = deliverableCount,
        runningToolName = runningTool,
        isThinking = thinkingActive,
        isRunning = isLive || runningTool != null || thinkingActive,
        isInterrupted = interrupted,
        previewLine = preview,
    )
}

private fun extractFirstPreviewLine(raw: String): String {
    val line = raw.lineSequence()
        .map { it.trim().trimStart('#', '>', '-', '*', '`').trim() }
        .firstOrNull { it.isNotEmpty() }
        .orEmpty()
    return if (line.length <= 80) line else line.take(80) + "…"
}
