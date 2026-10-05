package com.mine.minechat.core.model

/** MCP 传输方式：SSE（远程）、HTTP（streamable）、STDIO（本地子进程，预留）。 */
enum class McpTransport { SSE, HTTP, STDIO }

/**
 * MCP 服务器配置：一个 server 提供若干工具，助手按 server 级勾选（勾选后其全部工具可用）。
 * [command] / [args] 仅 STDIO 使用；[headersJson] 存认证等额外请求头（JSON 文本，空 = 无）。
 */
data class McpServer(
    val id: String,
    val name: String,
    val transport: McpTransport = McpTransport.SSE,
    val url: String = "",
    val command: String = "",
    val args: List<String> = emptyList(),
    val headersJson: String = "",
    val enabled: Boolean = true,
)