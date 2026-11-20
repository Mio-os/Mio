package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.domain.chat.ChainPager
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ReceiptPlacement
import com.mine.minechat.core.model.log.MineLog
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
internal suspend fun MessagePartDao.persistParts(messageId: String, parts: List<ChatMessagePart>) {
    deleteByMessage(messageId)
    if (parts.isEmpty()) return
    insertAll(parts.mapIndexed { i, p -> p.toPartEntity("${messageId}_p$i", messageId, i) })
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
    private val changes = mutableMapOf<String, MutableList<String>>()
    private val placements = mutableMapOf<String, ReceiptPlacement>()

    init {
        for (row in rows) {
            if (row.type == StoredChangeLink.TYPE) {
                val link = Json.decodeFromString<StoredChangeLink>(row.content)
                if (link.version == 1 && link.type == StoredChangeLink.TYPE) changes.getOrPut(row.messageId) { mutableListOf() }.add(link.changeSetId)
            } else if (row.type == MessagePartEntity.RECEIPT_PLACEMENT) {
                placements[row.messageId] = ReceiptPlacement.valueOf(row.content)
            } else {
                row.toPart()?.let { partsById.getOrPut(row.messageId) { ArrayList(2) }.add(it) }
            }
        }
    }

    fun read(row: MessageEntity): ChatMessage = row.toDomain(partsById[row.id].orEmpty(), placements[row.id]).let { message ->
        changes[row.id]?.let { message.copy(workspaceChangeIds = it) } ?: message
    }
}

// 正文冗余列 message.content 的来源：正文分片按序换行拼接
internal fun List<ChatMessagePart>.joinedText(): String =
    filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }
