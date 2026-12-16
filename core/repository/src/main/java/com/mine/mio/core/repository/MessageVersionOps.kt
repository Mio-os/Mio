package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage

// 单轨槽位版本操作事务体：
// - versionsOf：发出首条用户消息后仅返回当前选中单元素；首条用户消息前返回全部开场白版本；
// - regenerate：单轨覆写目标槽位并清理同槽旧版本（version_index = 0，不再派生分支）；
// - edit：原地更新目标行正文并清旧统计，同槽不派生新版本。
internal class MessageVersionOps(
    private val messageDao: MessageDao,
    private val messagePartDao: MessagePartDao,
    private val tx: TransactionRunner,
    private val usageRecorder: UsageLedgerRecorder? = null,
    private val blobStore: MessagePartBlobStore? = null,
) {

    suspend fun messageVersion(id: String): ChatMessage? = messageDao.getById(id)?.let {
        StoredMessageParts(messagePartDao.getByMessage(id), 1, blobStore).read(it)
    }

    suspend fun versionsOf(messageId: String): List<ChatMessage> {
        val target = messageDao.getById(messageId) ?: return emptyList()
        val locked = messageDao.hasUserMessage(target.sessionId)
        val entities = if (locked) {
            listOf(messageDao.getSelectedOfSlot(target.slotId) ?: target)
        } else {
            messageDao.getVersionsOfSlot(target.slotId)
        }
        return buildList {
            for (e in entities) add(StoredMessageParts(messagePartDao.getByMessage(e.id), 1, blobStore).read(e))
        }
    }

    suspend fun regenerate(
        existingId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
        finishedAt: Long?,
    ): ChatMessage {
        val existing = messageDao.getById(existingId)
            ?: throw IllegalStateException("重生成失败：原消息不存在（$existingId）")
        val slotId = existing.slotId
        return tx.run {
            val already = messageDao.getById(id)
            val entity = MessageEntity(
                id = id,
                sessionId = existing.sessionId,
                role = ChatRole.Assistant.name,
                slotId = slotId,
                slotOrder = already?.slotOrder ?: existing.slotOrder,
                versionIndex = 0,
                isSelected = true,
                preview = parts.previewText(),
                modelId = modelId,
                createdAt = createdAt,
                finishedAt = finishedAt,
                statsJson = encodeMessageStats(usage, lastUsage, stats),
            )
            messageDao.deleteOtherVersionsInSlot(slotId, id)
            messageDao.upsert(entity)
            messagePartDao.persistParts(id, parts, blobStore)
            entity.toDomain(parts)
        }.also {
            usageRecorder?.recordAssistantReply(existing.sessionId, modelId, usage, stats, createdAt)
        }.recordCommitted(existing.sessionId)
    }

    suspend fun edit(messageId: String, parts: List<ChatMessagePart>): ChatMessage {
        val existing = messageDao.getById(messageId)
            ?: throw IllegalStateException("编辑失败：消息不存在（$messageId）")
        return tx.run {
            val locked = messageDao.hasUserMessage(existing.sessionId)
            val entity = existing.copy(
                isSelected = true,
                preview = parts.previewText(),
                receiptPlacement = null,
                statsJson = null,
            )
            if (locked) {
                messageDao.deleteOtherVersionsInSlot(existing.slotId, existing.id)
            }
            messageDao.upsert(entity)
            messagePartDao.persistParts(existing.id, parts, blobStore)
            entity.toDomain(parts)
        }
    }
}
