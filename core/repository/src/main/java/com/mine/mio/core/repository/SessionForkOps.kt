package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.model.AgentConfigScope
import com.mine.mio.core.model.AgentConfigSource
import com.mine.mio.core.model.ConfigScope
import java.util.UUID

// 会话分叉/窗口 fork 的事务体：
// branchAll = 全量拷贝（会话行 + 配置快照行 + 全部槽位与版本与压缩前历史）；
// forkWindow = 选中链连续片段按序拷进子会话（逐条分配新槽位与单调槽序）。
internal object SessionForkOps {

    // 全量分支：返回新会话是否成功创建；源会话不存在返回 false。
    suspend fun branchAll(
        sessionDao: SessionDao,
        configDao: AgentConfigDao,
        messageDao: MessageDao,
        partDao: MessagePartDao,
        sourceId: String,
        newId: String,
    ): Boolean {
        val source = sessionDao.getById(sourceId) ?: return false
        val now = System.currentTimeMillis()
        sessionDao.upsert(
            source.copy(
                id = newId,
                title = branchTitle(source.title),
                createdAt = now,
                updatedAt = now,
                pinned = false,
                parentSessionId = null,
                originMessageId = null,
                sessionType = "MAIN",
                depth = 0,
            ),
        )
        val base = configDao.get(ConfigScope.SESSION.name, sourceId)?.frozenSession()
            ?: configDao.assistantBaseline(source.assistantId)
        configDao.upsert(configRow(ConfigScope.SESSION, newId).freeze(
            base, AgentConfigSource(AgentConfigScope.SESSION, sourceId), now,
        ))
        forkAll(messageDao, partDao, sourceId, newId)
        return true
    }

    // 全量拷贝：全部槽位/版本/摘要行逐行重铸 id 与 slot_id，保留 slot_order。
    suspend fun forkAll(
        messageDao: MessageDao,
        partDao: MessagePartDao,
        sourceId: String,
        targetId: String,
    ) {
        val messages = messageDao.getBySession(sourceId)
        if (messages.isEmpty()) return
        val partsByMessage = partDao.getBySession(sourceId).groupBy { it.messageId }
        val idMap = messages.associate { it.id to UUID.randomUUID().toString() }
        val slotMap = messages.map { it.slotId }.distinct()
            .associateWith { UUID.randomUUID().toString() }
        val newMessages = messages.map { m ->
            m.copy(
                id = idMap.getValue(m.id),
                sessionId = targetId,
                slotId = slotMap.getValue(m.slotId),
            )
        }
        messageDao.insertAll(newMessages)
        val newParts = messages.flatMap { m ->
            (partsByMessage[m.id] ?: emptyList()).map { p -> p.recast(idMap.getValue(m.id), idMap) }
        }
        if (newParts.isNotEmpty()) partDao.insertAll(newParts)
    }

    // 窗口 fork：messageIds = 源会话选中链上的消息（链序）；严格模式在缺行时终止整个复制。
    suspend fun forkWindow(
        messageDao: MessageDao,
        partDao: MessagePartDao,
        sourceSessionId: String,
        targetSessionId: String,
        messageIds: List<String>,
        requireComplete: Boolean = false,
    ) {
        if (messageIds.isEmpty()) return
        val wanted = messageIds.toSet()
        val byId = messageDao.getBySession(sourceSessionId).filter { it.id in wanted }.associateBy { it.id }
        val ordered = messageIds.mapNotNull { byId[it] }
        check(!requireComplete || ordered.size == messageIds.size) { "来源历史已变更" }
        if (ordered.isEmpty()) return
        val newMessages = mutableListOf<MessageEntity>()
        val newParts = mutableListOf<MessagePartEntity>()
        ordered.forEachIndexed { index, m ->
            val newMessageId = UUID.randomUUID().toString()
            // 窗口只含选中版本：每条自成单版本槽位，槽序严格递增
            newMessages += m.copy(
                id = newMessageId,
                sessionId = targetSessionId,
                slotId = newMessageId,
                slotOrder = (index + 1).toLong() * SLOT_STEP,
                versionIndex = 0,
                isSelected = true,
            )
            val parts = partDao.getByMessage(m.id)
            if (parts.isNotEmpty()) {
                newParts += parts.map { p ->
                    p.copy(id = UUID.randomUUID().toString(), messageId = newMessageId)
                }
            }
        }
        messageDao.insertAll(newMessages)
        if (newParts.isNotEmpty()) partDao.insertAll(newParts)
    }

    private fun branchTitle(source: String): String = "${source.ifBlank { "新聊天" }}（分支）"

    // 分片重铸：新分片 id + 改挂新消息 id；折叠锚按消息 id 映射成对改写（其余字段原样）。
    private fun MessagePartEntity.recast(newMessageId: String, idMap: Map<String, String>) = copy(
        id = UUID.randomUUID().toString(),
        messageId = newMessageId,
        foldedFromId = foldedFromId?.let { idMap[it] },
        foldedToId = foldedToId?.let { idMap[it] },
    )
}
