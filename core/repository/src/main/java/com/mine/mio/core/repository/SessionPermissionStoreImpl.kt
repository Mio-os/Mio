package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.SessionPermissionDao
import com.mine.mio.core.database.entity.SessionPermissionEntity
import com.mine.mio.core.domain.tool.SessionPermissionStore
import com.mine.mio.core.model.SessionPermissionRecords
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 会话级工具权限仓库实现：落盘 mio.db session_permission 表（外键级联随会话删除）。
internal class SessionPermissionStoreImpl(
    private val dao: SessionPermissionDao,
) : SessionPermissionStore {
    override val records: Flow<SessionPermissionRecords> = dao.observeAll().map { rows ->
        val planned = LinkedHashSet<String>()
        val fullGrants = LinkedHashMap<String, String>()
        for (row in rows) {
            when (row.mode) {
                SessionPermissionEntity.MODE_PLANNED -> planned += row.sessionId
                SessionPermissionEntity.MODE_FULL -> if (row.grantId.isNotBlank()) fullGrants[row.sessionId] = row.grantId
            }
        }
        SessionPermissionRecords(planned = planned, fullGrants = fullGrants)
    }

    override suspend fun setPlanned(sessionId: String, planned: Boolean) {
        if (planned) {
            dao.upsert(
                SessionPermissionEntity(
                    sessionId = sessionId,
                    mode = SessionPermissionEntity.MODE_PLANNED,
                    grantId = "",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        } else {
            dao.delete(sessionId)
        }
    }

    override suspend fun setFull(sessionId: String, grantId: String) {
        dao.upsert(
            SessionPermissionEntity(
                sessionId = sessionId,
                mode = SessionPermissionEntity.MODE_FULL,
                grantId = grantId,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    override suspend fun retainSessions(sessionIds: Set<String>) {
        if (sessionIds.isEmpty()) dao.deleteAll() else dao.deleteNotIn(sessionIds.toList())
    }
}
