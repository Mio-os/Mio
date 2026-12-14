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
)

internal data class PendingRegenerate(
    val replyId: String,
    val replacedId: String?,
    val slotId: String?,
    val assistantId: String,
    val modelId: String?,
    val createdAt: Long,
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
    val slotId: String? = null,
    val assistantId: String = "",
    val modelId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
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
