package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.dao.SessionDao
import com.mine.minechat.core.domain.repository.SessionForkRepository
import java.util.UUID

// 会话分叉仓库实现：事务体在 [SessionForkOps]，本类只管事务边界与 id 铸造。
class SessionForker(
    private val sessionDao: SessionDao,
    private val configDao: AgentConfigDao,
    private val messageDao: MessageDao,
    private val partDao: MessagePartDao,
    private val tx: TransactionRunner,
) : SessionForkRepository {

    override suspend fun branchSession(sourceId: String): String? {
        val newId = UUID.randomUUID().toString()
        val ok = tx.run { SessionForkOps.branchAll(sessionDao, configDao, messageDao, partDao, sourceId, newId) }
        return if (ok) newId else null
    }

    override suspend fun forkWindow(sourceSessionId: String, targetSessionId: String, messageIds: List<String>, requireComplete: Boolean) {
        tx.run { SessionForkOps.forkWindow(messageDao, partDao, sourceSessionId, targetSessionId, messageIds, requireComplete) }
    }

    // 全量 fork（自动化 CHILD × 指定会话）：整棵树拷进已存在的目标子会话
    override suspend fun forkFull(sourceSessionId: String, targetSessionId: String) {
        tx.run { SessionForkOps.forkAll(messageDao, partDao, sourceSessionId, targetSessionId) }
    }
}
