package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ReceiptPlacement
import com.mine.minechat.core.model.RunSource
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

data class ReceiptDelivery(
    val parentId: String,
    val userMessageId: String?,
    val history: List<ChatMessage>,
    val rowIds: Set<String>,
    val messages: List<PromptMessage>,
)

internal suspend fun persistReceiptDelivery(
    request: TurnRequest.Send,
    listener: AgentLoopListener,
    messages: MessageRepository,
    sessions: SessionRepository,
    nextId: () -> String,
): ReceiptDelivery = withContext(NonCancellable) {
    val sessionId = request.sessionId
    val timeline = messages.getTimeline(sessionId).messages
    val existing = timeline.mapTo(HashSet()) { it.id }
    val receipts = request.receipts.associateBy { receiptRowId(sessionId, it.id) }
    val userId = request.persistedUserId ?: (request.inboxUserId ?: nextId()).takeIf { request.input.isNotEmpty() }
    var parent = timeline.lastOrNull()?.id
    if (userId != null && userId !in existing) {
        messages.appendUser(sessionId, userId, request.input, parent, request.source.name.lowercase())
        parent = userId
    }
    for ((id, receipt) in receipts) {
        if (id in existing) continue
        messages.appendUser(sessionId, id, receipt.deliveryParts(), parent, receipt.source.name.lowercase())
        parent = id
    }
    sessions.touch(sessionId)
    val placement = if (request.source == RunSource.SUBAGENT && userId == null) ReceiptPlacement.NEW_RUN else null
    messages.setReceiptPlacement(receipts.keys.toList(), placement)
    listener.onReceiptsPersisted()
    val rows = receipts.keys
    ReceiptDelivery(checkNotNull(parent), userId,
        (request.promptHistory ?: timeline).filterNot { it.id == userId || it.id in rows },
        rows, receipts.values.map { it.message })
}

internal fun receiptRowId(sessionId: String, itemId: String): String =
    "receipt_" + UUID.nameUUIDFromBytes("$sessionId:$itemId".toByteArray())

internal fun PendingInput.deliveryParts(): List<ChatMessagePart> =
    parts ?: (message.texts.map { ChatMessagePart.Text(it) } + message.images.map { ChatMessagePart.Image(it.url) })
