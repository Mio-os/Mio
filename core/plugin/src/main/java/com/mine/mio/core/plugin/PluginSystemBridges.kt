package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginBackupEstimateDto
import com.mine.mio.core.domain.tool.PluginBackupExportResultDto
import com.mine.mio.core.domain.tool.PluginMobileStatusDto
import com.mine.mio.core.domain.tool.PluginNetworkLogDto
import com.mine.mio.core.domain.tool.PluginOrphanCleanResultDto
import com.mine.mio.core.domain.tool.PluginOrphanReportDto
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPetSettingsDto
import com.mine.mio.core.domain.tool.PluginSystemApi
import com.mine.mio.core.domain.tool.PluginSystemPermissionsDto
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

// Batch D 权限门控桥（backup.manage / storage.clean / debug.read / device.control）。
internal object PluginSystemBridges {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val strList = ListSerializer(String.serializer())

    @Serializable
    private data class BackupExportArgs(val fileName: String? = null, val passphrase: String? = null)

    fun forPlugin(manifest: PluginManifest, api: PluginSystemApi?): Map<String, PluginBridge> {
        if (api == null) return emptyMap()
        val perms = manifest.permissions.toSet()
        return buildMap {
            if (PluginPermission.BACKUP_MANAGE.key in perms) {
                put("__mio_backup_summary", PluginBridge {
                    json.encodeToString(PluginBackupEstimateDto.serializer(), runBlocking { api.estimateBackup() })
                })
                put("__mio_backup_export", PluginBridge { args ->
                    val raw = args.getOrNull(0).orEmpty()
                    val req = if (raw.isBlank() || raw == "undefined") BackupExportArgs() else runCatching {
                        json.decodeFromString(BackupExportArgs.serializer(), raw)
                    }.getOrElse { throw PluginException("mio.backup.export 参数非法：${it.message}") }
                    json.encodeToString(PluginBackupExportResultDto.serializer(), runBlocking { api.exportBackup(req.fileName, req.passphrase) })
                })
            }
            if (PluginPermission.STORAGE_CLEAN.key in perms) {
                put("__mio_storage_scan", PluginBridge {
                    json.encodeToString(PluginOrphanReportDto.serializer(), runBlocking { api.scanOrphans() })
                })
                put("__mio_storage_clean", PluginBridge { args ->
                    val raw = args.getOrNull(0).orEmpty()
                    val cats = if (raw.isBlank() || raw == "undefined" || raw == "null") emptyList() else runCatching {
                        json.decodeFromString(strList, raw)
                    }.getOrElse { throw PluginException("mio.storage.cleanOrphans 参数须为分类名数组") }
                    json.encodeToString(PluginOrphanCleanResultDto.serializer(), runBlocking { api.cleanOrphans(cats) })
                })
            }
            if (PluginPermission.DEBUG_READ.key in perms) {
                put("__mio_debug_netlogs", PluginBridge { args ->
                    val limit = args.getOrNull(0)?.toIntOrNull()?.coerceIn(1, 200) ?: 50
                    json.encodeToString(ListSerializer(PluginNetworkLogDto.serializer()), runBlocking { api.listNetworkLogs(limit) })
                })
                put("__mio_debug_clear_netlogs", PluginBridge {
                    if (runBlocking { api.clearNetworkLogs() }) "true" else "false"
                })
                put("__mio_debug_logcat", PluginBridge { args ->
                    val limit = args.getOrNull(0)?.toIntOrNull()?.coerceIn(1, 500) ?: 200
                    json.encodeToString(strList, runBlocking { api.readRecentLogcat(limit) })
                })
            }
            if (PluginPermission.DEVICE_CONTROL.key in perms) {
                put("__mio_device_permissions", PluginBridge {
                    json.encodeToString(PluginSystemPermissionsDto.serializer(), runBlocking { api.getSystemPermissions() })
                })
                put("__mio_device_mobile", PluginBridge {
                    json.encodeToString(PluginMobileStatusDto.serializer(), runBlocking { api.getMobileStatus() })
                })
                put("__mio_device_pet", PluginBridge {
                    json.encodeToString(PluginPetSettingsDto.serializer(), runBlocking { api.getPetSettings() })
                })
                put("__mio_device_update_pet", PluginBridge { args ->
                    val raw = args.getOrNull(0).orEmpty()
                    val patch = runCatching { json.decodeFromString(PluginPetSettingsDto.serializer(), raw) }
                        .getOrElse { throw PluginException("mio.device.updatePetSettings 参数非法：${it.message}") }
                    json.encodeToString(PluginPetSettingsDto.serializer(), runBlocking { api.updatePetSettings(patch) })
                })
            }
        }
    }

    val MIO_SYSTEM_PREAMBLE: String = """
        (function() {
          if (typeof __mio_backup_summary === "function") {
            mio.backup = {
              summary: function() { return JSON.parse(__mio_backup_summary()); },
              exportBackup: function(opts) { return JSON.parse(__mio_backup_export(JSON.stringify(opts || {}))); }
            };
          }
          if (typeof __mio_storage_scan === "function") {
            mio.storage = {
              scanOrphans: function() { return JSON.parse(__mio_storage_scan()); },
              cleanOrphans: function(categories) { return JSON.parse(__mio_storage_clean(JSON.stringify(categories || []))); }
            };
          }
          if (typeof __mio_debug_netlogs === "function") {
            mio.debug = {
              networkLogs: function(limit) { return JSON.parse(__mio_debug_netlogs(limit ? String(limit) : "50")); },
              clearNetworkLogs: function() { return __mio_debug_clear_netlogs() === "true"; },
              logcat: function(limit) { return JSON.parse(__mio_debug_logcat(limit ? String(limit) : "200")); }
            };
          }
          if (typeof __mio_device_permissions === "function") {
            mio.device = {
              permissions: function() { return JSON.parse(__mio_device_permissions()); },
              mobileStatus: function() { return JSON.parse(__mio_device_mobile()); },
              petSettings: function() { return JSON.parse(__mio_device_pet()); },
              updatePetSettings: function(patch) { return JSON.parse(__mio_device_update_pet(JSON.stringify(patch || {}))); }
            };
          }
        })();
    """.trimIndent()
}
