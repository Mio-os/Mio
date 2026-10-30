package com.mine.minechat.feature.tools.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 「工具集合」页（本地工具 + MCP 合并，底部药丸两段）：设置「功能配置 → 工具集合」进入。 */
@Serializable
data object ToolsHubRoute : NavKey

/** 本地工具列表页（按工具类型分区）：从设置「功能配置 → 本地工具」进入。 */
@Serializable
data object LocalToolsRoute : NavKey

/** 本地工具集详情页（按工具组 id 打开，列出该组工具 + 可编辑「给模型的描述」）。 */
@Serializable
data class LocalToolsDetailRoute(val groupId: String) : NavKey

/** Hanime1 工具设置页（Cookie 等工具级配置）：从本地工具 → Hanime1 详情右上角设置进入。 */
@Serializable
data object HanimeSettingsRoute : NavKey

/** MCP 服务器管理页：从设置「功能配置 → MCP」进入。 */
@Serializable
data object McpServersRoute : NavKey

/** MCP 服务器编辑页（配置 / 工具两 tab）：点列表条目进入。 */
@Serializable
data class McpServerDetailRoute(val serverId: String) : NavKey

/**
 * 助手·本地工具开关页：助手详情「功能配置 → 工具」直达（纯开关页，无页签）。
 * 与 [AssistantMcpToolsRoute] 成对；取代旧 AssistantToolsRoute 页签合一页（弹窗本身就是页签，页内页签冗余已退役）。
 */
@Serializable
data class AssistantLocalToolsRoute(val assistantId: String) : NavKey

/** 助手·MCP 工具开关页：只列启用 server 的勾选页，与 [AssistantLocalToolsRoute] 成对（语义见其 KDoc）。 */
@Serializable
data class AssistantMcpToolsRoute(val assistantId: String) : NavKey

// 退役：会话级两个整页路由（SessionLocalToolsRoute / SessionMcpToolsRoute）——
// 入口已并入聊天配置弹窗「工具」详情页（页内底部两页签，默认本地工具），
// 内容件 `SessionLocalToolsBody` / `SessionMcpToolsBody` 由 app 薄壳以 slot 注入（禁止 feature 互依赖）。
// 删除即裁掉一条死导航：`backStack.add(SessionLocalToolsRoute)` 全仓已无调用点。