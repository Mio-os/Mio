package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.automation.CompletedReplySource
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.session.TurnPresenter
import com.mine.mio.core.domain.session.ReplyCommitActions
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import kotlin.coroutines.coroutineContext

class ReplyCommitter(
    private val messages: MessageRepository,
    private val committed: (String, String, List<ChatMessagePart>, CompletedReplySource?) -> Unit,
) : TurnPresenter {
    override fun register(replyId: String, sessionId: String, assistantId: String) = Unit
    override fun remove(replyId: String) = Unit

    override suspend fun persistReply(
        replyId: String, sessionId: String, parts: List<ChatMessagePart>,
        modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?,
        startedAt: Long, finishedAt: Long,
    ) {
        messages.appendAssistant(sessionId, replyId, parts, modelId, usage,
            lastUsage, stats, startedAt, finishedAt)
        notifyCommitted(sessionId, replyId, parts)
    }

    override suspend fun persistRegenerate(
        replyId: String, sessionId: String, existingId: String, parts: List<ChatMessagePart>,
        modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?,
        startedAt: Long, finishedAt: Long,
    ) {
        messages.regenerate(existingId, replyId, parts, modelId, usage, lastUsage, stats,
            startedAt, finishedAt)
        notifyCommitted(sessionId, replyId, parts)
    }

    override suspend fun persistCheckpoint(
        replyId: String, sessionId: String, parts: List<ChatMessagePart>,
        modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?,
        startedAt: Long, appendFromIndex: Int, regenerateTargetId: String?,
    ) {
        messages.persistAssistantCheckpoint(sessionId, replyId, parts, modelId, usage,
            lastUsage, stats, startedAt, appendFromIndex, regenerateTargetId)
    }

    private suspend fun notifyCommitted(sessionId: String, replyId: String, parts: List<ChatMessagePart>) {
        val source = coroutineContext[CompletedReplySource]
        val actions = coroutineContext[ReplyCommitActions]
        if (actions == null) committed(sessionId, replyId, parts, source)
        else actions.add { committed(sessionId, replyId, parts, source) }
    }
}
