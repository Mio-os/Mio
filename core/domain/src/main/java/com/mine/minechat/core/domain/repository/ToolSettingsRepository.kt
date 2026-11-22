package com.mine.minechat.core.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

// 工具级配置仓库接口：管工具运行所需的配置数据（Hanime Cookie、MCP 长时任务与 OAuth 令牌等），与描述覆盖仓库互补。
// per-tool 禁用/常驻例外两轴（D7）已于 2026-11-10 退役：所有工具只要存在恒可被搜索；常驻 = 助手/会话勾选组。
interface ToolSettingsRepository {
    val vercelGatewayApiKey: Flow<String>
    suspend fun setVercelGatewayApiKey(apiKey: String)

    // Hanime1 工具组 Cookie（浏览器整串粘贴，空串 = 未配置）
    val hanimeCookie: Flow<String>

    // 写入 Hanime1 Cookie（空串 = 清除）
    suspend fun setHanimeCookie(cookie: String)

    // 开了「长时任务运行」的 MCP 服务器 id 集合（放宽 tools/call 与 tasks 轮询上限到 300 秒，空集 = 全走默认）
    val mcpLongTaskServerIds: Flow<Set<String>>

    // 开/关某个 MCP 服务器的「长时任务运行」
    suspend fun setMcpLongTask(serverId: String, enabled: Boolean)

    // MCP OAuth 令牌表（serverId → 明文 JSON，底层经 Keystore 加密存储）
    val mcpOAuthTokens: Flow<Map<String, String>>
        get() = flowOf(emptyMap())

    // 写入或清除某 MCP 服务器的 OAuth 令牌 JSON（null/空白即清除）
    suspend fun setMcpOAuthToken(serverId: String, tokenJson: String?) = Unit
}
