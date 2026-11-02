package com.mine.minechat.core.model

import kotlinx.serialization.json.JsonObject

/** 工具来源：本地（进程内实现，如萌娘百科）或 MCP（转发远程 MCP server）。 */
enum class ToolSource { LOCAL, MCP }

/**
 * 审批策略（P3）：工具声明自己属于哪一档，**由分发管道统一执行**（不再由工具实现自己弹卡）。
 * - [ALLOW]：默认放行（注册即信任）；
 * - [ASK]：必须经过审批闸（无闸/无决策 = fail-closed 拒绝）；
 * - [DENY]：一律拒绝（保留给策略禁用，不是常规形态）。
 */
enum class ToolApprovalPolicy { ALLOW, ASK, DENY }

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
    /** P3：审批策略（默认放行；危险工具声明 ASK，由分发管道统一拦截）。 */
    val approval: ToolApprovalPolicy = ToolApprovalPolicy.ALLOW,
)

/**
 * 工具执行结果：回传模型的文本 + 是否出错 + 回显给用户的图片（图片生成 D6）。
 *
 * [images] = 本地 `file://` URI 列表（**展示通道**）：runner 逐个追加为 `ChatMessagePart.Image`
 * （上屏 + 随消息落库），**不回传模型**——模型可见面始终只有 [text]（prompt 侧零足迹：
 * `ChatInputMapper` 历史映射忽略 Image）。本地生图工具填单元素；MCP 工具恒空（M1 无 MCP 回媒体面）。
 */
data class ToolResultContent(
    val text: String,
    val isError: Boolean = false,
    val images: List<String> = emptyList(),
)