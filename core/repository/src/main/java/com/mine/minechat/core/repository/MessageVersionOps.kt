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

// 「同轮追加新版本」事务体：重生成 = 同组 max+1、继承 parent、清场置选中；
// 编辑 = 同骨架开新分支（原版本行及子树原封不动）；version_index 必须在事务内取 max+1（防并发撞号）
internal class MessageVersionOps(
    private val messageDao: MessageDao,
    private val messagePartDao: MessagePartDao,
    private val tx: TransactionRunner,
    private val workspaceLinks: WorkspaceMessageLinks? = null,
) {

    suspend fun messageVersion(id: String): ChatMessage? = messageDao.getById(id)?.let {
        StoredMessageParts(messagePartDao.getByMessage(id), 1).read(it)
    }

    suspend fun versionsOf(messageId: String): List<ChatMessage> {
        val target = messageDao.getById(messageId) ?: return emptyList()
        val groupId = target.swipeGroupId ?: target.id
        val entities = messageDao.getVersionsOfGroup(groupId)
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
        val groupId = existing.swipeGroupId ?: existing.id
        val links = workspaceLinks?.prepare(existing.sessionId, id).orEmpty()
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
                interrupted = stats?.interrupted == true,
            )
            messageDao.clearSelectedOfGroup(groupId)
            messageDao.upsert(entity)
            messagePartDao.persistParts(id, parts)
            workspaceLinks?.insert(id, links)
            entity.toDomain(parts).copy(workspaceChangeIds = links.map { it.changeSetId })
        }.also { workspaceLinks?.linked(links) }.recordCommitted(existing.sessionId)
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
