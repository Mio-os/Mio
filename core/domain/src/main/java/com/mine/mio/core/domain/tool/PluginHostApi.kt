package com.mine.mio.core.domain.tool

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// 插件可见的会话摘要（脱敏纯数据，屏蔽内部 Room / 底层细节）。
@Serializable
data class PluginSessionSummary(
    val id: String,
    val title: String,
    val assistantId: String,
    val modelId: String? = null,
    val pinned: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
data class PluginCreateSessionInput(
    val assistantId: String? = null,
    val title: String = "",
    val modelId: String? = null,
)

@Serializable
data class PluginUpdateSessionInput(
    val title: String? = null,
    val modelId: String? = null,
)

@Serializable
data class PluginAssistantSummary(
    val id: String,
    val name: String,
    val description: String = "",
    val modelId: String = "",
    val presetId: String = "",
)

@Serializable
data class PluginAssistantConfigSummary(
    val chatModelId: String = "",
    val presetId: String = "",
    val workenvId: String = "",
    val knowledgeBaseId: String = "",
    val localTools: List<String> = emptyList(),
)

@Serializable
data class PluginCreateAssistantInput(
    val name: String,
    val description: String = "",
    val modelId: String = "",
    val presetId: String = "",
)

@Serializable
data class PluginUpdateAssistantInput(
    val name: String? = null,
    val description: String? = null,
    val modelId: String? = null,
    val presetId: String? = null,
)

// 模型摘要：严格脱敏，绝不暴露 Provider API Key 等敏感凭据。
@Serializable
data class PluginModelSummary(
    val id: String,
    val name: String,
    val providerId: String,
    val providerName: String = "",
    val wireId: String = "",
)

// 单条消息的完整分片投影（覆盖 text / thinking / tool / image / document / summary / deliverable / web_search / a2ui / mcp_app）。
@Serializable
data class PluginMessagePartDto(
    val type: String,
    val content: String = "",
    val url: String? = null,
    val fileName: String? = null,
    val name: String? = null,
    val arguments: String? = null,
    val toolCallId: String? = null,
    val running: Boolean? = null,
    val createdAt: Long? = null,
    val finishedAt: Long? = null,
    val foldedFromId: String? = null,
    val foldedToId: String? = null,
    val path: String? = null,
    val description: String? = null,
    val closed: Boolean? = null,
    val serverId: String? = null,
    val resourceUri: String? = null,
    val title: String? = null,
    val resultJson: String? = null,
    val meta: JsonObject? = null,
)

@Serializable
data class PluginMessageSummary(
    val id: String,
    val sessionId: String,
    val role: String,
    val text: String = "",
    val images: List<String> = emptyList(),
    val parts: List<PluginMessagePartDto> = emptyList(),
    val createdAt: Long = 0L,
)

@Serializable
data class PluginAppendMessageInput(
    val role: String = "user",
    val text: String = "",
    val images: List<String> = emptyList(),
)

@Serializable
data class PluginAgentSendInput(
    val text: String = "",
    val images: List<String> = emptyList(),
)

@Serializable
data class PluginAgentSendResult(
    val runId: String,
    val sessionId: String,
)

@Serializable
data class PluginAgentStatus(
    val running: Boolean,
    val runId: String? = null,
)

@Serializable
data class PluginAgentSteerInput(
    val text: String = "",
    val images: List<String> = emptyList(),
)

@Serializable
data class PluginAgentSteerResult(
    val queued: Boolean,
    val sessionId: String,
)

@Serializable
data class PluginAgentRegenerateResult(
    val started: Boolean,
    val runId: String? = null,
    val sessionId: String,
    val targetMessageId: String? = null,
)

@Serializable
data class PluginAgentCompactResult(
    val compacted: Boolean,
    val sessionId: String,
    val summary: String = "",
    val foldedCount: Int = 0,
    val reason: String? = null,
)

// 钩子/插件内轻量无会话模型补全请求与结果（P0-1：不暴露 API Key，继承取消与超时）。
@Serializable
data class PluginLlmMessage(
    val role: String,
    val content: String,
)

@Serializable
data class PluginLlmCompleteInput(
    val messages: List<PluginLlmMessage> = emptyList(),
    val prompt: String = "",
    val systemPrompt: String? = null,
    val modelId: String? = null,
    val temperature: Float? = null,
    val maxTokens: Int? = null,
    val timeoutMs: Long = 60_000L,
)

@Serializable
data class PluginLlmCompleteResult(
    val text: String,
    val reasoning: String = "",
    val modelId: String,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    val durationMs: Long = 0L,
)

// 钩子/插件内隔离 Agent 子任务请求与结果（P0-1：受嵌套深度/步数/工具最小权限/取消联动护栏保护）。
@Serializable
data class PluginAgentTaskInput(
    val prompt: String,
    val systemPrompt: String? = null,
    val modelId: String? = null,
    val maxSteps: Int = 6,
    val allowedTools: List<String> = emptyList(),
    val temperature: Float? = null,
    val maxTokens: Int? = null,
    val timeoutMs: Long = 60_000L,
)

@Serializable
data class PluginAgentTaskResult(
    val text: String,
    val steps: Int,
    val modelId: String,
    val toolCallsUsed: Int = 0,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    val durationMs: Long = 0L,
)

// Mio 内部宿主 API 统一端口（core:runtime 实现，core:plugin 按 manifest.permissions 门控暴露给 JS 沙箱）。
// 仅承载标准化领域能力，不替外部插件做任何具体业务决策。
interface PluginHostApi {
    val extended: PluginHostExtendedApi? get() = null
    val media: PluginMediaApi? get() = null
    val voice: PluginVoiceApi? get() = null
    val workspace: PluginWorkspaceApi? get() = null
    val configAndProviders: PluginConfigAndProviderApi? get() = null
    val system: PluginSystemApi? get() = null

    fun log(pluginId: String, level: String, message: String)

    suspend fun listSessions(assistantId: String? = null, limit: Int = 50): List<PluginSessionSummary>
    suspend fun getSession(sessionId: String): PluginSessionSummary?
    suspend fun getSessionConfig(sessionId: String): JsonObject? = null
    suspend fun createSession(input: PluginCreateSessionInput): PluginSessionSummary
    suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput): PluginSessionSummary
    suspend fun updateSessionConfig(sessionId: String, patch: JsonObject): JsonObject =
        throw UnsupportedOperationException("当前宿主未启用 mio.sessions.updateConfig")
    suspend fun deleteSession(sessionId: String): Boolean

    suspend fun listAssistants(): List<PluginAssistantSummary>
    suspend fun getAssistant(assistantId: String): PluginAssistantSummary?
    suspend fun getDefaultAssistant(): PluginAssistantSummary?
    suspend fun getAssistantConfig(assistantId: String): PluginAssistantConfigSummary?
    suspend fun createAssistant(input: PluginCreateAssistantInput): PluginAssistantSummary
    suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput): PluginAssistantSummary
    suspend fun deleteAssistant(assistantId: String): Boolean

    suspend fun listModels(): List<PluginModelSummary>
    suspend fun getDefaultModel(): PluginModelSummary?

    suspend fun listMessages(sessionId: String, limit: Int = 50, role: String? = null): List<PluginMessageSummary>
    suspend fun getMessage(sessionId: String, messageId: String): PluginMessageSummary?
    suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput): PluginMessageSummary
    suspend fun deleteMessage(sessionId: String, messageId: String): Boolean

    suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput): PluginAgentSendResult
    suspend fun stopAgent(sessionId: String): Boolean
    suspend fun agentStatus(sessionId: String): PluginAgentStatus
    suspend fun steerAgent(pluginId: String, sessionId: String, input: PluginAgentSteerInput): PluginAgentSteerResult =
        throw UnsupportedOperationException("当前宿主未启用 mio.agent.steer")
    suspend fun regenerateAgent(pluginId: String, sessionId: String, messageId: String? = null): PluginAgentRegenerateResult =
        throw UnsupportedOperationException("当前宿主未启用 mio.agent.regenerate")
    suspend fun compactSession(sessionId: String): PluginAgentCompactResult =
        throw UnsupportedOperationException("当前宿主未启用 mio.agent.compact")

    suspend fun llmComplete(pluginId: String, input: PluginLlmCompleteInput): PluginLlmCompleteResult =
        throw UnsupportedOperationException("当前宿主未启用 mio.llm.complete")

    suspend fun runAgentTask(
        pluginId: String,
        input: PluginAgentTaskInput,
        allowToolInvoke: Boolean = false,
    ): PluginAgentTaskResult = throw UnsupportedOperationException("当前宿主未启用 mio.agent.runTask")
}
