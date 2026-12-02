package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.TokenUsage
import java.util.UUID

// 消息仓库实现：自由组合式线性槽位列表（每槽位独立多版本切换、互不影响下游）；
// 写操作在事务内保证同槽位 is_selected 唯一、slot_order 单调递增、version_index 事务内取 max+1。
class MessageRepositoryImpl(
    private val messageDao: MessageDao,
    private val messagePartDao: MessagePartDao,
    private val attachments: AttachmentRepository,
    // 子代理孤儿扫除口：删/截消息后调用一次，清掉出生锚悬空的子会话行（JVM 单测传空 lambda）
    private val sweepSubagentOrphans: suspend () -> Unit,
    // 事务边界注入缝：生产传 RoomTransactionRunner，纯 JVM 单测直通以驱动真实仓储逻辑
    private val tx: TransactionRunner,
    private val media: MediaRepository? = null,
    private val usageRecorder: UsageLedgerRecorder? = null,
) : MessageRepository {

    private val summaryOps = MessageSummaryOps(messageDao, messagePartDao, tx)
    private val versionOps = MessageVersionOps(messageDao, messagePartDao, tx, usageRecorder)

    private suspend fun nextSlotOrder(sessionId: String): Long =
        (messageDao.maxSlotOrder(sessionId) ?: 0L) + SLOT_STEP

    override suspend fun getTimeline(sessionId: String): SessionTimeline =
        readFullTimeline(sessionId, messageDao, messagePartDao, tx)

    override suspend fun getWindow(
        sessionId: String,
        request: com.mine.mio.core.model.TimelineWindowRequest,
    ): com.mine.mio.core.model.TimelineWindow =
        readTimelineWindow(sessionId, request, messageDao, messagePartDao, tx)

    override suspend fun deliverAutomationReceipt(
        sessionId: String,
        replyId: String?,
        runId: String,
        output: List<ChatMessagePart>,
    ): Boolean = tx.run {
        if (replyId == null) {
            val id = "automation-receipt:$runId"
            messageDao.getById(id)?.sessionId == sessionId || publishReceipt(messageDao, messagePartDao, sessionId, output, id)
        } else {
            val prefix = "automation:$replyId:$runId:"
            messagePartDao.getByMessage(replyId).any { it.id.startsWith(prefix) } || appendAutomationResult(sessionId, replyId, runId, output)
        }
    }

    override suspend fun publishAutomationResult(sessionId: String, output: List<ChatMessagePart>): Boolean = tx.run {
        publishReceipt(messageDao, messagePartDao, sessionId, output, UUID.randomUUID().toString())
    }

    override suspend fun automationUser(sessionId: String, userId: String): ChatMessage? =
        messageDao.getById(userId)?.takeIf { it.sessionId == sessionId && it.role == ChatRole.User.name }?.toDomain(emptyList())

    override suspend fun automationBranch(sessionId: String, replyId: String): List<ChatMessage> = tx.run {
        val rows = messageDao.getBySession(sessionId)
        val reply = rows.firstOrNull { it.id == replyId }
            ?.takeIf { it.role == ChatRole.Assistant.name && it.finishedAt != null }
            ?: return@run emptyList()
        val chain = flattenTimeline(rows).filter { it.slotOrder < reply.slotOrder } + reply
        val parts = StoredMessageParts(messagePartDao.getBySession(sessionId), rows.size)
        chain.map(parts::read)
    }

    override suspend fun appendAutomationResult(
        sessionId: String,
        replyId: String,
        taskId: String,
        output: List<ChatMessagePart>,
    ): Boolean = tx.run {
        val reply = messageDao.getById(replyId) ?: return@run false
        if (reply.sessionId != sessionId || reply.role != ChatRole.Assistant.name || reply.finishedAt == null || output.isEmpty()) {
            return@run false
        }
        val existing = messagePartDao.getByMessage(replyId)
        val prefix = "automation:$replyId:$taskId:"
        if (existing.any { it.id.startsWith(prefix) }) return@run false
        val start = (existing.lastOrNull()?.index ?: -1) + 1
        messagePartDao.insertAll(output.mapIndexed { index, part -> part.toPartEntity(prefix + index, replyId, start + index) })
        true
    }

    override suspend fun hasAnyMessage(sessionId: String): Boolean = messageDao.hasAnyInSession(sessionId)

    override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) =
        tx.run { messagePartDao.writeReceiptPlacements(receiptIds, placement) }

    override suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        source: String,
    ): ChatMessage {
        val storedParts = parts.map { part ->
            if (part is ChatMessagePart.Image && media != null) part.copy(url = media.registerImage(part.url)) else part
        }
        val entity = tx.run {
            val existing = messageDao.getById(id)
            val created = MessageEntity(
                id = id,
                sessionId = sessionId,
                role = ChatRole.User.name,
                slotId = existing?.slotId ?: id,
                slotOrder = existing?.slotOrder ?: nextSlotOrder(sessionId),
                versionIndex = existing?.versionIndex ?: 0,
                isSelected = existing?.isSelected ?: true,
                content = parts.joinedText(),
                source = source,
                modelId = null,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            )
            messageDao.upsert(created)
            messagePartDao.persistParts(id, storedParts)
            created
        }
        usageRecorder?.recordUserMessage(sessionId, entity.createdAt)
        return entity.toDomain(storedParts).recordCommitted(sessionId)
    }

    override suspend fun seedGreeting(
        sessionId: String,
        groupId: String,
        texts: List<String>,
        selectedIndex: Int,
        createdAt: Long,
    ): ChatMessage {
        require(texts.isNotEmpty()) { "seedGreeting：开场白文本列表为空" }
        val selected = selectedIndex.coerceIn(0, texts.lastIndex)
        val entities = texts.mapIndexed { i, text ->
            MessageEntity(
                id = if (i == 0) groupId else "${groupId}_v$i",
                sessionId = sessionId,
                role = ChatRole.Assistant.name,
                slotId = groupId,
                slotOrder = SLOT_STEP,
                versionIndex = i,
                isSelected = i == selected,
                content = text,
                modelId = null,
                createdAt = createdAt + i,
            )
        }
        tx.run {
            for (e in entities) {
                messageDao.upsert(e)
                messagePartDao.persistParts(e.id, listOf(ChatMessagePart.Text(e.content)))
            }
        }
        val sel = entities[selected]
        return sel.toDomain(listOf(ChatMessagePart.Text(sel.content)))
    }

    override suspend fun appendAssistant(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
        finishedAt: Long?,
    ): ChatMessage {
        val entity = tx.run {
            val existing = messageDao.getById(id)
            val created = MessageEntity(
                id = id,
                sessionId = sessionId,
                role = ChatRole.Assistant.name,
                slotId = existing?.slotId ?: id,
                slotOrder = existing?.slotOrder ?: nextSlotOrder(sessionId),
                versionIndex = existing?.versionIndex ?: 0,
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
            messageDao.upsert(created)
            messagePartDao.persistParts(id, parts, stats?.contextBudget)
            created
        }
        usageRecorder?.recordAssistantReply(sessionId, modelId, usage, stats, createdAt)
        return entity.toDomain(parts, contextBudget = stats?.contextBudget).recordCommitted(sessionId)
    }

    override suspend fun persistAssistantCheckpoint(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
        appendFromIndex: Int,
        regenerateTargetId: String?,
    ) {
        if (parts.isEmpty()) return
        tx.run {
            val existing = messageDao.getById(id)
            val slotId: String
            val slotOrder: Long
            val versionIndex: Int
            when {
                existing != null -> {
                    slotId = existing.slotId
                    slotOrder = existing.slotOrder
                    versionIndex = existing.versionIndex
                }
                regenerateTargetId != null -> {
                    val target = messageDao.getById(regenerateTargetId) ?: return@run
                    slotId = target.slotId
                    slotOrder = target.slotOrder
                    versionIndex = (messageDao.getVersionsOfSlot(slotId).maxOfOrNull { it.versionIndex } ?: -1) + 1
                    messageDao.clearSelectedOfSlot(slotId)
                }
                else -> {
                    slotId = id
                    slotOrder = nextSlotOrder(sessionId)
                    versionIndex = 0
                }
            }
            val entity = MessageEntity(
                id = id,
                sessionId = sessionId,
                role = ChatRole.Assistant.name,
                slotId = slotId,
                slotOrder = slotOrder,
                versionIndex = versionIndex,
                isSelected = true,
                content = parts.joinedText(),
                modelId = modelId,
                createdAt = createdAt,
                finishedAt = null,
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
                interrupted = true,
            )
            messageDao.upsert(entity)
            if (existing != null && appendFromIndex > 0 && messagePartDao.countContentParts(id) == appendFromIndex) {
                messagePartDao.appendParts(id, parts, appendFromIndex, stats?.contextBudget)
            } else {
                messagePartDao.persistParts(id, parts, stats?.contextBudget)
            }
        }
    }

    override suspend fun regenerate(
        existingId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
        finishedAt: Long?,
    ): ChatMessage = versionOps.regenerate(
        existingId = existingId,
        id = id,
        parts = parts,
        modelId = modelId,
        usage = usage,
        lastUsage = lastUsage,
        stats = stats,
        createdAt = createdAt,
        finishedAt = finishedAt,
    )

    override suspend fun insertSummary(
        sessionId: String,
        id: String,
        content: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String?,
    ): ChatMessage = summaryOps.insert(sessionId, id, content, foldedFromId, foldedToId, modelId)

    override suspend fun unfoldSummary(summaryId: String) = summaryOps.unfold(summaryId)

    override suspend fun messageVersion(id: String) = versionOps.messageVersion(id)

    override suspend fun versionsOf(messageId: String) = versionOps.versionsOf(messageId)

    override suspend fun selectVersion(messageId: String) {
        val target = messageDao.getById(messageId) ?: return
        tx.run {
            messageDao.clearSelectedOfSlot(target.slotId)
            messageDao.select(messageId)
        }
    }

    override suspend fun delete(messageId: String) {
        attachments.retainExistingImages()
        tx.run {
            val target = messageDao.getById(messageId) ?: return@run
            val siblings = messageDao.getVersionsOfSlot(target.slotId)
            messageDao.deleteById(messageId)
            if (target.isSelected && siblings.size > 1) {
                val idx = siblings.indexOfFirst { it.id == messageId }
                val replacement = siblings.getOrNull(idx - 1) ?: siblings.getOrNull(idx + 1)
                if (replacement != null) {
                    messageDao.clearSelectedOfSlot(target.slotId)
                    messageDao.select(replacement.id)
                }
            }
        }
        attachments.sweepOrphans()
        sweepSubagentOrphans()
    }

    override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage =
        versionOps.edit(messageId, parts)

    override suspend fun resetAfter(messageId: String) {
        attachments.retainExistingImages()
        tx.run {
            val target = messageDao.getById(messageId) ?: return@run
            messageDao.deleteAfterSlotOrder(target.sessionId, target.slotOrder)
        }
        attachments.sweepOrphans()
        sweepSubagentOrphans()
    }

    override suspend fun isAttachmentReferenced(path: String): Boolean =
        messagePartDao.isAttachmentReferenced(attachmentGuardTypes, path)
}

// 引用守卫只认图片/文件两类分片；必须非空（Room 对空集合生成 IN () 是非法 SQL），与差集清扫同律。
private val attachmentGuardTypes = listOf("image", "document")
