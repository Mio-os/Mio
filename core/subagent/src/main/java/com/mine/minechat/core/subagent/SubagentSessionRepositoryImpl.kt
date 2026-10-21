package com.mine.minechat.core.subagent

import com.mine.minechat.core.domain.repository.SubagentSessionRepository
import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentSession
import com.mine.minechat.core.subagent.dao.SubagentMessageDao
import com.mine.minechat.core.subagent.dao.SubagentSessionDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 子代理会话仓库实现（独立桶 subagent.db）。
 * 生命周期口径（T4）：持久；父会话删除级联（[deleteByParent]）；进程死启动对账（[markRunningAsInterrupted]）；
 * 每父会话保留帽（[prune]）。
 */
internal class SubagentSessionRepositoryImpl(
    private val sessionDao: SubagentSessionDao,
    private val messageDao: SubagentMessageDao,
) : SubagentSessionRepository {

    override suspend fun create(session: SubagentSession) {
        sessionDao.insert(session.toEntity())
    }

    override suspend fun update(session: SubagentSession) {
        sessionDao.insert(session.toEntity())
    }

    override suspend fun getById(id: String): SubagentSession? =
        sessionDao.getById(id)?.toDomain()

    override fun observeByParent(parentSessionId: String): Flow<List<SubagentSession>> =
        sessionDao.observeByParent(parentSessionId).map { list -> list.map { it.toDomain() } }

    override suspend fun appendMessages(messages: List<SubagentMessage>) {
        if (messages.isEmpty()) return
        messageDao.insertAll(messages.map { it.toEntity() })
    }

    override suspend fun getMessages(subagentId: String): List<SubagentMessage> =
        messageDao.getBySubagent(subagentId).map { it.toDomain() }

    override fun observeMessages(subagentId: String): Flow<List<SubagentMessage>> =
        messageDao.observeBySubagent(subagentId).map { list -> list.map { it.toDomain() } }

    override suspend fun deleteByParent(parentSessionId: String) {
        sessionDao.deleteByParent(parentSessionId)
    }

    override suspend fun markRunningAsInterrupted() {
        sessionDao.markRunningAsInterrupted(System.currentTimeMillis())
    }

    override suspend fun prune(parentSessionId: String, keep: Int) {
        val stale = sessionDao.idsBeyondKeep(parentSessionId, keep)
        if (stale.isEmpty()) return
        sessionDao.deleteByIds(stale)
        messageDao.deleteBySubagents(stale)
    }
}
