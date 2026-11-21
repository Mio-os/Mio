package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.dao.SessionDao
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.ConfigScope
import java.util.UUID

// 会话分叉/窗口 fork 的事务体（2026-11-09 派发统一立法）：
// branchAll = 全量拷贝（会话行 + 配置快照行 + 整棵消息树含全部版本组与压缩前历史）；
// forkWindow = 选中链连续片段按原结构拷进子会话（首条挂 null 成根，其余逐条挂前一条）。
// 两形态共用「行重铸 id」的唯一口径：消息/分片一律新 UUID，parent 与版本组在 map 里成对改写。
internal object SessionForkOps {

    // 全量分支：返回新会话 id；源会话不存在返回 null（调用方已铸好 newId，此处只管拷）。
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
        // 会话行：新 id、时间重铸、不置顶；种类/父级/出生锚/深度归零——分支 = 普通主会话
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
        // 整棵消息树：全部版本组/摘要行/压缩前历史逐行重铸 id（与 forkAll 共用唯一口径）
        forkAll(messageDao, partDao, sourceId, newId)
        return true
    }

    // 全量树拷贝（branchAll / forkFull 共用）：整棵消息树（全部版本组/摘要行/压缩前历史）
    // 逐行重铸 id 拷进已存在的目标会话；目标须为空树。父先子后插入（BFS 分层）。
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
        val groupMap = messages.mapNotNull { it.swipeGroupId }.distinct()
            .associateWith { UUID.randomUUID().toString() }
        // 插入序 = 父先子后（BFS 分层；摘要行 created_at 晚于其下游，按时间排不安全）
        val ordered = orderForInsert(messages)
        val newMessages = ordered.map { m ->
            m.copy(
                id = idMap.getValue(m.id),
                sessionId = targetId,
                parentId = m.parentId?.let { idMap.getValue(it) },
                swipeGroupId = m.swipeGroupId?.let { groupMap.getValue(it) },
            )
        }
        messageDao.insertAll(newMessages)
        // 分片随行重铸：折叠锚（folded_from/to）同会话内成对改写——被折叠区间的行也在本棵树里
        val newParts = ordered.flatMap { m ->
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
        var prevId: String? = null
        for (m in ordered) {
            val newMessageId = UUID.randomUUID().toString()
            // 窗口只含选中版本：每条自成一个版本组（swipeGroupId = 自身 id，同主链路约定）
            newMessages += m.copy(
                id = newMessageId,
                sessionId = targetSessionId,
                parentId = prevId,
                swipeGroupId = newMessageId,
                isSelected = true,
            )
            val parts = partDao.getByMessage(m.id)
            // 窗口拷贝：折叠锚保留原值（折叠区间通常不在窗口内；目标侧对它「展开」会拿到可读拦截）
            if (parts.isNotEmpty()) {
                newParts += parts.map { p ->
                    p.copy(id = UUID.randomUUID().toString(), messageId = newMessageId)
                }
            }
            prevId = newMessageId
        }
        messageDao.insertAll(newMessages)
        if (newParts.isNotEmpty()) partDao.insertAll(newParts)
    }

    // 父先子后的插入序（BFS 分层，层内保持 created_at 序）；树不变量破坏（环/悬空父级）直接抛。
    private fun orderForInsert(messages: List<MessageEntity>): List<MessageEntity> {
        val byParent = messages.groupBy { it.parentId }
        val ordered = mutableListOf<MessageEntity>()
        var frontier = byParent[null].orEmpty()
        while (frontier.isNotEmpty()) {
            ordered += frontier
            frontier = frontier.flatMap { byParent[it.id].orEmpty() }
        }
        check(ordered.size == messages.size) { "消息树出现环或悬空父级，无法分叉拷贝（${messages.size} 行只排出 ${ordered.size}）" }
        return ordered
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
