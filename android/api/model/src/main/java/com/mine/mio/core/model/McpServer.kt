package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// MCP 传输方式：HTTP（优先 2026-07-28 无状态，自动兼容回退 Streamable HTTP）、SSE（旧式双通道）、STDIO（本地子进程，预留）
enum class McpTransport { HTTP, SSE, STDIO }

// MCP 服务器配置：一个 server 提供若干工具，助手按 server 级勾选启用
@Serializable
data class McpServer(
    val id: String,
    val name: String,
    val transport: McpTransport = McpTransport.HTTP,
    val url: String = "",
    val command: String = "",
    val args: List<String> = emptyList(),
    val headersJson: String = "",
    val enabled: Boolean = true,
)