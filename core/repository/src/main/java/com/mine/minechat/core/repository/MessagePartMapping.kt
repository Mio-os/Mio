package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.MineLog

/*
 * `message_part` 行 ↔ domain [ChatMessagePart] 的**唯一**互转点。
 *
 * 读侧：[MessagePartEntity.toPart]（单条）、[partsOf]（单消息保序）、[groupPartsByMessage]（整会话批读分组）。
 * 写侧：[ChatMessagePart.toPartEntity]（单条）、[persistParts]（全量替换落库）。冗余正文：`joinedText`。
 *
 * 为什么单独一件：`type` 字面量 ↔ 分片类的分派读写两侧必须逐条对齐，而读侧 `when` 必须带 `else`
 * （旧版 APK 回读新版数据的收容所）⇒ 漏一个分支编译期无感，只表现为该分片静默消失（行仍在库）。
 * 护栏 = `MessagePartTypeCoverageTest`：常量集 ↔ 样本表 ↔ 读分支三方对拍。
 */

/**
 * 单条分片行 → domain 分片（未知 type 丢弃为 null，行仍在库）。
 *
 * ⚠ `else -> null` 是「旧版 APK 回读新版数据」的唯一收容所：认识的 type 少一个，对应分片就静默消失。
 * 该分支属**预期内失败**，只在这里记一行 W；正常分支一行日志都不加（读取路径可能高频）。
 */
internal fun MessagePartEntity.toPart(): ChatMessagePart? = when (type) {
    MessagePartType.THINKING -> ChatMessagePart.Thinking(content, createdAt ?: 0L, finishedAt, signature)
    MessagePartType.TOOL -> ChatMessagePart.Tool(name.orEmpty(), content, arguments.orEmpty(), toolCallId = toolCallId)
    MessagePartType.TEXT -> ChatMessagePart.Text(content)
    MessagePartType.IMAGE -> ChatMessagePart.Image(content)
    MessagePartType.DOCUMENT -> ChatMessagePart.Document(content, name.orEmpty())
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

/**
 * domain 分片 → 行：`type` 取 [MessagePartType] 常量，`part_index` 为传入序号。
 * `createdAt` 仅在 > 0 时落列（0 与 NULL 在回读侧同义）。
 */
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

/** 某条消息的富内容分片（按 `part_index` 保序回填）；正文冗余存 `message.content` 供兜底。 */
internal suspend fun MessagePartDao.partsOf(messageId: String): List<ChatMessagePart> =
    getByMessage(messageId).sortedBy { it.index }.mapNotNull { it.toPart() }

/** 全量分片按 `part_index` 落 `message_part` 表：先清该消息旧分片，空表只清不插。 */
internal suspend fun MessagePartDao.persistParts(messageId: String, parts: List<ChatMessagePart>) {
    deleteByMessage(messageId)
    if (parts.isEmpty()) return
    insertAll(parts.mapIndexed { i, p -> p.toPartEntity("${messageId}_p$i", messageId, i) })
}

/** 整会话批读的分片按 `message_id` 分组（[sizeHint] 仅用于预分配容量）。 */
internal fun groupPartsByMessage(parts: List<MessagePartEntity>, sizeHint: Int): Map<String, List<ChatMessagePart>> {
    val byMessage = HashMap<String, MutableList<ChatMessagePart>>(sizeHint)
    for (p in parts) p.toPart()?.let { byMessage.getOrPut(p.messageId) { ArrayList(2) }.add(it) }
    return byMessage
}

/** 分片里的正文文本（`message.content` 冗余列的来源：正文分片按序换行拼接）。 */
internal fun List<ChatMessagePart>.joinedText(): String =
    filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }