package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.domain.chat.ChainPager
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.ReplyContextBudget
import com.mine.mio.core.model.log.MineLog
import kotlinx.serialization.json.Json

// 消息分片和回执展示元数据的存取。

// 单条分片行 → domain 分片；未知 type 记 W 后丢弃（返回 null，行仍在库）
internal fun MessagePartEntity.toPart(): ChatMessagePart? = when (type) {
    MessagePartType.THINKING -> ChatMessagePart.Thinking(content, createdAt ?: 0L, finishedAt, signature)
    MessagePartType.TOOL -> ChatMessagePart.Tool(name.orEmpty(), content, arguments.orEmpty(), toolCallId = toolCallId)
    MessagePartType.TEXT -> ChatMessagePart.Text(content)
    MessagePartType.IMAGE -> ChatMessagePart.Image(content)
    MessagePartType.DOCUMENT -> ChatMessagePart.Document(content, name.orEmpty())
    MessagePartType.DELIVERABLE -> ChatMessagePart.Deliverable(content, name.orEmpty())
    MessagePartType.WEB_SEARCH -> ChatMessagePart.WebSearch(Json.decodeFromString(content))
    MessagePartType.A2UI -> ChatMessagePart.A2ui(content)
    MessagePartType.MCP_APP -> Json.decodeFromString<ChatMessagePart.McpApp>(content)
    MessagePartType.SUMMARY -> ChatMessagePart.Summary(
        content = content,
        foldedFromId = foldedFromId.orEmpty(),
        foldedToId = foldedToId.orEmpty(),
        createdAt = createdAt ?: 0L,
    )
    else -> {
        MineLog.w("MessagePart", "未知分片 type='$type'（messageId=$messageId）已丢弃，行仍在库")
        null
    }
}

// domain 分片 → 行；createdAt 仅在 > 0 时落列（0 与 NULL 回读同义）
internal fun ChatMessagePart.toPartEntity(id: String, messageId: String, index: Int): MessagePartEntity = when (this) {
    is ChatMessagePart.Thinking -> MessagePartEntity(
        id = id,
        messageId = messageId,
        type = MessagePartType.THINKING,
        index = index,
        content = content,
        createdAt = createdAt.takeIf { it > 0 },
        finishedAt = finishedAt,
        signature = signature?.takeIf { it.isNotBlank() },
    )
    is ChatMessagePart.Tool -> MessagePartEntity(
        id = id,
        messageId = messageId,
        type = MessagePartType.TOOL,
        index = index,
        content = content,
        name = name,
        arguments = arguments.takeIf { it.isNotBlank() },
        toolCallId = toolCallId?.takeIf { it.isNotBlank() },
    )
    is ChatMessagePart.Text -> MessagePartEntity(id, messageId, MessagePartType.TEXT, index, content)
    is ChatMessagePart.Image -> MessagePartEntity(id, messageId, MessagePartType.IMAGE, index, url)
    is ChatMessagePart.Document -> MessagePartEntity(id, messageId, MessagePartType.DOCUMENT, index, url, fileName)
    is ChatMessagePart.Deliverable -> MessagePartEntity(id, messageId, MessagePartType.DELIVERABLE, index, path, description)
    is ChatMessagePart.WebSearch -> MessagePartEntity(id, messageId, MessagePartType.WEB_SEARCH, index, Json.encodeToString(report.forStorage()))
    is ChatMessagePart.A2ui -> MessagePartEntity(id, messageId, MessagePartType.A2UI, index, raw)
    is ChatMessagePart.McpApp -> MessagePartEntity(id, messageId, MessagePartType.MCP_APP, index, Json.encodeToString(this))
    is ChatMessagePart.Summary -> MessagePartEntity(
        id = id,
        messageId = messageId,
        type = MessagePartType.SUMMARY,
        index = index,
        content = content,
        createdAt = createdAt.takeIf { it > 0 },
        foldedFromId = foldedFromId,
        foldedToId = foldedToId,
    )
}

// 全量分片落库：先清该消息旧分片再插入
internal suspend fun MessagePartDao.persistParts(
    messageId: String, parts: List<ChatMessagePart>, contextBudget: ReplyContextBudget? = null,
) {
    deleteByMessage(messageId)
    val rows = parts.mapIndexed { i, p -> p.toPartEntity("${messageId}_p$i", messageId, i) }.toMutableList()
    if (contextBudget != null) rows += MessagePartEntity("${messageId}_budget", messageId,
        MessagePartEntity.CONTEXT_BUDGET, -2, Json.encodeToString(contextBudget))
    if (rows.isNotEmpty()) insertAll(rows)
}

internal suspend fun MessagePartDao.writeReceiptPlacements(ids: List<String>, placement: ReceiptPlacement?) {
    for (batch in ids.chunked(ChainPager.PAGE_SIZE)) {
        deleteReceiptPlacements(batch)
        if (placement != null) insertAll(batch.map { id ->
            MessagePartEntity("${id}_placement", id, MessagePartEntity.RECEIPT_PLACEMENT, -1, placement.name)
        })
    }
}

internal class StoredMessageParts(rows: List<MessagePartEntity>, sizeHint: Int) {
    private val partsById = HashMap<String, MutableList<ChatMessagePart>>(sizeHint)
    private val placements = mutableMapOf<String, ReceiptPlacement>()
    private val budgets = mutableMapOf<String, ReplyContextBudget>()

    init {
        for (row in rows) {
            if (row.type == MessagePartEntity.RECEIPT_PLACEMENT) {
                placements[row.messageId] = ReceiptPlacement.valueOf(row.content)
            } else if (row.type == MessagePartEntity.CONTEXT_BUDGET) {
                budgets[row.messageId] = Json.decodeFromString<ReplyContextBudget>(row.content)
            } else {
                row.toPart()?.let { partsById.getOrPut(row.messageId) { ArrayList(2) }.add(it) }
            }
        }
    }

    fun read(row: MessageEntity): ChatMessage = row.toDomain(partsById[row.id].orEmpty(), placements[row.id], budgets[row.id])
}

// 正文冗余列 message.content 的来源：正文分片按序换行拼接
internal fun List<ChatMessagePart>.joinedText(): String =
    filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }
