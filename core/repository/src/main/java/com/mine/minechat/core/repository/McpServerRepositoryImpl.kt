package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.McpServerDao
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.model.McpServer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class McpServerRepositoryImpl(
    private val mcpServerDao: McpServerDao,
) : McpServerRepository {

    override val servers: Flow<List<McpServer>> =
        mcpServerDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun getById(id: String): McpServer? =
        mcpServerDao.getById(id)?.toDomain()

    override suspend fun upsert(server: McpServer) {
        // 更新时保留原排序/创建时间，只刷新更新时间
        val existing = mcpServerDao.getById(server.id)
        val now = System.currentTimeMillis()
        mcpServerDao.upsert(
            server.toEntity(
                sortOrder = existing?.sortOrder ?: 0,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
        )
    }

    override suspend fun delete(id: String) {
        mcpServerDao.getById(id)?.let { mcpServerDao.delete(it) }
    }
}