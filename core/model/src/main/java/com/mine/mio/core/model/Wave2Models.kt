package com.mine.mio.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// Wave 1 / Wave 2 跨端共享数据模型（工作区零信任钩子、MCP 扩展、统一技能目录与 Shadow-Git 快照）。

@Serializable
data class WorkspaceHookRule(
    val event: String,
    val command: String,
    val matcher: String? = null,
    val timeoutSeconds: Long = 15,
)

@Serializable
data class WorkspaceHooksStatus(
    val workspaceId: String = "",
    val exists: Boolean = false,
    val trusted: Boolean = false,
    val sha256: String? = null,
    val trustedSha256: String? = null,
    val hooks: List<WorkspaceHookRule> = emptyList(),
    val parseError: String? = null,
) {
    val isTampered: Boolean
        get() = !trusted && !trustedSha256.isNullOrBlank() && !sha256.isNullOrBlank() && trustedSha256 != sha256
}

@Serializable
data class ProjectSkillStatus(
    val name: String = "",
    val relPath: String = "",
    val dirRelPath: String = "",
    val description: String = "",
    val trusted: Boolean = false,
    val tampered: Boolean = false,
    val sha256: String = "",
    val trustedSha256: String? = null,
    val allowedTools: List<String> = emptyList(),
    val auxiliaryFiles: List<String> = emptyList(),
    val sizeBytes: Long = 0L,
    val contentPreview: String = "",
    val contentTruncated: Boolean = false,
) {
    val isTampered: Boolean
        get() = tampered || (!trusted && !trustedSha256.isNullOrBlank() && sha256.isNotBlank() && trustedSha256 != sha256)
}

@Serializable
data class ProjectSkillFileContent(
    val file: String = "",
    val content: String = "",
    val sizeBytes: Long = 0L,
    val sha256: String = "",
)

@Serializable
data class McpPromptArgument(
    val name: String,
    val description: String? = null,
    val required: Boolean = false,
)

@Serializable
data class McpPromptInfo(
    val name: String,
    val description: String? = null,
    val arguments: List<McpPromptArgument> = emptyList(),
)

@Serializable
data class McpPromptMessage(
    val role: String,
    val content: JsonElement,
)

@Serializable
data class McpPromptResult(
    val description: String? = null,
    val messages: List<McpPromptMessage> = emptyList(),
)

@Serializable
data class McpResourceInfo(
    val uri: String,
    val name: String,
    val description: String? = null,
    val mimeType: String? = null,
)

@Serializable
data class McpSkillFileInfo(
    val path: String,
    val sha256: String? = null,
    val size: Long? = null,
    val mimeType: String? = null,
)

@Serializable
data class McpSkillInfo(
    val uri: String,
    val name: String,
    val description: String = "",
    val frontmatter: JsonObject = JsonObject(emptyMap()),
    val files: List<McpSkillFileInfo> = emptyList(),
)

@Serializable
data class McpSkillListPage(
    val skills: List<McpSkillInfo> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class McpReadSkillFileResult(
    val uri: String,
    val text: String,
    val sha256: String,
    val verified: Boolean,
)

@Serializable
data class UnifiedSkillItem(
    val uri: String,
    val source: String,
    val name: String,
    val description: String = "",
    val groupOrServer: String? = null,
    val toolNames: List<String> = emptyList(),
)

@Serializable
data class WorkspaceCheckpoint(
    val id: String,
    val sessionId: String,
    val workspaceId: String,
    val workspaceRoot: String,
    val runId: String? = null,
    val step: Int = 0,
    val triggerTool: String = "",
    val label: String = "",
    val commitHash: String = "",
    val treeHash: String = "",
    val fileCount: Int = 0,
    val createdAt: Long = 0L,
)

@Serializable
data class RestoreCheckpointResult(
    val restoredCheckpointId: String,
    val safetyCheckpointId: String,
    val restoredFiles: Int = 0,
    val removedFiles: Int = 0,
)

/** 将 `/api/v1/info` 下发的 `sandboxBackend` 转为可读中文名称。 */
fun formatSandboxBackendLabel(backend: String?): String = when (backend?.trim()?.lowercase()) {
    "windows-appcontainer" -> "Windows AppContainer"
    "windows-low-il" -> "Windows 低权限令牌"
    "linux-bwrap" -> "Linux Bubblewrap"
    "linux-landlock" -> "Linux Landlock LSM"
    "macos-seatbelt" -> "macOS Seatbelt"
    "android-proot" -> "Android PRoot"
    null, "" -> "未检测到沙箱底座"
    else -> backend.trim()
}
