package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.log.MineLog
import kotlinx.serialization.json.Json

// 消息纯内容分片映射与存取（回执交付边界与上下文预算均住 message 表，message_part 不再混存元数据）。

// 单条分片行 → domain 分片；未知 type 记 W 后丢弃（返回 null，行仍在库）
internal fun MessagePartEntity.toPart(blobStore: MessagePartBlobStore? = null): ChatMessagePart? {
    fun raw(): String = blobStore?.decodeIfSentinel(content) ?: content
    return when (type) {
        MessagePartType.THINKING -> ChatMessagePart.Thinking(raw(), createdAt ?: 0L, finishedAt, signature)
        MessagePartType.TOOL -> ChatMessagePart.Tool(name.orEmpty(), raw(), arguments.orEmpty(), toolCallId = toolCallId)
        MessagePartType.TEXT -> ChatMessagePart.Text(raw())
        MessagePartType.IMAGE -> ChatMessagePart.Image(content)
        MessagePartType.DOCUMENT -> ChatMessagePart.Document(content, name.orEmpty())
        MessagePartType.DELIVERABLE -> ChatMessagePart.Deliverable(content, name.orEmpty())
        MessagePartType.WEB_SEARCH -> ChatMessagePart.WebSearch(Json.decodeFromString(raw()))
        MessagePartType.A2UI -> ChatMessagePart.A2ui(raw())
        MessagePartType.MCP_APP -> Json.decodeFromString<ChatMessagePart.McpApp>(raw())
        MessagePartType.HOOK -> Json.decodeFromString<ChatMessagePart.Hook>(raw())
        MessagePartType.SUMMARY -> ChatMessagePart.Summary(
            content = raw(),
            foldedFromId = foldedFromId.orEmpty(),
            foldedToId = foldedToId.orEmpty(),
            createdAt = createdAt ?: 0L,
        )
        else -> {
            MineLog.w("MessagePart", "未知分片 type='$type'（messageId=$messageId）已丢弃，行仍在库")
            null
        }
    }
}

// domain 分片 → 行；createdAt 仅在 > 0 时落列（0 与 NULL 回读同义）
internal fun ChatMessagePart.toPartEntity(
    id: String,
    messageId: String,
    index: Int,
    blobStore: MessagePartBlobStore? = null,
): MessagePartEntity {
    fun store(value: String): String = blobStore?.encodeIfOverflow(value) ?: value
    return when (this) {
        is ChatMessagePart.Thinking -> MessagePartEntity(
            id = id,
            messageId = messageId,
            type = MessagePartType.THINKING,
            index = index,
            content = store(content),
            createdAt = createdAt.takeIf { it > 0 },
            finishedAt = finishedAt,
            signature = signature?.takeIf { it.isNotBlank() },
        )
        is ChatMessagePart.Tool -> MessagePartEntity(
            id = id,
            messageId = messageId,
            type = MessagePartType.TOOL,
            index = index,
            content = store(content),
            name = name,
            arguments = arguments.takeIf { it.isNotBlank() },
            toolCallId = toolCallId?.takeIf { it.isNotBlank() },
        )
        is ChatMessagePart.Text -> MessagePartEntity(id, messageId, MessagePartType.TEXT, index, store(content))
        is ChatMessagePart.Image -> MessagePartEntity(id, messageId, MessagePartType.IMAGE, index, url)
        is ChatMessagePart.Document -> MessagePartEntity(id, messageId, MessagePartType.DOCUMENT, index, url, fileName)
        is ChatMessagePart.Deliverable -> MessagePartEntity(id, messageId, MessagePartType.DELIVERABLE, index, path, description)
        is ChatMessagePart.WebSearch -> MessagePartEntity(id, messageId, MessagePartType.WEB_SEARCH, index, store(Json.encodeToString(report.forStorage())))
        is ChatMessagePart.A2ui -> MessagePartEntity(id, messageId, MessagePartType.A2UI, index, store(raw))
        is ChatMessagePart.McpApp -> MessagePartEntity(id, messageId, MessagePartType.MCP_APP, index, store(Json.encodeToString(this)))
        is ChatMessagePart.Hook -> MessagePartEntity(id, messageId, MessagePartType.HOOK, index, store(Json.encodeToString(this)))
        is ChatMessagePart.Summary -> MessagePartEntity(
            id = id,
            messageId = messageId,
            type = MessagePartType.SUMMARY,
            index = index,
            content = store(content),
            createdAt = createdAt.takeIf { it > 0 },
            foldedFromId = foldedFromId,
            foldedToId = foldedToId,
        )
    }
}

// 全量分片落库：先清该消息旧分片再插入
internal suspend fun MessagePartDao.persistParts(
    messageId: String,
    parts: List<ChatMessagePart>,
    blobStore: MessagePartBlobStore? = null,
) {
    deleteByMessage(messageId)
    val rows = parts.mapIndexed { i, p -> p.toPartEntity("${messageId}_p$i", messageId, i, blobStore) }
    if (rows.isNotEmpty()) insertAll(rows)
}

// 增量分片落库：只插入 [fromIndex .. parts.lastIndex] 的新增分片，不碰更早分片。
internal suspend fun MessagePartDao.appendParts(
    messageId: String,
    parts: List<ChatMessagePart>,
    fromIndex: Int,
    blobStore: MessagePartBlobStore? = null,
) {
    val rows = ArrayList<MessagePartEntity>((parts.size - fromIndex).coerceAtLeast(0))
    for (i in fromIndex until parts.size) {
        rows += parts[i].toPartEntity("${messageId}_p$i", messageId, i, blobStore)
    }
    if (rows.isNotEmpty()) insertAll(rows)
}

internal class StoredMessageParts(
    rows: List<MessagePartEntity>,
    sizeHint: Int,
    blobStore: MessagePartBlobStore? = null,
) {
    private val partsById = HashMap<String, MutableList<ChatMessagePart>>(sizeHint)

    init {
        for (row in rows) {
            row.toPart(blobStore)?.let { partsById.getOrPut(row.messageId) { ArrayList(2) }.add(it) }
        }
    }

    fun read(row: MessageEntity): ChatMessage = row.toDomain(partsById[row.id].orEmpty())
}
