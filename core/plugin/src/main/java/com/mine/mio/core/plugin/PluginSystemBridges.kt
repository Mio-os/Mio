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
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

// Batch D 权限门控桥（backup.manage / storage.clean / debug.read / device.control），单源声明生成。
internal object PluginSystemBridges {
    private val json = PluginBridgeCodec.json
    private val strList = ListSerializer(String.serializer())

    @Serializable
    private data class BackupExportArgs(val fileName: String? = null, val passphrase: String? = null)

    private fun groupsFor(api: PluginSystemApi?): List<PluginBridgeGroup> = listOf(
        PluginBridgeGroup(
            namespace = "backup",
            methods = listOf(
                PluginBridgeMethod(
                    method = "summary",
                    bridgeName = "__mio_backup_summary",
                    permission = PluginPermission.BACKUP_MANAGE.key,
                    argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginBackupEstimateDto.serializer(), checkNotNull(api).estimateBackup()) },
                ),
                PluginBridgeMethod(
                    method = "exportBackup",
                    bridgeName = "__mio_backup_export",
                    permission = PluginPermission.BACKUP_MANAGE.key,
                    argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val req = PluginBridgeCodec.decodeOrDefault(args.getOrNull(0), BackupExportArgs())
                        json.encodeToString(PluginBackupExportResultDto.serializer(), checkNotNull(api).exportBackup(req.fileName, req.passphrase))
                    },
                ),
            ),
        ),
        PluginBridgeGroup(
            namespace = "storage",
            methods = listOf(
                PluginBridgeMethod(
                    method = "scanOrphans",
                    bridgeName = "__mio_storage_scan",
                    permission = PluginPermission.STORAGE_CLEAN.key,
                    argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginOrphanReportDto.serializer(), checkNotNull(api).scanOrphans()) },
                ),
                PluginBridgeMethod(
                    method = "cleanOrphans",
                    bridgeName = "__mio_storage_clean",
                    permission = PluginPermission.STORAGE_CLEAN.key,
                    argMode = PluginBridgeArgMode.JSON_ARRAY,
                    handler = PluginBridge { args ->
                        val raw = args.getOrNull(0).orEmpty()
                        val cats = if (raw.isBlank() || raw == "undefined" || raw == "null") emptyList() else runCatching {
                            json.decodeFromString(strList, raw)
                        }.getOrElse { throw PluginException("mio.storage.cleanOrphans 参数须为分类名数组") }
                        json.encodeToString(PluginOrphanCleanResultDto.serializer(), checkNotNull(api).cleanOrphans(cats))
                    },
                ),
            ),
        ),
        PluginBridgeGroup(
            namespace = "debug",
            methods = listOf(
                PluginBridgeMethod(
                    method = "networkLogs",
                    bridgeName = "__mio_debug_netlogs",
                    permission = PluginPermission.DEBUG_READ.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val limit = args.getOrNull(0)?.toIntOrNull()?.coerceIn(1, 200) ?: 50
                        json.encodeToString(ListSerializer(PluginNetworkLogDto.serializer()), checkNotNull(api).listNetworkLogs(limit))
                    },
                ),
                PluginBridgeMethod(
                    method = "clearNetworkLogs",
                    bridgeName = "__mio_debug_clear_netlogs",
                    permission = PluginPermission.DEBUG_READ.key,
                    argMode = PluginBridgeArgMode.NONE,
                    returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { if (checkNotNull(api).clearNetworkLogs()) "true" else "false" },
                ),
                PluginBridgeMethod(
                    method = "logcat",
                    bridgeName = "__mio_debug_logcat",
                    permission = PluginPermission.DEBUG_READ.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val limit = args.getOrNull(0)?.toIntOrNull()?.coerceIn(1, 500) ?: 200
                        json.encodeToString(strList, checkNotNull(api).readRecentLogcat(limit))
                    },
                ),
            ),
        ),
        PluginBridgeGroup(
            namespace = "device",
            methods = listOf(
                PluginBridgeMethod(
                    method = "permissions",
                    bridgeName = "__mio_device_permissions",
                    permission = PluginPermission.DEVICE_CONTROL.key,
                    argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginSystemPermissionsDto.serializer(), checkNotNull(api).getSystemPermissions()) },
                ),
                PluginBridgeMethod(
                    method = "mobileStatus",
                    bridgeName = "__mio_device_mobile",
                    permission = PluginPermission.DEVICE_CONTROL.key,
                    argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginMobileStatusDto.serializer(), checkNotNull(api).getMobileStatus()) },
                ),
                PluginBridgeMethod(
                    method = "petSettings",
                    bridgeName = "__mio_device_pet",
                    permission = PluginPermission.DEVICE_CONTROL.key,
                    argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginPetSettingsDto.serializer(), checkNotNull(api).getPetSettings()) },
                ),
                PluginBridgeMethod(
                    method = "updatePetSettings",
                    bridgeName = "__mio_device_update_pet",
                    permission = PluginPermission.DEVICE_CONTROL.key,
                    argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val patch = PluginBridgeCodec.decodeRequired<PluginPetSettingsDto>(args.getOrNull(0), "mio.device.updatePetSettings")
                        json.encodeToString(PluginPetSettingsDto.serializer(), checkNotNull(api).updatePetSettings(patch))
                    },
                ),
            ),
        ),
    )

    fun forPlugin(manifest: PluginManifest, api: PluginSystemApi?): Map<String, PluginBridge> =
        if (api == null) emptyMap() else groupsFor(api).toBridges(manifest.permissions)

    val MIO_SYSTEM_PREAMBLE: String = groupsFor(null).generateJsPreamble()
}
