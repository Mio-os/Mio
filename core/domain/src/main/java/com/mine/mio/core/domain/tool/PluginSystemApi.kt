package com.mine.mio.core.domain.tool

import kotlinx.serialization.Serializable

@Serializable
data class PluginBackupSectionDto(
    val name: String,
    val bytes: Long,
    val fileCount: Int,
)

@Serializable
data class PluginBackupEstimateDto(
    val totalBytes: Long,
    val sections: List<PluginBackupSectionDto> = emptyList(),
)

@Serializable
data class PluginBackupExportResultDto(
    val ok: Boolean,
    val path: String = "",
    val totalBytes: Long = 0L,
    val encrypted: Boolean = false,
    val message: String = "",
)

@Serializable
data class PluginOrphanCategoryDto(
    val key: String,
    val title: String,
    val itemCount: Int,
    val bytes: Long,
)

@Serializable
data class PluginOrphanReportDto(
    val totalCount: Int,
    val totalBytes: Long,
    val scannedAt: Long,
    val categories: List<PluginOrphanCategoryDto> = emptyList(),
)

@Serializable
data class PluginOrphanCleanResultDto(
    val deletedItems: Int,
    val freedBytes: Long,
)

@Serializable
data class PluginNetworkLogDto(
    val id: String,
    val timestamp: Long,
    val method: String,
    val url: String,
    val responseCode: Int? = null,
    val durationMs: Long? = null,
    val requestHeaders: Map<String, String> = emptyMap(),
    val responseHeaders: Map<String, String> = emptyMap(),
    val responseBody: String? = null,
    val error: String? = null,
)

@Serializable
data class PluginSystemPermissionsDto(
    val notificationAllowed: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val overlayGranted: Boolean = false,
    val allFilesGranted: Boolean = false,
    val cameraGranted: Boolean = false,
    val recordAudioGranted: Boolean = false,
    val locationGranted: Boolean = false,
    val shizukuInstalled: Boolean = false,
)

@Serializable
data class PluginMobileStatusDto(
    val accessibilityEnabled: Boolean = false,
    val captureReady: Boolean = false,
    val adbState: String = "unavailable",
)

@Serializable
data class PluginPetSettingsDto(
    val assistantId: String? = null,
    val sessionId: String? = null,
    val modelPath: String? = null,
    val size: String = "medium",
    val autoRoam: Boolean = true,
    val ttsProfileId: String? = null,
    val autoSpeak: Boolean = false,
    val showInApp: Boolean = true,
    val showOutsideApp: Boolean = false,
)

// Batch D 宿主端口（均为第三级强围栏权限）：备份、孤儿清理、调试抓包日志与设备/桌宠状态。
interface PluginSystemApi {
    suspend fun estimateBackup(): PluginBackupEstimateDto
    suspend fun exportBackup(fileName: String? = null, passphrase: String? = null): PluginBackupExportResultDto

    suspend fun scanOrphans(): PluginOrphanReportDto
    suspend fun cleanOrphans(categories: List<String> = emptyList()): PluginOrphanCleanResultDto

    suspend fun listNetworkLogs(limit: Int = 50): List<PluginNetworkLogDto>
    suspend fun clearNetworkLogs(): Boolean
    suspend fun readRecentLogcat(limit: Int = 200): List<String>

    suspend fun getSystemPermissions(): PluginSystemPermissionsDto
    suspend fun getMobileStatus(): PluginMobileStatusDto
    suspend fun getPetSettings(): PluginPetSettingsDto
    suspend fun updatePetSettings(patch: PluginPetSettingsDto): PluginPetSettingsDto
}
