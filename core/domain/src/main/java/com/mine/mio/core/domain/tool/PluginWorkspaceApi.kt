package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.FlowGraph
import kotlinx.serialization.Serializable

@Serializable
data class PluginWorkEnvSummary(
    val id: String,
    val name: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
data class PluginWorkEnvFileEntryDto(
    val name: String,
    val relPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val lastModified: Long = 0L,
)

@Serializable
data class PluginWorkEnvFileTextDto(
    val text: String,
    val truncated: Boolean = false,
    val totalBytes: Long = 0L,
    val binary: Boolean = false,
    val encoding: String = "UTF-8",
)

@Serializable
data class PluginFlowExecutionSummary(
    val runId: String,
    val flowId: String,
    val flowName: String,
    val sessionId: String,
    val status: String,
    val startedAt: Long = 0L,
    val finishedAt: Long? = null,
    val error: String? = null,
)

@Serializable
data class PluginAutomationTaskDto(
    val id: String = "",
    val title: String,
    val kind: String = "user",
    val enabled: Boolean = true,
    val anchorType: String = "GLOBAL",
    val anchorId: String = "",
    val execution: String = "child",
    val modelId: String = "",
    val presetId: String = "",
    val action: String = "prompt",
    val recurring: Boolean = true,
    val runCount: Int = 0,
    val lastRunAt: Long? = null,
    val nextFireAt: Long? = null,
)

@Serializable
data class PluginSkillSummaryDto(
    val name: String,
    val description: String = "",
    val fileCount: Int = 0,
    val hasSkillMd: Boolean = false,
    val bundled: Boolean = false,
    val sourceLabel: String = "",
)

// Batch B 宿主端口：工作环境、流程、自动化、技能与会话分叉。
interface PluginWorkspaceApi {
    suspend fun listWorkEnvs(): List<PluginWorkEnvSummary>
    suspend fun listWorkEnvFiles(envId: String, relPath: String = ""): List<PluginWorkEnvFileEntryDto>?
    suspend fun readWorkEnvText(envId: String, relPath: String): PluginWorkEnvFileTextDto?
    suspend fun createWorkEnv(name: String): PluginWorkEnvSummary
    suspend fun writeWorkEnvText(envId: String, relPath: String, content: String): Boolean
    suspend fun deleteWorkEnvFile(envId: String, relPath: String): Boolean

    suspend fun listFlows(): List<FlowGraph>
    suspend fun getFlow(id: String): FlowGraph?
    suspend fun saveFlow(graph: FlowGraph): FlowGraph
    suspend fun deleteFlow(id: String): Boolean
    suspend fun listFlowExecutions(sessionId: String): List<PluginFlowExecutionSummary>

    suspend fun listAutomations(): List<PluginAutomationTaskDto>
    suspend fun getAutomation(id: String): PluginAutomationTaskDto?
    suspend fun upsertAutomation(task: PluginAutomationTaskDto): PluginAutomationTaskDto
    suspend fun deleteAutomation(id: String): Boolean
    suspend fun triggerAutomation(taskId: String, sessionId: String): String

    suspend fun listSkills(): List<PluginSkillSummaryDto>
    suspend fun readSkill(name: String, relPath: String = "SKILL.md"): String?
    suspend fun writeSkill(name: String, relPath: String = "SKILL.md", content: String): Boolean
    suspend fun deleteSkill(name: String): Boolean

    suspend fun forkSession(sourceSessionId: String): PluginSessionSummary?
}
