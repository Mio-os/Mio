package com.mine.mio.core.server.api

import com.mine.mio.core.model.McpAppUiMeta
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.model.SessionConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// 后台任务中心快照（Shell / MCP / Media 统一作业）
@Serializable
data class JobArtifactDto(
    val kind: String,
    val uri: String,
    val label: String = "",
)

@Serializable
data class BackgroundJobSnapshotDto(
    val id: String,
    val envId: String = "",
    val command: String = "",
    val state: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val exit: Int? = null,
    val error: String? = null,
    val kind: String = "SHELL",
    val title: String = command,
    val sessionId: String? = null,
    val summary: String = "",
    val artifacts: List<JobArtifactDto> = emptyList(),
    val cancelAction: String = "CANCEL",
)

@Serializable
data class JobOutputResponseDto(
    val output: String = "",
)

// 运行中的后台自动化 Run 摘要
@Serializable
data class ActiveBackgroundRunDto(
    val runId: String,
    val sessionId: String,
    val title: String,
    val startedAt: Long,
)

// 节点级用户资料（名称 / 人设 / 头像版本签名）
@Serializable
data class UserProfileDto(
    val name: String,
    val persona: String = "",
    val avatarVersion: String = "",
    val hasAvatar: Boolean = false,
)

@Serializable
data class UserProfilePatchDto(
    val name: String? = null,
    val persona: String? = null,
    val clearAvatar: Boolean = false,
)

// 节点级云端背景配置与双槽壁纸版本摘要
@Serializable
data class NodeBackgroundDto(
    val mode: String = "solid",
    val solidColor: String = "",
    val gradientId: String = "aurora",
    val imageOpacity: Float = 0.32f,
    val showOnLockScreen: Boolean = false,
    val hasLandscape: Boolean = false,
    val landscapeVersion: String = "",
    val hasPortrait: Boolean = false,
    val portraitVersion: String = "",
    val updatedAt: Long = 0L,
)

@Serializable
data class NodeBackgroundPatchDto(
    val mode: String? = null,
    val solidColor: String? = null,
    val gradientId: String? = null,
    val imageOpacity: Float? = null,
    val showOnLockScreen: Boolean? = null,
    val clearLandscape: Boolean = false,
    val clearPortrait: Boolean = false,
)

// 工具目录只读元数据快照
@Serializable
data class ToolDefinitionDto(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val source: String,
    val group: String = "",
    val approval: String = "ALLOW",
    val access: String = "UNKNOWN",
    val executionMode: String = "AUTO",
    val timeoutMs: Long? = null,
    val mcpUi: McpAppUiMeta? = null,
    val requiresInteractionHost: Boolean = false,
    val hiddenFromModelCatalog: Boolean = false,
)

// Vercel Gateway 远端测试代理
@Serializable
data class VercelGatewayRequestDto(
    val query: String? = null,
    val url: String? = null,
)

@Serializable
data class VercelGatewayResponseDto(
    val ok: Boolean,
    val text: String = "",
    val sourceUrls: List<String> = emptyList(),
    val failure: String? = null,
)

// 会话工作区权限环境与工作区文档/技能只读摘要
@Serializable
data class PermissionEnvironmentDto(
    val workspaceId: String = "",
    val storage: String = "NONE",
    val externalPath: String = "",
    val nativeShell: Boolean = false,
    val bindingId: String = "",
    val workspacePath: String = "",
)

@Serializable
data class WorkspaceSourcesRequestDto(
    val sessionId: String = "",
    val config: SessionConfig = SessionConfig(),
)

@Serializable
data class WorkspaceInstructionEntryDto(
    val path: String,
    val enabled: Boolean,
)

@Serializable
data class WorkspaceNoticeDto(
    val path: String,
    val reason: String,
)

@Serializable
data class WorkspaceSourcesResponseDto(
    val available: Boolean = true,
    val instructions: List<WorkspaceInstructionEntryDto> = emptyList(),
    val skills: List<String> = emptyList(),
    val notices: List<WorkspaceNoticeDto> = emptyList(),
)

// MCP 运行时探测、资源/应用工具调用与 OAuth 2.1 协调
@Serializable
data class McpServerStatusDto(
    val protocolVersion: String? = null,
    val mode: String? = null,
    val serverName: String? = null,
    val supportsTasks: Boolean = false,
    val authRequired: Boolean = false,
    val authChallenge: String? = null,
    val errorMessage: String? = null,
)

@Serializable
data class McpRuntimeSnapshotDto(
    val connectionStates: Map<String, String> = emptyMap(),
    val serverStatuses: Map<String, McpServerStatusDto> = emptyMap(),
    val cachedToolCounts: Map<String, Int> = emptyMap(),
    val cachedTools: List<ToolDefinitionDto> = emptyList(),
)

@Serializable
data class McpServerActionDto(
    val server: McpServer,
)

@Serializable
data class McpAppResourceDto(
    val uri: String,
    val html: String,
    val mimeType: String = "text/html;profile=mcp-app",
    val connectDomains: Set<String> = emptySet(),
    val resourceDomains: Set<String> = emptySet(),
)

@Serializable
data class McpReadResourceDto(
    val server: McpServer,
    val uri: String,
)

@Serializable
data class McpCallAppToolDto(
    val server: McpServer,
    val name: String,
    val arguments: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class McpCallAppToolResponseDto(
    val result: JsonElement,
)

@Serializable
data class McpOAuthStateDto(
    val authorizedServerIds: Set<String> = emptySet(),
)

@Serializable
data class McpOAuthStartRequestDto(
    val server: McpServer,
    val wwwAuthenticate: String? = null,
)

@Serializable
data class McpOAuthStartResponseDto(
    val authorizeUrl: String,
)

@Serializable
data class McpOAuthCallbackRequestDto(
    val uri: String,
)

@Serializable
data class McpOAuthCallbackResponseDto(
    val handled: Boolean,
    val serverId: String? = null,
    val success: Boolean = false,
    val errorMessage: String? = null,
)

// Wave 1 / Wave 2 请求载荷（工作区钩子信任 + MCP Prompts / SEP-2640 Skills）
@Serializable
data class TrustWorkspaceHooksRequestDto(
    val sha256: String? = null,
)

@Serializable
data class TrustProjectSkillRequestDto(
    val path: String,
    val sha256: String? = null,
)

@Serializable
data class RevokeProjectSkillRequestDto(
    val path: String,
)

@Serializable
data class TrustProjectSkillResponseDto(
    val ok: Boolean = false,
    val path: String = "",
    val sha256: String = "",
    val status: ProjectSkillStatus? = null,
)

@Serializable
data class McpGetPromptRequestDto(
    val server: McpServer,
    val name: String,
    val arguments: Map<String, String> = emptyMap(),
)

@Serializable
data class McpListSkillsRequestDto(
    val server: McpServer,
    val cursor: String? = null,
)

@Serializable
data class McpGetSkillRequestDto(
    val server: McpServer,
    val uri: String,
)

@Serializable
data class McpReadSkillFileRequestDto(
    val server: McpServer,
    val uri: String,
    val expectedSha256: String? = null,
)
