package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.domain.repository.NetworkLogRepository
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.domain.tool.PluginBackupEstimateDto
import com.mine.mio.core.domain.tool.PluginBackupExportResultDto
import com.mine.mio.core.domain.tool.PluginBackupSectionDto
import com.mine.mio.core.domain.tool.PluginHostPlatformBridge
import com.mine.mio.core.domain.tool.PluginMobileStatusDto
import com.mine.mio.core.domain.tool.PluginNetworkLogDto
import com.mine.mio.core.domain.tool.PluginOrphanCategoryDto
import com.mine.mio.core.domain.tool.PluginOrphanCleanResultDto
import com.mine.mio.core.domain.tool.PluginOrphanReportDto
import com.mine.mio.core.domain.tool.PluginPetSettingsDto
import com.mine.mio.core.domain.tool.PluginSystemApi
import com.mine.mio.core.domain.tool.PluginSystemPermissionsDto
import com.mine.mio.core.model.DataBackupResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

// Batch D 宿主实现（core:runtime）：直连备份、孤儿清理、网络抓包/日志，设备/桌宠状态经 PluginHostPlatformBridge 委派宿主机壳。
class PluginSystemApiImpl(
    private val backup: DataBackupRepository,
    private val backupDir: File,
    private val storageCleaner: StorageCleanerRepository,
    private val networkLogs: NetworkLogRepository,
    private val platformBridge: PluginHostPlatformBridge = PluginHostPlatformBridge.Headless,
    private val logcatReader: (Int) -> List<String> = ::readDefaultLogcat,
) : PluginSystemApi {

    override suspend fun estimateBackup(): PluginBackupEstimateDto {
        val est = backup.estimate()
        return PluginBackupEstimateDto(
            totalBytes = est.totalBytes,
            sections = est.sections.map { PluginBackupSectionDto(it.name, it.bytes, it.fileCount) },
        )
    }

    override suspend fun exportBackup(fileName: String?, passphrase: String?): PluginBackupExportResultDto =
        withContext(Dispatchers.IO) {
            val safeName = fileName?.trim()?.replace(Regex("[^a-zA-Z0-9._-]"), "_")?.takeIf { it.isNotBlank() }
                ?: "mio-backup-${System.currentTimeMillis()}.mcb"
            val finalName = if (safeName.endsWith(".mcb", ignoreCase = true)) safeName else "$safeName.mcb"
            backupDir.mkdirs()
            val outFile = File(backupDir, finalName)
            val pass = passphrase?.takeIf { it.isNotBlank() }
            val result = outFile.outputStream().use { os -> backup.exportTo(os, pass) {} }
            when (result) {
                is DataBackupResult.Exported -> PluginBackupExportResultDto(
                    ok = true,
                    path = outFile.absolutePath,
                    totalBytes = result.bytes,
                    encrypted = pass != null,
                )
                is DataBackupResult.Failed -> {
                    outFile.delete()
                    PluginBackupExportResultDto(ok = false, message = result.message)
                }
                is DataBackupResult.NeedsRestart -> PluginBackupExportResultDto(
                    ok = true,
                    path = outFile.absolutePath,
                    message = result.message.orEmpty(),
                )
            }
        }

    override suspend fun scanOrphans(): PluginOrphanReportDto {
        val report = storageCleaner.scanOrphans()
        return PluginOrphanReportDto(
            totalCount = report.totalCount,
            totalBytes = report.totalBytes,
            scannedAt = report.scannedAt,
            categories = report.categories.map {
                PluginOrphanCategoryDto(it.category.name.lowercase(), it.category.title, it.itemCount, it.bytes)
            },
        )
    }

    override suspend fun cleanOrphans(categories: List<String>): PluginOrphanCleanResultDto {
        val resolved = if (categories.isEmpty()) {
            OrphanCategory.entries.toSet()
        } else {
            categories.mapNotNull { key ->
                OrphanCategory.entries.firstOrNull { it.name.equals(key.trim(), ignoreCase = true) }
            }.toSet()
        }
        val res = storageCleaner.cleanOrphans(resolved)
        return PluginOrphanCleanResultDto(res.deletedItems, res.freedBytes)
    }

    override suspend fun listNetworkLogs(limit: Int): List<PluginNetworkLogDto> =
        networkLogs.entries.first().take(limit.coerceIn(1, 200)).map { e ->
            PluginNetworkLogDto(
                id = e.id,
                timestamp = e.timestamp,
                method = e.method,
                url = e.url,
                responseCode = e.responseCode,
                durationMs = e.durationMs,
                requestHeaders = e.requestHeaders,
                responseHeaders = e.responseHeaders,
                responseBody = e.responseBody,
                error = e.error,
            )
        }

    override suspend fun clearNetworkLogs(): Boolean {
        networkLogs.clear()
        return true
    }

    override suspend fun readRecentLogcat(limit: Int): List<String> = withContext(Dispatchers.IO) {
        logcatReader(limit.coerceIn(1, 500))
    }

    override suspend fun getSystemPermissions(): PluginSystemPermissionsDto =
        platformBridge.getSystemPermissions()

    override suspend fun getMobileStatus(): PluginMobileStatusDto =
        platformBridge.getMobileStatus()

    override suspend fun getPetSettings(): PluginPetSettingsDto =
        platformBridge.getPetSettings()

    override suspend fun updatePetSettings(patch: PluginPetSettingsDto): PluginPetSettingsDto =
        platformBridge.updatePetSettings(patch)

    companion object {
        private fun readDefaultLogcat(limit: Int): List<String> = runCatching {
            val proc = ProcessBuilder("logcat", "-d", "-t", limit.toString(), "-v", "time")
                .redirectErrorStream(true)
                .start()
            try {
                proc.inputStream.bufferedReader().useLines { it.take(limit).toList() }
            } finally {
                proc.destroy()
            }
        }.getOrDefault(emptyList())
    }
}
