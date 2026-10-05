package com.mine.minechat.feature.tools

import com.mine.minechat.core.model.McpTransport

/** MCP 服务器详情页状态：配置字段（name/transport/url/headers/enabled）；工具与描述覆盖另起流。 */
data class McpServerDetailUiState(
    val serverId: String = "",
    val name: String = "",
    val transport: McpTransport = McpTransport.SSE,
    val url: String = "",
    val headersJson: String = "",
    val enabled: Boolean = true,
    /**
     * 「长时任务运行」：放宽该服务器 `tools/call` 的单次超时上限（120 秒 → 300 秒）。
     * **不属于 [com.mine.minechat.core.model.McpServer]** —— 它是本机运行偏好而非服务器身份属性，
     * 存 DataStore（`ToolSettingsRepository`），因此不随「保存」提交、拨动即生效。
     */
    val longTask: Boolean = false,
)