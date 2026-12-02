package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import java.util.UUID

// 「同槽位追加新版本」事务体：重生成 = 同槽 max+1、继承 slot_id/slot_order、清场置选中，不动下游槽位；
// 编辑 = 同槽新增版本（原版本保留可切换，不动下游槽位）；version_index 必须在事务内取 max+1（防并发撞号）。
internal class MessageVersionOps(
    private val messageDao: MessageDao,
    private val messagePartDao: MessagePartDao,
    private val tx: TransactionRunner,
    private val usageRecorder: UsageLedgerRecorder? = null,
) {

    suspend fun messageVersion(id: String): ChatMessage? = messageDao.getById(id)?.let {
        StoredMessageParts(messagePartDao.getByMessage(id), 1).read(it)
    }

    suspend fun versionsOf(messageId: String): List<ChatMessage> {
        val target = messageDao.getById(messageId) ?: return emptyList()
        val entities = messageDao.getVersionsOfSlot(target.slotId)
        return buildList {
            for (e in entities) add(StoredMessageParts(messagePartDao.getByMessage(e.id), 1).read(e))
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
            val versionIndex = already?.versionIndex
                ?: ((messageDao.getVersionsOfSlot(slotId).maxOfOrNull { it.versionIndex } ?: -1) + 1)
            val entity = MessageEntity(
                id = id,
                sessionId = existing.sessionId,
                role = ChatRole.Assistant.name,
                slotId = slotId,
                slotOrder = already?.slotOrder ?: existing.slotOrder,
                versionIndex = versionIndex,
                isSelected = true,
                content = parts.joinedText(),
                modelId = modelId,
                createdAt = createdAt,
                finishedAt = finishedAt,
                promptTokens = usage?.promptTokens,
                completionTokens = usage?.completionTokens,
                cachedTokens = usage?.cachedTokens,
                lastPromptTokens = lastUsage?.promptTokens,
                lastCompletionTokens = lastUsage?.completionTokens,
                lastCachedTokens = lastUsage?.cachedTokens,
                statsRequestCount = stats?.requestCount,
                statsModelTimeMs = stats?.modelTimeMs,
                statsToolTimeMs = stats?.toolTimeMs,
                statsTtftSumMs = stats?.ttftSumMs,
                statsTtftCount = stats?.ttftCount,
                interrupted = stats?.interrupted == true,
            )
            messageDao.clearSelectedOfSlot(slotId)
            messageDao.upsert(entity)
            messagePartDao.persistParts(id, parts, stats?.contextBudget)
            entity.toDomain(parts, contextBudget = stats?.contextBudget)
        }.also {
            usageRecorder?.recordAssistantReply(existing.sessionId, modelId, usage, stats, createdAt)
        }.recordCommitted(existing.sessionId)
    }

    suspend fun edit(messageId: String, parts: List<ChatMessagePart>): ChatMessage {
        val existing = messageDao.getById(messageId)
            ?: throw IllegalStateException("编辑失败：消息不存在（$messageId）")
        val slotId = existing.slotId
        val newId = UUID.randomUUID().toString()
        return tx.run {
            val entity = MessageEntity(
                id = newId,
                sessionId = existing.sessionId,
                role = existing.role,
                slotId = slotId,
                slotOrder = existing.slotOrder,
                versionIndex = (messageDao.getVersionsOfSlot(slotId).maxOfOrNull { it.versionIndex } ?: -1) + 1,
                isSelected = true,
                content = parts.joinedText(),
                source = existing.source,
                modelId = existing.modelId,
                createdAt = System.currentTimeMillis(),
            )
            messageDao.clearSelectedOfSlot(slotId)
            messageDao.upsert(entity)
            messagePartDao.persistParts(newId, parts)
            entity.toDomain(parts)
        }
    }
}
