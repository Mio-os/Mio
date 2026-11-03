package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.TokenUsage
import java.util.UUID

/**
 * 「同轮追加新版本」事务体（[MessageRepositoryImpl.regenerate] / [MessageRepositoryImpl.editMessage]
 * 的实现；2026-11-03 拆出守 300 硬门，同 [MessageSummaryOps] 先例）。
 *
 *  - 重生成 = 同组 version_index max+1、继承原行 parent、清场后置选中；
 *  - 编辑 = 同骨架开新分支：role/modelId 继承原行、id 换新——原版本行及其子树原封不动（切回可见），
 *    新版本不挂任何孩子（下游自新版本重新生长）；
 *  - ⚠ **version_index 必须在事务内取 max+1**：事务外计算在并发重生成/编辑下会读到同一份组员、
 *    双双撞号（2026-11-03 修复；护栏 = MessageWriteGuardTest「连续两次重生成各得新版本号」）。
 */
internal class MessageVersionOps(
    private val messageDao: MessageDao,
    private val messagePartDao: MessagePartDao,
    private val tx: TransactionRunner,
) {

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
        val groupId = existing.swipeGroupId ?: existing.id
        return tx.run {
            val entity = MessageEntity(
                id = id,
                sessionId = existing.sessionId,
                role = ChatRole.Assistant.name,
                parentId = existing.parentId,
                swipeGroupId = groupId,
                versionIndex = (messageDao.getVersionsOfGroup(groupId).maxOfOrNull { it.versionIndex } ?: -1) + 1,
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
            )
            messageDao.clearSelectedOfGroup(groupId)
            messageDao.upsert(entity)
            messagePartDao.persistParts(id, parts)
            entity.toDomain(parts)
        }
    }

    suspend fun edit(messageId: String, parts: List<ChatMessagePart>): ChatMessage {
        val existing = messageDao.getById(messageId)
            ?: throw IllegalStateException("编辑失败：消息不存在（$messageId）")
        val groupId = existing.swipeGroupId ?: existing.id
        val newId = UUID.randomUUID().toString()
        return tx.run {
            val entity = MessageEntity(
                id = newId,
                sessionId = existing.sessionId,
                role = existing.role,
                parentId = existing.parentId,
                swipeGroupId = groupId,
                versionIndex = (messageDao.getVersionsOfGroup(groupId).maxOfOrNull { it.versionIndex } ?: -1) + 1,
                isSelected = true,
                content = parts.joinedText(),
                modelId = existing.modelId,
                createdAt = System.currentTimeMillis(),
            )
            messageDao.clearSelectedOfGroup(groupId)
            messageDao.upsert(entity)
            messagePartDao.persistParts(newId, parts)
            entity.toDomain(parts)
        }
    }
}
