package com.mine.minechat.feature.tools.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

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
 * 助手·本地工具开关页：聊天配置栏「工具」弹窗与助手详情入口直达（纯开关页，无页签）。
 * 与 [AssistantMcpToolsRoute] 成对；取代旧 AssistantToolsRoute 页签合一页（弹窗本身就是页签，页内页签冗余已退役）。
 */
@Serializable
data class AssistantLocalToolsRoute(val assistantId: String) : NavKey

/** 助手·MCP 工具开关页：只列启用 server 的勾选页，与 [AssistantLocalToolsRoute] 成对（语义见其 KDoc）。 */
@Serializable
data class AssistantMcpToolsRoute(val assistantId: String) : NavKey

/**
 * 会话·本地工具页（#54）：聊天配置面板「工具」两胶囊的**会话版**——读写当前会话 config 快照
 * （`SessionConfig.localTools` + 三软引用换绑），分流写（新聊天态直写助手出厂值）；
 * 页面复用助手版全套分区组件（数据面 = 会话快照 vs 助手页 = `of(assistant)` 出厂合成）。
 */
@Serializable
data object SessionLocalToolsRoute : NavKey

/** 会话·MCP 工具页（#54）：与 [SessionLocalToolsRoute] 成对，勾选写 `SessionConfig.enabledMcpTools`。 */
@Serializable
data object SessionMcpToolsRoute : NavKey