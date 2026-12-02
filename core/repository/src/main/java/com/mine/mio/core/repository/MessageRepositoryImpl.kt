package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.MediaRepository
import java.util.UUID

// 消息树仓库实现：把 message 表扁平行按「选中路径」重组成时间线（ChatGPT 式分叉树）；
// 写操作在事务内保证同组 is_selected 唯一、version_index 事务内取 max+1，append 带同会话门卫
class MessageRepositoryImpl(
    private val messageDao: MessageDao,
    private val messagePartDao: MessagePartDao,
    private val attachments: AttachmentRepository,
    // 子代理孤儿扫除口：修剪消息树后调用一次，清掉出生锚悬空的子会话行（JVM 单测传空 lambda）
    private val sweepSubagentOrphans: suspend () -> Unit,
    // 事务边界注入缝：生产传 RoomTransactionRunner，纯 JVM 单测直通以驱动真实仓储逻辑
    private val tx: TransactionRunner,
    private val media: MediaRepository? = null,
    private val usageRecorder: UsageLedgerRecorder? = null,
) : MessageRepository {

    // 摘要插入/展开的事务体，委托给 MessageSummaryOps
    private val summaryOps = MessageSummaryOps(messageDao, messagePartDao, tx)

    // 同轮新版本追加（重生成/编辑）的事务体，委托给 MessageVersionOps
    private val versionOps = MessageVersionOps(messageDao, messagePartDao, tx, usageRecorder)

    override suspend fun getTimeline(sessionId: String): SessionTimeline =
        readFullTimeline(sessionId, messageDao, messagePartDao, tx)

    override suspend fun getWindow(
        sessionId: String,
        request: com.mine.mio.core.model.TimelineWindowRequest,
    ): com.mine.mio.core.model.TimelineWindow =
        readTimelineWindow(sessionId, request, messageDao, messagePartDao, tx)

    override suspend fun deliverAutomationReceipt(sessionId: String, replyId: String?, runId: String, output: List<ChatMessagePart>): Boolean = tx.run {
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
        val rows = messageDao.getBySession(sessionId).associateBy { it.id }
        val reply = rows[replyId]?.takeIf { it.role == ChatRole.Assistant.name && it.finishedAt != null }
            ?: return@run emptyList()
        val visited = mutableSetOf<String>()
        val chain = generateSequence(reply) { it.parentId?.let(rows::get) }
            .takeWhile { visited.add(it.id) }.toList().asReversed()
        val parts = StoredMessageParts(messagePartDao.getBySession(sessionId), rows.size)
        chain.map(parts::read)
    }

    override suspend fun appendAutomationResult(
        sessionId: String, replyId: String, taskId: String, output: List<ChatMessagePart>,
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

    // 同会话门卫：parentId 非空时必须指向本会话已存在的行，否则整条时间线静默错树
    private suspend fun requireSameSessionParent(action: String, sessionId: String, parentId: String?) {
        if (parentId == null) return
        val parent = messageDao.getById(parentId)
            ?: throw IllegalStateException("$action 失败：父消息不存在（$parentId）")
        check(parent.sessionId == sessionId) {
            "$action 失败：父消息（$parentId）属于会话 ${parent.sessionId}，不是传入的 $sessionId"
        }
    }

    override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) =
        tx.run { messagePartDao.writeReceiptPlacements(receiptIds, placement) }

    override suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        parentId: String?,
        source: String,
    ): ChatMessage {
        requireSameSessionParent("追加用户消息", sessionId, parentId)
        val storedParts = parts.map { part ->
            if (part is ChatMessagePart.Image && media != null) part.copy(url = media.registerImage(part.url)) else part
        }
        val entity = MessageEntity(
            id = id,
            sessionId = sessionId,
            role = ChatRole.User.name,
            parentId = parentId,
            swipeGroupId = id,
            versionIndex = 0,
            isSelected = true,
            content = parts.joinedText(),
            source = source,
            modelId = null,
            createdAt = System.currentTimeMillis(),
        )
        tx.run {
            messageDao.upsert(entity)
            messagePartDao.persistParts(id, storedParts)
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
                parentId = null,
                swipeGroupId = groupId,
                versionIndex = i,
                isSelected = i == selected,
                content = text,
                modelId = null,
                // +i 保证 created_at 严格递增：开场白组恒排在后续用户消息之前（时间线根检测依赖此序）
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
        parentId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
        finishedAt: Long?,
    ): ChatMessage {
        requireSameSessionParent("追加回复", sessionId, parentId)
        val entity = MessageEntity(
            id = id,
            sessionId = sessionId,
            role = ChatRole.Assistant.name,
            parentId = parentId,
            swipeGroupId = id,
            versionIndex = 0,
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
        tx.run {
            messageDao.upsert(entity)
            messagePartDao.persistParts(id, parts, stats?.contextBudget)
        }
        usageRecorder?.recordAssistantReply(sessionId, modelId, usage, stats, createdAt)
        return entity.toDomain(parts, contextBudget = stats?.contextBudget).recordCommitted(sessionId)
    }

    override suspend fun persistAssistantCheckpoint(
        sessionId: String,
        id: String,
        parentId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
    ) {
        if (parts.isEmpty()) return
        requireSameSessionParent("中途检查点落库", sessionId, parentId)
        val entity = MessageEntity(
            id = id,
            sessionId = sessionId,
            role = ChatRole.Assistant.name,
            parentId = parentId,
            swipeGroupId = id,
            versionIndex = 0,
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
        tx.run {
            messageDao.upsert(entity)
            messagePartDao.persistParts(id, parts, stats?.contextBudget)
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

    // 上下文压缩：插入摘要行（三道门卫 + 先插行再改挂）与展开
    override suspend fun insertSummary(
        sessionId: String,
        id: String,
        content: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String?,
    ): ChatMessage = summaryOps.insert(sessionId, id, content, foldedFromId, foldedToId, modelId)

    // 展开摘要行 = 插入的镜像（先改挂、再删行）
    override suspend fun unfoldSummary(summaryId: String) = summaryOps.unfold(summaryId)

    override suspend fun messageVersion(id: String) = versionOps.messageVersion(id)

    override suspend fun versionsOf(messageId: String) = versionOps.versionsOf(messageId)

    override suspend fun selectVersion(messageId: String) {
        val target = messageDao.getById(messageId) ?: return
        val groupId = target.swipeGroupId ?: target.id
        tx.run {
            messageDao.clearSelectedOfGroup(groupId)
            messageDao.select(messageId)
        }
    }

    override suspend fun delete(messageId: String) {
        attachments.retainExistingImages()
        messageDao.deleteById(messageId)
        // 级联只删行不删文件：删完差集清扫一次失去引用的附件
        attachments.sweepOrphans()
        // 被删消息派生过的子代理行就地扫除
        sweepSubagentOrphans()
    }

    override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage =
        versionOps.edit(messageId, parts)

    override suspend fun resetAfter(messageId: String) {
        attachments.retainExistingImages()
        val target = messageDao.getById(messageId) ?: return
        // 删直接子节点，靠 parent_id 级联递归删整棵子树
        val children = messageDao.getChildren(target.id)
        if (children.isEmpty()) return
        tx.run {
            children.forEach { messageDao.deleteById(it.id) }
        }
        // 子树只删了行，文件交给差集清扫
        attachments.sweepOrphans()
        // 清掉的子树里若含派发消息，其子代理行就地扫除
        sweepSubagentOrphans()
    }

    override suspend fun isAttachmentReferenced(path: String): Boolean =
        messagePartDao.isAttachmentReferenced(attachmentGuardTypes, path)
}

// 引用守卫只认图片/文件两类分片；必须非空（Room 对空集合生成 IN () 是非法 SQL），与差集清扫同律。
private val attachmentGuardTypes = listOf("image", "document")
