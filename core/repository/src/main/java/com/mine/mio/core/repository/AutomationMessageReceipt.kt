package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole

internal suspend fun publishReceipt(
    messageDao: MessageDao, messagePartDao: MessagePartDao, sessionId: String, output: List<ChatMessagePart>, id: String): Boolean {
    val parent = flattenTimeline(messageDao.getBySession(sessionId)).lastOrNull()
    if (parent?.role == ChatRole.User.name) return false
    val now = System.currentTimeMillis()
    messageDao.upsert(MessageEntity(
        id = id, sessionId = sessionId, role = ChatRole.Assistant.name, parentId = parent?.id,
        swipeGroupId = id, content = output.joinedText(), source = com.mine.mio.core.model.MessageSource.SCHEDULE,
        modelId = null, createdAt = now, finishedAt = now,
    ))
    messagePartDao.persistParts(id, output)
    return true
}
