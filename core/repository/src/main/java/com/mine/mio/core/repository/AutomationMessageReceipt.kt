package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole

internal suspend fun publishReceipt(
    messageDao: MessageDao,
    messagePartDao: MessagePartDao,
    sessionId: String,
    output: List<ChatMessagePart>,
    id: String,
    blobStore: MessagePartBlobStore? = null,
): Boolean {
    val tail = flattenTimeline(messageDao.getBySession(sessionId)).lastOrNull()
    if (tail?.role == ChatRole.User.name) return false
    val now = System.currentTimeMillis()
    val slotOrder = (messageDao.maxSlotOrder(sessionId) ?: 0L) + SLOT_STEP
    messageDao.upsert(
        MessageEntity(
            id = id,
            sessionId = sessionId,
            role = ChatRole.Assistant.name,
            slotId = id,
            slotOrder = slotOrder,
            preview = output.previewText(),
            source = com.mine.mio.core.model.MessageSource.SCHEDULE,
            modelId = null,
            createdAt = now,
            finishedAt = now,
        ),
    )
    messagePartDao.persistParts(id, output, blobStore)
    return true
}
