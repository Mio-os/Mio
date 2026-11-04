package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.SessionTimeline
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * 消息树仓库实现：把 message 表扁平行按「选中路径」重组成一条时间线（ChatGPT 式分叉树，见 [flattenTimeline]）。
 * 树约定：孩子的 parent_id 指向「具体版本行」，切版本 = 切整棵下游子树；is_selected 即落库分支指针。
 * 写操作在事务内保证「同组 is_selected 唯一」（清场再置位，见方案 §8）：重生成/左右切换；
 * **version_index 也在事务内取 max+1**（事务外计算在并发重生成下会撞号）；append 两入口带
 * **同会话门卫**（[requireSameSessionParent]，压缩路径门卫①的同款防线）。
 * 思考分片走 message_part 表（正文存 message.content），落库/读回对齐 domain [ChatMessagePart]。
 */
class MessageRepositoryImpl(
    private val messageDao: MessageDao,
    private val messagePartDao: MessagePartDao,
    private val attachments: AttachmentRepository,
    /**
     * 子代理孤儿扫除口（v36 行随消息存亡）：每次**修剪消息树**（删消息 / resetAfter 清下游）后
     * 调用一次——出生锚随被删消息悬空的子会话行就地清掉，树与子代理面板永不脱节。
     * 生产装配 = `SessionRepository.sweepOrphanChildren`（数据层原子配对，未来新增修剪路径不靠自觉）；
     * JVM 单测传空 lambda。
     */
    private val sweepSubagentOrphans: suspend () -> Unit,
    /**
     * 事务边界（生产装配点传 [RoomTransactionRunner]）。
     *
     * 本仓储原先直接收 `MineChatDatabase`，但**只拿它做一件事**：`withTransaction`。改收这个接口之后，
     * 仓储不再引用 Room 的数据库类，本模块的纯 JVM 单测也就能驱动**真实仓储逻辑**
     * ——否则「插入摘要 / 展开」这类事务体的测试只能在测试里另抄一份等价实现（自己跟自己比）。
     */
    private val tx: TransactionRunner,
) : MessageRepository {

    /** 摘要行的插入/展开（唯一会按顺序改动用户数据的两处）委托给同一件内聚实现，见 [MessageSummaryOps]。 */
    private val summaryOps = MessageSummaryOps(messageDao, messagePartDao, tx)

    /** 同轮新版本追加（重生成/编辑）的事务体，见 [MessageVersionOps]（version_index 事务内 max+1）。 */
    private val versionOps = MessageVersionOps(messageDao, messagePartDao, tx)

    override suspend fun getTimeline(sessionId: String): SessionTimeline {
        // 单事务两条读：树 + 全部分片同快照（消除原先两遍独立扫描之间「夹进落库」导致的跨快照脏读）。
        // 事务内只留这两条 DAO 调用——重组/映射等纯 CPU 活全在事务外，避免延长持锁时间。
        val (rows, parts) = tx.run {
            messageDao.getBySession(sessionId) to messagePartDao.getBySession(sessionId)
        }
        if (rows.isEmpty()) return SessionTimeline(emptyList(), emptyMap())
        // Room 的 suspend DAO 只把 SQL 挪去查询线程；返回后这段重组/映射还跑在调用方上下文
        //（聊天链路 = Main.immediate）⇒ 大会话 O(消息数+分片数) 直接变成掉帧。纯 CPU 活显式下沉 Default。
        return withContext(Dispatchers.Default) {
            val partsByMessage = groupPartsByMessage(parts, rows.size)
            // distinctBy：脏数据（同组自环）下 flattenTimeline 的 visited 语义可能产出重复行，
            // 而重复 id = LazyColumn key 冲突直接崩溃；合法数据下 parent 链严格递减 ⇒ 恒等变换
            val timeline = flattenTimeline(rows).distinctBy { it.id }
            SessionTimeline(
                messages = timeline.map { it.toDomain(partsByMessage[it.id].orEmpty()) },
                versions = buildVersions(rows),
            )
        }
    }

    override suspend fun hasAnyMessage(sessionId: String): Boolean = messageDao.hasAnyInSession(sessionId)

    /**
     * 同会话门卫（append 两入口）：[parentId] 非空时必须指向**本会话**已存在的行。
     * `parent_id` 的 FK 只保证父行存在、不保证同 session——跨会话父会把时间线根检测兜底成
     * 「孤儿父当根」（见 [flattenTimeline] 三级回退），整条时间线从错的地方起头，**静默错树**。
     * 压缩路径的同款门卫见 `MessageSummaryOps.insert`（门卫①，那边宁可当场炸）；这里补齐 append 侧。
     * 代价 = 每次 append 一次主键索引读（微秒级，热路径可忽略）。
     */
    private suspend fun requireSameSessionParent(action: String, sessionId: String, parentId: String?) {
        if (parentId == null) return
        val parent = messageDao.getById(parentId)
            ?: throw IllegalStateException("$action 失败：父消息不存在（$parentId）")
        if (parent.sessionId != sessionId) {
            throw IllegalStateException(
                "$action 失败：父消息（$parentId）属于会话 ${parent.sessionId}，不是传入的 $sessionId",
            )
        }
    }

    override suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        parentId: String?,
        source: String,
    ): ChatMessage {
        requireSameSessionParent("追加用户消息", sessionId, parentId)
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
            messagePartDao.persistParts(id, parts)
        }
        return entity.toDomain(parts)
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
        )
        tx.run {
            messageDao.upsert(entity)
            messagePartDao.persistParts(id, parts)
        }
        return entity.toDomain(parts)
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

    /**
     * 上下文压缩：插入摘要行（三道门卫 + 「先插摘要行、再改挂并排除自身」——旧「先改挂」序是真机
     * FOREIGN KEY 787 的根因，翻转，见 [MessageSummaryOps] / [MessageDao.reparentChildren]）与展开。
     */
    override suspend fun insertSummary(
        sessionId: String,
        id: String,
        content: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String?,
    ): ChatMessage = summaryOps.insert(sessionId, id, content, foldedFromId, foldedToId, modelId)

    /** 展开摘要行 = [insertSummary] 的逐条镜像（先改挂、再删行），见 [MessageSummaryOps.unfold]。 */
    override suspend fun unfoldSummary(summaryId: String) = summaryOps.unfold(summaryId)

    override suspend fun versionsOf(messageId: String): List<ChatMessage> {
        val target = messageDao.getById(messageId) ?: return emptyList()
        val groupId = target.swipeGroupId ?: target.id
        val entities = messageDao.getVersionsOfGroup(groupId)
        return buildList {
            for (e in entities) add(e.toDomain(messagePartDao.partsOf(e.id)))
        }
    }

    override suspend fun selectVersion(messageId: String) {
        val target = messageDao.getById(messageId) ?: return
        val groupId = target.swipeGroupId ?: target.id
        tx.run {
            messageDao.clearSelectedOfGroup(groupId)
            messageDao.select(messageId)
        }
    }

    override suspend fun delete(messageId: String) {
        messageDao.deleteById(messageId)
        // 级联只删行、不删文件（性能债务 #7）：删完顺手差集清扫一次，把这一轮失去引用的附件收掉
        attachments.sweepOrphans()
        // v36 行随消息存亡：被删消息派生过的子代理行就地扫除（面板与树同进退）
        sweepSubagentOrphans()
    }

    override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage =
        versionOps.edit(messageId, parts)

    override suspend fun resetAfter(messageId: String) {
        val target = messageDao.getById(messageId) ?: return
        // 直接子节点（该消息下方的各分支），逐个删除以触发 parent_id 自引用 ON DELETE CASCADE 递归删整棵子树
        val children = messageDao.getChildren(target.id)
        if (children.isEmpty()) return
        tx.run {
            children.forEach { messageDao.deleteById(it.id) }
        }
        // 同上：整棵子树（含各分支的图片/文件附件）只删了行，文件交给差集清扫
        attachments.sweepOrphans()
        // v36 行随消息存亡：清掉的子树里若含派发消息，其子代理行就地扫除
        sweepSubagentOrphans()
    }
}