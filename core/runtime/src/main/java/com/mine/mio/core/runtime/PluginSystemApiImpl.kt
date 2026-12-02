package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.repository.NetworkLogRepository
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.domain.repository.PetSettingsRepository
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import com.mine.mio.core.domain.tool.PluginBackupEstimateDto
import com.mine.mio.core.domain.tool.PluginBackupExportResultDto
import com.mine.mio.core.domain.tool.PluginBackupSectionDto
import com.mine.mio.core.domain.tool.PluginMobileStatusDto
import com.mine.mio.core.domain.tool.PluginNetworkLogDto
import com.mine.mio.core.domain.tool.PluginOrphanCategoryDto
import com.mine.mio.core.domain.tool.PluginOrphanCleanResultDto
import com.mine.mio.core.domain.tool.PluginOrphanReportDto
import com.mine.mio.core.domain.tool.PluginPetSettingsDto
import com.mine.mio.core.domain.tool.PluginSystemApi
import com.mine.mio.core.domain.tool.PluginSystemPermissionsDto
import com.mine.mio.core.model.DataBackupResult
import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.PetSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

// Batch D 宿主实现（core:runtime）：直连备份、孤儿清理、网络抓包/日志与系统权限/Mobile/桌宠仓库。
class PluginSystemApiImpl(
    private val backup: DataBackupRepository,
    private val backupDir: File,
    private val storageCleaner: StorageCleanerRepository,
    private val networkLogs: NetworkLogRepository,
    private val systemPermissions: SystemPermissionGateway,
    private val mobileStatus: MobileStatusRepository,
    private val petSettings: PetSettingsRepository? = null,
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

    override suspend fun getSystemPermissions(): PluginSystemPermissionsDto {
        val s = systemPermissions.snapshot()
        return PluginSystemPermissionsDto(
            notificationAllowed = s.notificationAllowed,
            batteryOptimizationIgnored = s.batteryOptimizationIgnored,
            overlayGranted = s.overlayGranted,
            allFilesGranted = s.allFilesGranted,
            cameraGranted = s.cameraGranted,
            recordAudioGranted = s.recordAudioGranted,
            locationGranted = s.locationGranted,
            shizukuInstalled = s.shizukuInstalled,
        )
    }

    override suspend fun getMobileStatus(): PluginMobileStatusDto = PluginMobileStatusDto(
        accessibilityEnabled = mobileStatus.accessibilityEnabled.first(),
        captureReady = mobileStatus.captureReady.first(),
        adbState = mobileStatus.adbState.first().name.lowercase(),
    )

    override suspend fun getPetSettings(): PluginPetSettingsDto {
        val repo = petSettings ?: return PluginPetSettingsDto(
            assistantId = null, sessionId = null, modelPath = null,
            size = com.mine.mio.core.model.PetSettings().size.name.lowercase(),
            autoRoam = false, ttsProfileId = null, autoSpeak = false, showInApp = false, showOutsideApp = false,
        )
        val s = repo.settings.first()
        return PluginPetSettingsDto(
            assistantId = s.binding?.assistantId,
            sessionId = s.binding?.sessionId,
            modelPath = s.modelPath,
            size = s.size.name.lowercase(),
            autoRoam = s.autoRoam,
            ttsProfileId = s.speech.ttsProfileId,
            autoSpeak = s.speech.autoSpeak,
            showInApp = s.showInApp,
            showOutsideApp = s.showOutsideApp,
        )
    }

    override suspend fun updatePetSettings(patch: PluginPetSettingsDto): PluginPetSettingsDto {
        val repo = petSettings ?: throw UnsupportedOperationException("当前无头节点未启用桌宠设置")
        patch.assistantId?.trim()?.takeIf { it.isNotEmpty() }?.let { aid ->
            repo.bind(PetBinding(aid, patch.sessionId?.trim()?.ifBlank { null }))
        }
        patch.modelPath?.let { repo.selectModel(it.trim().ifBlank { null }) }
        PetSize.entries.firstOrNull { it.name.equals(patch.size.trim(), ignoreCase = true) }
            ?.let { repo.setSize(it) }
        repo.setAutoRoam(patch.autoRoam)
        patch.ttsProfileId?.let { repo.bindTts(it.trim().ifBlank { null }) }
        repo.setAutoSpeak(patch.autoSpeak)
        repo.setShowInApp(patch.showInApp)
        repo.setShowOutsideApp(patch.showOutsideApp)
        return getPetSettings()
    }

    companion object {
        private fun readDefaultLogcat(limit: Int): List<String> = runCatching {
            val proc = ProcessBuilder("logcat", "-d", "-t", limit.toString(), "-v", "time")
                .redirectErrorStream(true)
                .start()
            proc.inputStream.bufferedReader().useLines { it.take(limit).toList() }
        }.getOrDefault(emptyList())
    }
}
