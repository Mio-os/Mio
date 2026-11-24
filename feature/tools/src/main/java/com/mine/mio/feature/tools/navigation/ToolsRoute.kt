package com.mine.mio.feature.tools.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 「工具集合」页（本地工具 + MCP 合并，底部药丸两段）：设置「功能配置 → 工具集合」进入。
@Serializable
data object ToolsHubRoute : NavKey

// 本地工具列表页（按工具类型分区）：从设置「功能配置 → 本地工具」进入。
@Serializable
data object LocalToolsRoute : NavKey

// 本地工具集详情页（按工具组 id 打开，列出该组工具 + 可编辑「给模型的描述」）。
@Serializable
data class LocalToolsDetailRoute(val groupId: String) : NavKey

// Hanime1 工具设置页（Cookie 等工具级配置）：从本地工具 → Hanime1 详情右上角设置进入。
@Serializable
data object HanimeSettingsRoute : NavKey

@Serializable
data object VercelSettingsRoute : NavKey

@Serializable
data object WebSearchSettingsRoute : NavKey

@Serializable
data class WebSearchServiceRoute(
    val id: String? = null,
    val engine: com.mine.mio.core.model.WebSearchEngine? = null,
) : NavKey

// Mobile use 设置页（无障碍状态 + 后续工具级配置）：从本地工具 → Mobile use 详情右上角设置进入。
@Serializable
data object MobileSettingsRoute : NavKey

// MCP 服务器管理页：从设置「功能配置 → MCP」进入。
@Serializable
data object McpServersRoute : NavKey

// MCP 服务器编辑页（配置 / 工具两 tab）：点列表条目进入。
@Serializable
data class McpServerDetailRoute(val serverId: String) : NavKey

// 助手·本地工具开关页：助手详情「功能配置 → 工具」直达（纯开关页，无页签）。
// 勾 = 进上下文，不勾 = 沉池子靠 search_tools 揭示。
@Serializable
data class AssistantLocalToolsRoute(val assistantId: String) : NavKey

// 插件详情页（参数化单 entry：点插件条目直进，页内 = 运行开关 + 独立页入口 + 配置 + 工具清单 + 权限）。
@Serializable
data class PluginPageRoute(val pluginId: String) : NavKey

// 插件独立沙箱页（由插件 manifest.ui 声明，走 core:websandbox 离线容器与 mioApp.invoke 桥）。
@Serializable
data class PluginUiRoute(val pluginId: String) : NavKey
