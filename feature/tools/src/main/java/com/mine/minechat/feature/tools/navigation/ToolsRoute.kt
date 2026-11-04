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
 * 助手·工具绑定页（#67）：助手级运行资源绑定（知识库 / 工作环境 / 生图模型），助手详情「功能配置」直达。
 * 工具开关已全局化（池子），本页只管绑定三件。
 */
@Serializable
data class AssistantToolBindingsRoute(val assistantId: String) : NavKey

// #67 工具按需暴露：助手·本地工具 / 助手·MCP 两开关路由（AssistantLocalToolsRoute /
// AssistantMcpToolsRoute）与会话版两路由、会话工具 slot 一并退役——工具配置全局化
// （准入/常驻开关在 设置 → 工具集合），助手与会话不再承载任何工具勾选
// （Assistant/SessionConfig 四工具字段成死列，不再被消费）。