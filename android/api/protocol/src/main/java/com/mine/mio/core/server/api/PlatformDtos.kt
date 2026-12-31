package com.mine.mio.core.server.api

import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.model.session.SessionEvent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// P2.1: 远端模型目录、提供商测试连接与宿主机/容器 Linux 状态
@Serializable
data class RemoteModelsRequestDto(
    val provider: Provider,
    val forceRefresh: Boolean = false,
)

@Serializable
data class ProviderTestRequestDto(
    val provider: Provider,
    val modelId: String,
    val prompt: String = "ping",
    val maxTokens: Int = 16,
)

@Serializable
data class ProviderTestResponseDto(
    val ok: Boolean,
    val text: String = "",
    val error: String? = null,
)

@Serializable
data class ContainerRuntimeSnapshotDto(
    val defaultContainerUrl: String = "",
    val statuses: Map<String, ContainerRuntimeStatus> = emptyMap(),
    val installFailures: Map<String, String> = emptyMap(),
)

@Serializable
data class ContainerActionRequestDto(val url: String = "")

@Serializable
data class ContainerActionResponseDto(
    val error: String? = null,
    val accepted: Boolean = false,
    val path: String = "",
    val imageInfo: RootfsImageInfo? = null,
)

// P2.2: 孤儿存储清理与附件清扫

@Serializable
data class OrphanCategoryReportDto(
    val category: String,
    val itemCount: Int,
    val bytes: Long,
)

@Serializable
data class OrphanScanReportDto(
    val categories: List<OrphanCategoryReportDto> = emptyList(),
    val scannedAt: Long = 0L,
)

@Serializable
data class OrphanCleanRequestDto(
    val categories: List<String> = emptyList(),
)

@Serializable
data class OrphanCleanResultDto(
    val deletedItems: Int = 0,
    val freedBytes: Long = 0L,
)

@Serializable
data class SweepOrphansRequestDto(
    val keepYoungerThanMs: Long = 5 * 60 * 1000L,
)

@Serializable
data class SweepOrphansResponseDto(
    val deleted: Int = 0,
)

// P2.3: 工具配置写入、WebSearch、会话日志与插件管理
@Serializable
data class McpLongTaskToggleDto(
    val serverId: String,
    val enabled: Boolean,
)

@Serializable
data class McpOAuthTokenDto(
    val serverId: String,
    val tokenJson: String? = null,
)

@Serializable
data class WebSearchSaveDto(
    val service: WebSearchService,
    val creating: Boolean = false,
)

@Serializable
data class WebSearchToggleDto(
    val enabled: Boolean,
)

@Serializable
data class WebSearchExecuteDto(
    val connection: WebSearchConnection,
    val query: String,
    val limit: Int = 5,
)

@Serializable
data class IndexedSessionEventDto(
    val event: SessionEvent,
    val segment: Int,
    val offset: Long,
    val bytes: Int,
)

@Serializable
data class SessionLogPageRequestDto(
    val before: IndexedSessionEventDto? = null,
    val limit: Int = 100,
)

@Serializable
data class SessionLogDetailRequestDto(
    val entry: IndexedSessionEventDto,
)

@Serializable
data class PluginRiskReportDto(
    val tier: String = "TIER1_ROUTINE",
    val requiresSecondConfirm: Boolean = false,
    val warnings: List<String> = emptyList(),
)

@Serializable
data class InstalledPluginDto(
    val manifestJson: String,
    val script: String = "",
    val enabled: Boolean = true,
    val dirPath: String = "",
    val skillNames: List<String> = emptyList(),
    val uiEnabled: Boolean = true,
    val risk: PluginRiskReportDto? = null,
)

@Serializable
data class BrokenPluginDto(
    val id: String,
    val dirPath: String = "",
    val reason: String = "",
)

@Serializable
data class PluginListResponseDto(
    val plugins: List<InstalledPluginDto> = emptyList(),
    val broken: List<BrokenPluginDto> = emptyList(),
)

@Serializable
data class StagedPluginDto(
    val manifestJson: String,
    val stagingPath: String,
    val keepSource: Boolean = false,
    val skillNames: List<String> = emptyList(),
    val risk: PluginRiskReportDto? = null,
)

@Serializable
data class DevPluginDto(
    val manifestJson: String,
    val dirPath: String,
    val envName: String,
    val skillNames: List<String> = emptyList(),
)

@Serializable
data class PluginInstallRequestDto(
    val stagingPath: String,
    val existingToolNames: Set<String> = emptySet(),
    val removeSource: Boolean = true,
    val confirmHighRisk: Boolean? = null,
)

@Serializable
data class PluginStageCleanupDto(
    val stagingPath: String,
)

@Serializable
data class PluginToggleDto(
    val enabled: Boolean,
)

@Serializable
data class PluginConfigValueDto(
    val value: String,
)

@Serializable
data class PluginUiInvokeRequestDto(
    val args: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class PluginUiInvokeResponseDto(
    val result: JsonElement,
)

@Serializable
data class PluginRuntimeStatusDto(
    val pluginId: String,
    val state: String,
    val detail: String = "",
    val lastActivityAt: Long = 0L,
)
