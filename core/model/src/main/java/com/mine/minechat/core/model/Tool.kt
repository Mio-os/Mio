package com.mine.minechat.core.model

import kotlinx.serialization.json.JsonObject

/** 工具来源：本地（进程内实现，如萌娘百科）或 MCP（转发远程 MCP server）。 */
enum class ToolSource { LOCAL, MCP }

/**
 * 工具声明：给 LLM 看的 name / description / JSON Schema。
 * 本地与 MCP 统一成这一份声明，仅 [source] 与执行落点（进程内函数 vs 远程 server）不同。
 */
data class ToolDefinition(
    val name: String,
    val description: String,
    /** 参数 JSON Schema（kotlinx.serialization 的 JsonObject 承载，透传给各 provider）。 */
    val inputSchema: JsonObject,
    val source: ToolSource,
    /** 工具分组 id（本地工具填 "moegirl"，MCP 工具填 server id）；用于把 [Assistant.localTools] 的组 id 解析成具体工具清单。 */
    val group: String = "",
)

/** 工具执行结果：回传模型的文本 + 是否出错。 */
data class ToolResultContent(
    val text: String,
    val isError: Boolean = false,
)