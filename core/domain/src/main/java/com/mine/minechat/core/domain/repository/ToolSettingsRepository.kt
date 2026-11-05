package com.mine.minechat.core.domain.repository

import kotlinx.coroutines.flow.Flow

// 工具级配置仓库接口：管工具运行所需的配置数据（Hanime Cookie、MCP 长时任务等），与描述覆盖仓库互补
interface ToolSettingsRepository {
    // Hanime1 工具组 Cookie（浏览器整串粘贴，空串 = 未配置）
    val hanimeCookie: Flow<String>

    // 写入 Hanime1 Cookie（空串 = 清除）
    suspend fun setHanimeCookie(cookie: String)

    // 开了「长时任务运行」的 MCP 服务器 id 集合（只放宽 tools/call 超时到 300 秒，空集 = 全走默认）
    val mcpLongTaskServerIds: Flow<Set<String>>

    // 开/关某个 MCP 服务器的「长时任务运行」
    suspend fun setMcpLongTask(serverId: String, enabled: Boolean)
}
