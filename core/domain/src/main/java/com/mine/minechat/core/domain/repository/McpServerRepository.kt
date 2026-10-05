package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.McpServer
import kotlinx.coroutines.flow.Flow

/** MCP 服务器配置仓库（接口在 domain，实现在 repository）。 */
interface McpServerRepository {
    val servers: Flow<List<McpServer>>

    suspend fun getById(id: String): McpServer?

    suspend fun upsert(server: McpServer)

    suspend fun delete(id: String)
}