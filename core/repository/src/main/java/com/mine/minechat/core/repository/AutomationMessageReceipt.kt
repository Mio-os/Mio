package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole

internal suspend fun publishReceipt(
    messageDao: MessageDao, messagePartDao: MessagePartDao, sessionId: String, output: List<ChatMessagePart>, id: String): Boolean {
    val parent = flattenTimeline(messageDao.getBySession(sessionId)).lastOrNull()
    if (parent?.role == ChatRole.User.name) return false
    val now = System.currentTimeMillis()
    messageDao.upsert(MessageEntity(
        id = id, sessionId = sessionId, role = ChatRole.Assistant.name, parentId = parent?.id,
        swipeGroupId = id, content = output.joinedText(), source = com.mine.minechat.core.model.MessageSource.SCHEDULE,
        modelId = null, createdAt = now, finishedAt = now,
    ))
    messagePartDao.persistParts(id, output)
    return true
}
