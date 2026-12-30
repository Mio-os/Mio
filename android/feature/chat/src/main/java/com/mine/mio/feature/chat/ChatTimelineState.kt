package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage

internal data class PendingSend(
    val requestId: String,
    val userMessage: ChatMessage,
    val assistantId: String,
    val modelId: String?,
    val createdAt: Long,
    val rollbackVersions: Map<String, List<String>>? = null,
)

internal data class PendingRegenerate(
    val replyId: String,
    val replacedId: String?,
    val slotId: String? = null,
    val assistantId: String,
    val modelId: String?,
    val createdAt: Long,
    val targetId: String? = replacedId,
    val truncateInclusive: Boolean = replacedId != null,
    val rollbackMessages: List<ChatMessage>? = null,
    val rollbackVersions: Map<String, List<String>>? = null,
    val rollbackNewerCount: Int = 0,
)

internal data class ObservedTurn(
    val running: Boolean = false,
    val replyId: String? = null,
    val runId: String? = null,
    val phase: AgentLiveView.Phase? = null,
    val flowNode: String? = null,
    val activityLabel: String? = null,
    val retry: AgentRetry? = null,
)

internal class ActiveReply(
    val replyId: String,
    val replacedId: String? = null,
    var slotId: String? = null,
    val assistantId: String = "",
    var modelId: String? = null,
    var createdAt: Long = System.currentTimeMillis(),
    var hasAuthoritativeCreatedAt: Boolean = false,
    var parts: List<ChatMessagePart> = emptyList(),
    var usage: TokenUsage? = null,
    var stats: GenerationStats? = null,
    var hasBubble: Boolean = false,
) {
    fun toMessage(overrideParts: List<ChatMessagePart> = parts): ChatMessage = ChatMessage(
        id = replyId,
        role = ChatRole.Assistant,
        parts = overrideParts,
        slotId = slotId ?: replyId,
        createdAt = createdAt,
        modelId = modelId,
        usage = usage,
        stats = stats,
    )
}

internal class SessionTimeline {
    var messages: List<ChatMessage> = emptyList()
    var versions: Map<String, List<String>> = emptyMap()
    var hasOlder: Boolean = false
    var newerCount: Int = 0
    var loadingOlder: Boolean = false
    var sessionLoading: Boolean = false
    var pendingSend: PendingSend? = null
    var pendingRegenerate: PendingRegenerate? = null
    var activeReply: ActiveReply? = null
    var turn: ObservedTurn = ObservedTurn()
    val settledReplyIds = LinkedHashSet<String>()

    fun isGenerating(): Boolean =
        pendingSend != null || pendingRegenerate != null || activeReply != null || turn.running

    fun recordSettled(replyId: String) {
        settledReplyIds.remove(replyId)
        settledReplyIds.add(replyId)
        while (settledReplyIds.size > MAX_SETTLED_IDS) {
            val oldest = settledReplyIds.iterator().next()
            settledReplyIds.remove(oldest)
        }
    }

    private companion object {
        const val MAX_SETTLED_IDS = 64
    }
}

internal fun mergeAdoptedMessages(
    optimistic: List<ChatMessage>,
    existing: List<ChatMessage>,
): List<ChatMessage> {
    if (existing.isEmpty()) return optimistic
    val existingById = existing.associateBy { it.id }
    val seen = HashSet<String>(optimistic.size + existing.size)
    val merged = ArrayList<ChatMessage>(optimistic.size + existing.size)
    for (msg in optimistic) {
        val authoritative = existingById[msg.id] ?: msg
        if (seen.add(authoritative.id)) merged += authoritative
    }
    for (msg in existing) {
        if (seen.add(msg.id)) merged += msg
    }
    return merged
}

// 单轨线性语义：一旦会话中出现任何 User 消息，全量版本映射立刻收口为单元素，首帧即隐藏开场白 < 1/N > 切换器。
internal fun collapseVersionsIfHasUser(
    messages: List<ChatMessage>,
    versions: Map<String, List<String>>,
): Map<String, List<String>> {
    if (messages.none { it.role == ChatRole.User }) return versions
    return messages.associate { it.id to listOf(it.id) }
}

// 单轨重试乐观截断：立即裁掉目标之后的全部下游气泡并归零 newerCount，保证新回复恒在链尾、不破流式渲染；
// 保留目标助手气泡本身直至首字到达（replacedId 替换），避免界面短暂跳空；同时拍下回滚快照供拒收还原。
internal fun SessionTimeline.applySingleTrackRegenerate(pending: PendingRegenerate): PendingRegenerate {
    val withRollback = pending.copy(
        rollbackMessages = messages,
        rollbackVersions = versions,
        rollbackNewerCount = newerCount,
    )
    val anchorId = pending.targetId ?: pending.replacedId
    if (anchorId != null) {
        val idx = messages.indexOfFirst { it.id == anchorId }
        if (idx >= 0) {
            messages = messages.take(idx + 1)
            newerCount = 0
            versions = collapseVersionsIfHasUser(messages, versions.filterKeys { id -> messages.any { it.id == id } })
        }
    }
    return withRollback
}

internal fun SessionTimeline.restoreRegenerateRollback(pending: PendingRegenerate?) {
    val snap = pending?.rollbackMessages ?: return
    messages = snap
    versions = pending.rollbackVersions ?: versions
    newerCount = pending.rollbackNewerCount
}
