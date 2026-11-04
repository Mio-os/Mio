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
 * #67：勾选语义 = **常驻**——勾 = 进上下文，不勾 = 沉池子靠 search_tools 揭示（不再是废掉）；
 * 助手·MCP 姊妹页已退役（助手/会话不承载 MCP 配置，准入 = MCP 管理页 server 开关）。
 */
@Serializable
data class AssistantLocalToolsRoute(val assistantId: String) : NavKey

// 退役：会话级两个整页路由（SessionLocalToolsRoute / SessionMcpToolsRoute）——
// 入口已并入聊天配置弹窗「工具」详情页（页内底部页签），内容件由 app 薄壳以 slot 注入（禁止 feature 互依赖）。
// #67：助手·MCP 工具开关页（AssistantMcpToolsRoute）退役——MCP 准入 = server.enabled 全局开关。