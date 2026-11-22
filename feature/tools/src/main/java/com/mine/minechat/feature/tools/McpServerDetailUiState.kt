package com.mine.minechat.feature.tools

import com.mine.minechat.core.model.McpTransport

// MCP 服务器详情页状态：配置字段（name/transport/url/headers/enabled）+ 长时开关 + OAuth 态。
data class McpServerDetailUiState(
    val serverId: String = "",
    val name: String = "",
    val transport: McpTransport = McpTransport.HTTP,
    val url: String = "",
    val headersJson: String = "",
    val enabled: Boolean = true,
    // 「长时任务运行」：放宽 tools/call 与 tasks 轮询上限（120s → 300s），拨动即生效。
    val longTask: Boolean = false,
    val oauthAuthorized: Boolean = false,
    val oauthBusy: Boolean = false,
    val oauthError: String? = null,
)
