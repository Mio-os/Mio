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

// 消息仓库实现：单轨 Agent 线性槽位列表（仅首条用户消息前允许开场白切换，发消息后锁死并清废稿）；
// 写操作在事务内保证 slot_order 单调递增、不派生多余历史版本。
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
    private val blobStore: MessagePartBlobStore? = null,
) : MessageRepository {

    private val summaryOps = MessageSummaryOps(messageDao, messagePartDao, tx, blobStore)
    private val versionOps = MessageVersionOps(messageDao, messagePartDao, tx, usageRecorder, blobStore)

    private suspend fun nextSlotOrder(sessionId: String): Long =
        (messageDao.maxSlotOrder(sessionId) ?: 0L) + SLOT_STEP

    override suspend fun getTimeline(sessionId: String): SessionTimeline =
        readFullTimeline(sessionId, messageDao, messagePartDao, tx, blobStore)

    override suspend fun sessionIdOf(messageId: String): String? =
        messageDao.getById(messageId)?.sessionId

    override suspend fun getWindow(
        sessionId: String,
        request: com.mine.mio.core.model.TimelineWindowRequest,
    ): com.mine.mio.core.model.TimelineWindow =
        readTimelineWindow(sessionId, request, messageDao, messagePartDao, tx, blobStore)

    override suspend fun deliverAutomationReceipt(
        sessionId: String,
        replyId: String?,
        runId: String,
        output: List<ChatMessagePart>,
    ): Boolean = tx.run {
        if (replyId == null) {
            val id = "automation-receipt:$runId"
            messageDao.getById(id)?.sessionId == sessionId || publishReceipt(messageDao, messagePartDao, sessionId, output, id, blobStore)
        } else {
            val prefix = "automation:$replyId:$runId:"
            messagePartDao.getByMessage(replyId).any { it.id.startsWith(prefix) } || appendAutomationResult(sessionId, replyId, runId, output)
        }
    }

    override suspend fun publishAutomationResult(sessionId: String, output: List<ChatMessagePart>): Boolean = tx.run {
        publishReceipt(messageDao, messagePartDao, sessionId, output, UUID.randomUUID().toString(), blobStore)
    }

    override suspend fun automationUser(sessionId: String, userId: String): ChatMessage? {
        val row = messageDao.getById(userId)
            ?.takeIf { it.sessionId == sessionId && tryParseChatRole(it.role) == ChatRole.User }
            ?: return null
        return StoredMessageParts(messagePartDao.getByMessage(row.id), 1, blobStore).read(row)
    }

    override suspend fun automationBranch(sessionId: String, replyId: String): List<ChatMessage> = tx.run {
        val rows = messageDao.getBySession(sessionId)
        val reply = rows.firstOrNull { it.id == replyId }
            ?.takeIf { tryParseChatRole(it.role) == ChatRole.Assistant && it.finishedAt != null }
            ?: return@run emptyList()
        val chain = flattenTimeline(rows).filter { it.slotOrder < reply.slotOrder } + reply
        val parts = StoredMessageParts(messagePartDao.getBySession(sessionId), rows.size, blobStore)
        chain.map(parts::read)
    }

    override suspend fun appendAutomationResult(
        sessionId: String,
        replyId: String,
        taskId: String,
        output: List<ChatMessagePart>,
    ): Boolean = tx.run {
        val reply = messageDao.getById(replyId) ?: return@run false
        if (reply.sessionId != sessionId || tryParseChatRole(reply.role) != ChatRole.Assistant || reply.finishedAt == null || output.isEmpty()) {
            return@run false
        }
        val existing = messagePartDao.getByMessage(replyId)
        val prefix = "automation:$replyId:$taskId:"
        if (existing.any { it.id.startsWith(prefix) }) return@run false
        val start = (existing.lastOrNull()?.index ?: -1) + 1
        messagePartDao.insertAll(output.mapIndexed { index, part -> part.toPartEntity(prefix + index, replyId, start + index, blobStore) })
        true
    }

    override suspend fun hasAnyMessage(sessionId: String): Boolean = messageDao.hasAnyInSession(sessionId)

    override suspend fun hasUserMessage(sessionId: String): Boolean = messageDao.hasUserMessage(sessionId)

    override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) {
        val uniqueIds = receiptIds.distinct()
        if (uniqueIds.isEmpty()) return
        tx.run {
            for (batch in uniqueIds.chunked(com.mine.mio.core.domain.chat.ChainPager.PAGE_SIZE)) {
                val updated = messageDao.updateReceiptPlacement(batch, placement?.name)
                check(updated == batch.size) { "回执目标消息缺失（期望 ${batch.size}，实更 $updated）" }
            }
        }
    }

    override suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        source: String,
    ): ChatMessage {
        val storedParts = parts.map { part ->
            if (part is ChatMessagePart.Image && media != null) part.copy(url = media.registerImage(part.url)) else part
        }
        var pruned = 0
        val entity = tx.run {
            // 单轨 Agent 锁死：一旦写入用户消息，立即清理本会话全部未选中版本废稿（含多余开场白与旧版残余）。
            pruned = messageDao.deleteUnselectedInSession(sessionId)
            val existing = messageDao.getById(id)
            val created = MessageEntity(
                id = id,
                sessionId = sessionId,
                role = ChatRole.User.name,
                slotId = existing?.slotId ?: id,
                slotOrder = existing?.slotOrder ?: nextSlotOrder(sessionId),
                versionIndex = existing?.versionIndex ?: 0,
                isSelected = existing?.isSelected ?: true,
                preview = parts.previewText(),
                source = normalizeMessageSource(source),
                receiptPlacement = existing?.receiptPlacement,
                modelId = null,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            )
            messageDao.upsert(created)
            messagePartDao.persistParts(id, storedParts, blobStore)
            created
        }
        if (pruned > 0) {
            attachments.sweepOrphans()
            sweepOrphanBlobs()
            sweepSubagentOrphans()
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
                preview = text.toPreview(),
                modelId = null,
                createdAt = createdAt + i,
            )
        }
        tx.run {
            entities.forEachIndexed { i, e ->
                messageDao.upsert(e)
                messagePartDao.persistParts(e.id, listOf(ChatMessagePart.Text(texts[i])), blobStore)
            }
        }
        val sel = entities[selected]
        return sel.toDomain(listOf(ChatMessagePart.Text(texts[selected])))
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
                preview = parts.previewText(),
                modelId = modelId,
                createdAt = createdAt,
                finishedAt = finishedAt,
                statsJson = encodeMessageStats(usage, lastUsage, stats),
            )
            messageDao.upsert(created)
            messagePartDao.persistParts(id, parts, blobStore)
            created
        }
        usageRecorder?.recordAssistantReply(sessionId, modelId, usage, stats, createdAt)
        return entity.toDomain(parts).recordCommitted(sessionId)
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
                    versionIndex = 0
                    messageDao.deleteOtherVersionsInSlot(slotId, id)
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
                preview = parts.previewText(),
                modelId = modelId,
                createdAt = createdAt,
                finishedAt = null,
                statsJson = encodeMessageStats(usage, lastUsage, stats, interrupted = true),
            )
            messageDao.upsert(entity)
            if (existing != null && appendFromIndex > 0 && messagePartDao.countContentParts(id) == appendFromIndex) {
                messagePartDao.appendParts(id, parts, appendFromIndex, blobStore)
            } else {
                messagePartDao.persistParts(id, parts, blobStore)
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
            // 仅允许首条用户消息前的开场白切换；一旦有用户消息即锁死不可切分支。
            if (messageDao.hasUserMessage(target.sessionId)) return@run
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
        sweepOrphanBlobs()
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
        sweepOrphanBlobs()
        sweepSubagentOrphans()
    }

    override suspend fun resetFrom(messageId: String) {
        attachments.retainExistingImages()
        tx.run {
            val target = messageDao.getById(messageId) ?: return@run
            messageDao.deleteFromSlotOrder(target.sessionId, target.slotOrder)
        }
        attachments.sweepOrphans()
        sweepOrphanBlobs()
        sweepSubagentOrphans()
    }

    private suspend fun sweepOrphanBlobs() {
        val store = blobStore ?: return
        val referenced = messagePartDao.loadBlobSentinelContents()
            .mapNotNull(MessagePartBlobStore::extractBlobHash)
            .toSet()
        store.sweepOrphans(referenced)
    }

    override suspend fun isAttachmentReferenced(path: String): Boolean =
        messagePartDao.isAttachmentReferenced(attachmentGuardTypes, path)
}

// 引用守卫只认图片/文件两类分片；必须非空（Room 对空集合生成 IN () 是非法 SQL），与差集清扫同律。
private val attachmentGuardTypes = listOf("image", "document")
