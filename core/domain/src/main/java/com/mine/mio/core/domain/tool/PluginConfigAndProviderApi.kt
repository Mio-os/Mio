package com.mine.mio.core.domain.tool

import kotlinx.serialization.Serializable

@Serializable
data class PluginUserProfileDto(
    val name: String = "",
    val avatar: String = "",
    val persona: String = "",
)

@Serializable
data class PluginSelectionDto(
    val modelId: String = "",
    val assistantId: String = "",
    val sessionId: String = "",
)

@Serializable
data class PluginGlobalConfigDto(
    val chatModelId: String = "",
    val presetId: String = "",
    val workenvId: String = "",
    val knowledgeBaseId: String = "",
    val localTools: List<String> = emptyList(),
)

@Serializable
data class PluginThemeDto(
    val colorMode: String = "",
    val themeId: String = "",
    val dynamicColor: Boolean = false,
)

@Serializable
data class PluginUsageStatsDto(
    val todayTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val todayMessages: Long = 0L,
    val totalMessages: Long = 0L,
)

@Serializable
data class PluginStorageStatsDto(
    val textBytes: Long = 0L,
    val imageBytes: Long = 0L,
    val documentBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val textCharCount: Long = 0L,
    val imageCount: Int = 0,
    val documentCount: Int = 0,
)

@Serializable
data class PluginBackgroundJobDto(
    val id: String,
    val kind: String,
    val title: String,
    val state: String,
    val sessionId: String? = null,
    val startedAt: Long = 0L,
    val finishedAt: Long? = null,
    val summary: String = "",
    val error: String? = null,
)

// 第三级高敏数据 DTO（providers.read/write）：诚实返回完整端点与明文 apiKey。
@Serializable
data class PluginProviderDto(
    val id: String = "",
    val name: String,
    val type: String = "OpenAI",
    val baseUrl: String = "",
    val apiKey: String = "",
    val path: String = "",
    val enabled: Boolean = true,
    val thinkingPassback: Boolean = true,
)

@Serializable
data class PluginModelWriteDto(
    val id: String = "",
    val wireId: String,
    val name: String = "",
    val providerId: String,
    val type: String = "CHAT",
    val contextTokens: Int = 0,
)

// 第三级高敏数据 DTO（mcp.read/write）：诚实返回完整 URL 与自定义请求头 JSON。
@Serializable
data class PluginMcpServerDto(
    val id: String = "",
    val name: String,
    val transport: String = "HTTP",
    val url: String = "",
    val command: String = "",
    val args: List<String> = emptyList(),
    val headersJson: String = "",
    val enabled: Boolean = true,
)

// Batch C 宿主端口：用户配置、统计作业、模型服务商（含明文凭据）与 MCP 服务器。
interface PluginConfigAndProviderApi {
    suspend fun getUserProfile(): PluginUserProfileDto
    suspend fun getGlobalConfig(): PluginGlobalConfigDto
    suspend fun getSelection(): PluginSelectionDto
    suspend fun getTheme(): PluginThemeDto
    suspend fun updateUserProfile(patch: PluginUserProfileDto): PluginUserProfileDto
    suspend fun updateGlobalConfig(patch: PluginGlobalConfigDto): PluginGlobalConfigDto
    suspend fun updateSelection(patch: PluginSelectionDto): PluginSelectionDto

    suspend fun getUsageStats(): PluginUsageStatsDto
    suspend fun getStorageStats(): PluginStorageStatsDto
    suspend fun listBackgroundJobs(): List<PluginBackgroundJobDto>

    suspend fun listProviders(): List<PluginProviderDto>
    suspend fun getProvider(id: String): PluginProviderDto?
    suspend fun upsertProvider(dto: PluginProviderDto): PluginProviderDto
    suspend fun deleteProvider(id: String): Boolean
    suspend fun upsertModel(dto: PluginModelWriteDto): PluginModelSummary
    suspend fun deleteModel(id: String): Boolean

    suspend fun listMcpServers(): List<PluginMcpServerDto>
    suspend fun getMcpServer(id: String): PluginMcpServerDto?
    suspend fun upsertMcpServer(dto: PluginMcpServerDto): PluginMcpServerDto
    suspend fun deleteMcpServer(id: String): Boolean
}
