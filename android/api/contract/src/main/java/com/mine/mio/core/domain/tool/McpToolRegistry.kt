package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.McpPromptInfo
import com.mine.mio.core.model.McpPromptResult
import com.mine.mio.core.model.McpReadSkillFileResult
import com.mine.mio.core.model.McpResourceInfo
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpSkillListPage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// MCP Apps 资源快照（resources/read 结果）：携带 HTML 正文与资源声明的 CSP 放行域名。
data class McpAppResource(
    val uri: String,
    val html: String,
    val mimeType: String = "text/html;profile=mcp-app",
    val connectDomains: Set<String> = emptySet(),
    val resourceDomains: Set<String> = emptySet(),
)

// MCP 服务器连接状态（运行时内存态，不落库）。
enum class McpConnectionState { Idle, Checking, Connected, Failed }

// MCP 实际协商出的协议形态（供配置页与列表副标题展示诊断）。
enum class McpProtocolMode { STATELESS_HTTP, STREAMABLE_HTTP, LEGACY_SSE }

// MCP 运行时诊断快照（不落库）：记录协商版本、传输形态、服务端能力与失败/鉴权提示。
data class McpServerStatus(
    val protocolVersion: String? = null,
    val mode: McpProtocolMode? = null,
    val serverName: String? = null,
    val supportsTasks: Boolean = false,
    val authRequired: Boolean = false,
    val authChallenge: String? = null,
    val errorMessage: String? = null,
)

private val EmptyMcpStatuses: StateFlow<Map<String, McpServerStatus>> = MutableStateFlow(emptyMap())

// MCP 工具注册表：连接并发现 MCP 服务器的工具，供 ToolCatalog 合并进聊天的 request 与 dispatch。
// 接口在 domain，实现放 core:tools/mcp。
interface McpToolRegistry {
    // 各服务器当前连接状态（key = server id）。
    val connectionStates: StateFlow<Map<String, McpConnectionState>>

    // 各服务器运行时协议与错误诊断（key = server id）。
    val serverStatuses: StateFlow<Map<String, McpServerStatus>>
        get() = EmptyMcpStatuses

    // 连接并拉取某服务器的完整工具清单；失败抛异常。
    suspend fun listTools(server: McpServer): List<Tool>

    // 所有已缓存的 MCP 工具（同步读，供 ToolCatalog 非挂起读取）。
    fun cachedTools(): List<Tool>

    // 按服务器分组的已缓存工具数（key = server id）。
    fun cachedToolCounts(): Map<String, Int>

    // 对某服务器做连接探测，结果写回 connectionStates 与 serverStatuses。
    suspend fun check(server: McpServer)

    // 失效某服务器的缓存与会话（服务器被删/禁用/改配置时调用）。
    fun invalidate(serverId: String)

    // 读取 MCP App 资源（ui://）；未实现时抛出不支持异常。
    suspend fun readResource(server: McpServer, uri: String): McpAppResource =
        throw UnsupportedOperationException("当前注册表不支持读取 MCP 资源：$uri")

    // 代 MCP App 页面向同服务器发起 tools/call，返回原始 JSON-RPC result（供页面按 MCP Apps 协议接收）。
    suspend fun callAppTool(server: McpServer, name: String, arguments: JsonObject): JsonElement =
        throw UnsupportedOperationException("当前注册表不支持应用内工具调用：$name")

    // 拉取 MCP 服务器暴露的提示模板列表（prompts/list）。
    suspend fun listPrompts(server: McpServer): List<McpPromptInfo> = emptyList()

    // 渲染单个 MCP 提示模板（prompts/get）。
    suspend fun getPrompt(
        server: McpServer,
        name: String,
        arguments: Map<String, String> = emptyMap(),
    ): McpPromptResult = throw UnsupportedOperationException("当前节点不支持 MCP 提示模板渲染")

    // 拉取 MCP 服务器暴露的资源清单（resources/list）。
    suspend fun listResources(server: McpServer): List<McpResourceInfo> = emptyList()

    // 拉取 MCP 服务器暴露的 SEP-2640 远端技能列表（skills/list）。
    suspend fun listSkills(server: McpServer, cursor: String? = null): McpSkillListPage = McpSkillListPage()

    // 校验 SHA-256 并读取远端 MCP 技能文件（resources/read）。
    suspend fun readSkillFile(
        server: McpServer,
        uri: String,
        expectedSha256: String? = null,
    ): McpReadSkillFileResult = throw UnsupportedOperationException("当前节点不支持 SEP-2640 技能文件校验读取")
}
