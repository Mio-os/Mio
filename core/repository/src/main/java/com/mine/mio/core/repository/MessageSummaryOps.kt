package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole

// 上下文压缩摘要行的插入/展开事务体：摘要 = 线性槽位上的一等节点，
// 插入 = 取折叠末条与下一槽位的中点槽序（间距不足时自动重排全会话槽序）；展开 = 直接删除摘要行本身。
internal class MessageSummaryOps(
    private val messageDao: MessageDao,
    private val messagePartDao: MessagePartDao,
    private val tx: TransactionRunner,
    private val blobStore: MessagePartBlobStore? = null,
) {

    suspend fun insert(
        sessionId: String,
        id: String,
        content: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String?,
    ): ChatMessage {
        val tail = messageDao.getById(foldedToId)
            ?: throw IllegalStateException("压缩失败：折叠区间末条消息不存在（$foldedToId）")
        // 门卫①：落点必须与本轮压缩是同一会话
        if (tail.sessionId != sessionId) {
            throw IllegalStateException(
                "压缩失败：折叠区间末条属于会话 ${tail.sessionId}，不是传入的 $sessionId",
            )
        }
        // 门卫②：落点必须是槽位代表（遍历真正走到的那一行）
        val group = messageDao.getVersionsOfSlot(tail.slotId)
        val rep = resolveRepresentative(group, tail)
        if (rep.id != tail.id) {
            throw IllegalStateException(
                "压缩失败：折叠区间末条不是当前选中版本（$foldedToId 所在槽位的代表是 ${rep.id}）",
            )
        }
        // 门卫③：必须有下游槽位可保留；折叠到链尾是压缩计划的 Bug，当场炸
        if (messageDao.minSlotOrderAfter(sessionId, tail.slotOrder) == null) {
            throw IllegalStateException("压缩失败：折叠区间末条没有下游消息（$foldedToId），无可保留的历史")
        }
        val createdAt = System.currentTimeMillis()
        val part = ChatMessagePart.Summary(content, foldedFromId, foldedToId, createdAt)
        val entity = tx.run {
            var tailOrder = messageDao.getById(foldedToId)?.slotOrder ?: tail.slotOrder
            var nextOrder = messageDao.minSlotOrderAfter(sessionId, tailOrder)
                ?: throw IllegalStateException("压缩失败：折叠区间末条没有下游消息（$foldedToId）")
            if (nextOrder - tailOrder <= 1L) {
                rebalanceSlotOrders(sessionId)
                tailOrder = messageDao.getById(foldedToId)!!.slotOrder
                nextOrder = messageDao.minSlotOrderAfter(sessionId, tailOrder)!!
            }
            val summaryOrder = tailOrder + (nextOrder - tailOrder) / 2L
            val created = MessageEntity(
                id = id,
                sessionId = sessionId,
                role = ChatRole.Assistant.name,
                slotId = id,
                slotOrder = summaryOrder,
                versionIndex = 0,
                isSelected = true,
                preview = content.toPreview(),
                modelId = modelId,
                createdAt = createdAt,
            )
            messageDao.upsert(created)
            messagePartDao.persistParts(id, listOf(part), blobStore)
            created
        }
        return entity.toDomain(listOf(part))
    }

    // 展开 = 直接移除摘要行本身；只准对摘要行调用，防止误删普通消息
    suspend fun unfold(summaryId: String) {
        messageDao.getById(summaryId)
            ?: throw IllegalStateException("展开失败：摘要行不存在（$summaryId）")
        val isSummary = messagePartDao.getByMessage(summaryId).any { it.type == MessagePartType.SUMMARY }
        if (!isSummary) {
            throw IllegalStateException("展开失败：$summaryId 不是摘要行（没有 ${MessagePartType.SUMMARY} 分片）")
        }
        tx.run {
            messageDao.deleteById(summaryId)
        }
    }

    private suspend fun rebalanceSlotOrders(sessionId: String) {
        val slots = messageDao.getSlotOrders(sessionId).sortedBy { it.slotOrder }
        slots.forEachIndexed { idx, slot ->
            val newOrder = (idx + 1).toLong() * SLOT_STEP
            if (slot.slotOrder != newOrder) {
                messageDao.updateSlotOrder(sessionId, slot.slotId, newOrder)
            }
        }
    }
}
