package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.pipeline.PreparedMessage

// 活跃流式回合实时统计局部槽位（按 instanceKey 绑定在 MessageList 内）：
// 每 150ms 实时 stats/usage 刷新仅写入本 holder，且仅由 TurnFooterRowItem 内叶子节点 LiveTurnStatsSlot 读取，
// 彻底把高频统计跳动隔离在单行 Relayout Boundary 内，不触发 MessageListBody / TurnFooterRowItem 重组。
@Stable
internal class LiveTurnStatsHolder {
    private var activeTurnHeadId by mutableStateOf<String?>(null)
    private var activeStatsMessage by mutableStateOf<ChatMessage?>(null)
    // 非快照影子字段：避免 MessageList 在组合期读取 Snapshot MutableState 产生反向写订阅导致 2× 重组。
    private var committedTurnHeadId: String? = null
    private var committedStatsMessage: ChatMessage? = null

    fun seedInitialIfUnset(turnHeadMessageId: String?, statsMessage: ChatMessage?) {
        if (committedTurnHeadId == null && turnHeadMessageId != null) {
            committedTurnHeadId = turnHeadMessageId
            committedStatsMessage = statsMessage
            Snapshot.withoutReadObservation {
                activeTurnHeadId = turnHeadMessageId
                activeStatsMessage = statsMessage
            }
        }
    }

    fun hasPendingUpdate(turnHeadMessageId: String?, statsMessage: ChatMessage?): Boolean =
        committedTurnHeadId != turnHeadMessageId || committedStatsMessage != statsMessage

    fun commit(turnHeadMessageId: String?, statsMessage: ChatMessage?) {
        if (committedTurnHeadId != turnHeadMessageId) {
            committedTurnHeadId = turnHeadMessageId
            activeTurnHeadId = turnHeadMessageId
        }
        if (committedStatsMessage != statsMessage) {
            committedStatsMessage = statsMessage
            activeStatsMessage = statsMessage
        }
    }

    fun statsFor(turnHeadMessageId: String): ChatMessage? =
        if (activeTurnHeadId == turnHeadMessageId) activeStatsMessage else null
}

internal val LocalLiveTurnStats = staticCompositionLocalOf<LiveTurnStatsHolder?> { null }

internal data class ActiveTurnLiveStats(
    val turnHeadMessageId: String?,
    val statsMessage: ChatMessage?,
)

internal fun extractActiveTurnLiveStats(
    turnPresentations: List<TurnRowPresentation>,
    generating: Boolean,
    newerCount: Int,
    tokenStats: Boolean,
): ActiveTurnLiveStats {
    if (!generating || newerCount > 0 || !tokenStats) {
        return ActiveTurnLiveStats(null, null)
    }
    for (i in turnPresentations.indices.reversed()) {
        val pres = turnPresentations[i]
        if (!pres.turnActive) continue
        val statsMsg = pres.turnStatsMessage ?: continue
        if (statsMsg.usage != null || statsMsg.stats != null) {
            return ActiveTurnLiveStats(pres.turnHeadMessageId, statsMsg)
        }
    }
    return ActiveTurnLiveStats(null, null)
}

internal data class MessageListRenderSnapshot(
    val messages: List<ChatMessage>,
    val preparedMessages: Map<String, PreparedMessage>,
    val rows: List<ChatTimelineRow>,
)

// 主列表可见渲染快照复用缓存（按 instanceKey 绑定）：
// 当本帧拍平后的 rows 与上一帧完全等价（同一 List 引用），且变化的仅有纯过程助手消息的 Thinking/Tool/Hook 过程正文
// 或活跃回合实时 usage/stats 时，复用上一帧 (messages, preparedMessages, rows) 引用，
// 让 MessageListBody、LazyColumn 与兄弟气泡在漫长纯思考期保持严格 0 重组、0 重测；
// 凡已出现 AssistantBubble 的消息或非活跃帧一律刷新，绝不吞掉正文/异步 Markdown 解析更新。
internal class MessageListRenderSnapshotCache {
    private var lastSnapshot: MessageListRenderSnapshot? = null

    fun resolve(
        messages: List<ChatMessage>,
        preparedMessages: Map<String, PreparedMessage>,
        rows: List<ChatTimelineRow>,
        generating: Boolean,
        newerCount: Int,
    ): MessageListRenderSnapshot {
        val prev = lastSnapshot
        if (
            prev != null &&
            rows === prev.rows &&
            generating &&
            newerCount == 0 &&
            messages.size == prev.messages.size &&
            canReuseSnapshotForActiveProcessDelta(prev, messages, preparedMessages, rows)
        ) {
            return prev
        }
        val next = MessageListRenderSnapshot(messages, preparedMessages, rows)
        lastSnapshot = next
        return next
    }
}

private fun canReuseSnapshotForActiveProcessDelta(
    prev: MessageListRenderSnapshot,
    messages: List<ChatMessage>,
    preparedMessages: Map<String, PreparedMessage>,
    rows: List<ChatTimelineRow>,
): Boolean {
    var contentRowMsgIds: HashSet<String>? = null
    for (i in messages.indices) {
        val cur = messages[i]
        val old = prev.messages[i]
        if (cur === old && samePreparedContent(preparedMessages[cur.id], prev.preparedMessages[cur.id])) continue
        if (cur.id != old.id || cur.role != ChatRole.Assistant || old.role != ChatRole.Assistant) return false
        if (isSummaryMessage(cur) || isSummaryMessage(old)) return false
        if (
            cur.createdAt != old.createdAt ||
            cur.modelId != old.modelId ||
            cur.source != old.source ||
            cur.receiptPlacement != old.receiptPlacement
        ) {
            return false
        }
        val contentRows = contentRowMsgIds ?: HashSet<String>().also { set ->
            for (row in rows) {
                if (row is ChatTimelineRow.AssistantBubble || row is ChatTimelineRow.SummaryCard) {
                    set.add(row.messageId)
                }
            }
            contentRowMsgIds = set
        }
        if (cur.id in contentRows) return false
        if (!nonProcessPartsEqual(old.parts, cur.parts)) return false
    }
    return true
}

private fun nonProcessPartsEqual(a: List<ChatMessagePart>, b: List<ChatMessagePart>): Boolean {
    var i = 0
    var j = 0
    while (true) {
        while (i < a.size && isProcessOnlyPart(a[i])) i++
        while (j < b.size && isProcessOnlyPart(b[j])) j++
        if (i >= a.size && j >= b.size) return true
        if (i >= a.size || j >= b.size) return false
        if (a[i] != b[j]) return false
        i++
        j++
    }
}

private fun samePreparedContent(a: PreparedMessage?, b: PreparedMessage?): Boolean {
    if (a === b) return true
    if (a == null || b == null) return false
    return a.markdownEnabled == b.markdownEnabled &&
        a.parts == b.parts &&
        a.artifacts == b.artifacts
}

private fun isProcessOnlyPart(part: ChatMessagePart): Boolean =
    part is ChatMessagePart.Thinking || part is ChatMessagePart.Tool || part is ChatMessagePart.Hook
