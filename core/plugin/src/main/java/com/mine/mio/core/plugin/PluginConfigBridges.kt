package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginBackgroundJobDto
import com.mine.mio.core.domain.tool.PluginConfigAndProviderApi
import com.mine.mio.core.domain.tool.PluginGlobalConfigDto
import com.mine.mio.core.domain.tool.PluginMcpServerDto
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginModelWriteDto
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginProviderDto
import com.mine.mio.core.domain.tool.PluginSelectionDto
import com.mine.mio.core.domain.tool.PluginStorageStatsDto
import com.mine.mio.core.domain.tool.PluginThemeDto
import com.mine.mio.core.domain.tool.PluginUsageStatsDto
import com.mine.mio.core.domain.tool.PluginUserProfileDto
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable

// Batch C 权限门控桥（settings / stats / providers / models.write / mcp），基于 PluginBridgeGroup 单源声明。
internal object PluginConfigBridges {
    private val json = PluginBridgeCodec.json

    private fun groupsFor(api: PluginConfigAndProviderApi?): List<PluginBridgeGroup> = listOf(
        PluginBridgeGroup(
            namespace = "settings",
            methods = listOf(
                PluginBridgeMethod("userProfile", "__mio_settings_profile", PluginPermission.SETTINGS_READ.key, PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginUserProfileDto.serializer(), checkNotNull(api).getUserProfile()) }),
                PluginBridgeMethod("globalConfig", "__mio_settings_global", PluginPermission.SETTINGS_READ.key, PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginGlobalConfigDto.serializer(), checkNotNull(api).getGlobalConfig()) }),
                PluginBridgeMethod("selection", "__mio_settings_selection", PluginPermission.SETTINGS_READ.key, PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginSelectionDto.serializer(), checkNotNull(api).getSelection()) }),
                PluginBridgeMethod("theme", "__mio_settings_theme", PluginPermission.SETTINGS_READ.key, PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginThemeDto.serializer(), checkNotNull(api).getTheme()) }),
                PluginBridgeMethod("updateUserProfile", "__mio_settings_update_profile", PluginPermission.SETTINGS_WRITE.key, PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val dto = PluginBridgeCodec.decodeRequired<PluginUserProfileDto>(args.getOrNull(0), "mio.settings.updateUserProfile")
                        json.encodeToString(PluginUserProfileDto.serializer(), checkNotNull(api).updateUserProfile(dto))
                    }),
                PluginBridgeMethod("updateGlobalConfig", "__mio_settings_update_global", PluginPermission.SETTINGS_WRITE.key, PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val dto = PluginBridgeCodec.decodeRequired<PluginGlobalConfigDto>(args.getOrNull(0), "mio.settings.updateGlobalConfig")
                        json.encodeToString(PluginGlobalConfigDto.serializer(), checkNotNull(api).updateGlobalConfig(dto))
                    }),
                PluginBridgeMethod("select", "__mio_settings_select", PluginPermission.SETTINGS_WRITE.key, PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val dto = PluginBridgeCodec.decodeRequired<PluginSelectionDto>(args.getOrNull(0), "mio.settings.select")
                        json.encodeToString(PluginSelectionDto.serializer(), checkNotNull(api).updateSelection(dto))
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "stats",
            methods = listOf(
                PluginBridgeMethod("usage", "__mio_stats_usage", PluginPermission.STATS_READ.key, PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginUsageStatsDto.serializer(), checkNotNull(api).getUsageStats()) }),
                PluginBridgeMethod("storage", "__mio_stats_storage", PluginPermission.STATS_READ.key, PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(PluginStorageStatsDto.serializer(), checkNotNull(api).getStorageStats()) }),
                PluginBridgeMethod("jobs", "__mio_stats_jobs", PluginPermission.STATS_READ.key, PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginBackgroundJobDto.serializer()), checkNotNull(api).listBackgroundJobs()) }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "providers",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_providers_list", PluginPermission.PROVIDERS_READ.key, PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginProviderDto.serializer()), checkNotNull(api).listProviders()) }),
                PluginBridgeMethod("get", "__mio_providers_get", PluginPermission.PROVIDERS_READ.key, PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.providers.get", "id")
                        json.encodeToString(PluginProviderDto.serializer().nullable, checkNotNull(api).getProvider(id))
                    }),
                PluginBridgeMethod("upsert", "__mio_providers_upsert", PluginPermission.PROVIDERS_WRITE.key, PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val dto = PluginBridgeCodec.decodeRequired<PluginProviderDto>(args.getOrNull(0), "mio.providers.upsert")
                        json.encodeToString(PluginProviderDto.serializer(), checkNotNull(api).upsertProvider(dto))
                    }),
                PluginBridgeMethod("delete", "__mio_providers_delete", PluginPermission.PROVIDERS_WRITE.key, PluginBridgeArgMode.STRING_ARGS,
                    returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.providers.delete", "id")
                        if (checkNotNull(api).deleteProvider(id)) "true" else "false"
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "models",
            methods = listOf(
                PluginBridgeMethod("upsert", "__mio_models_upsert", PluginPermission.PROVIDERS_WRITE.key, PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val dto = PluginBridgeCodec.decodeRequired<PluginModelWriteDto>(args.getOrNull(0), "mio.models.upsert")
                        json.encodeToString(PluginModelSummary.serializer(), checkNotNull(api).upsertModel(dto))
                    }),
                PluginBridgeMethod("delete", "__mio_models_delete", PluginPermission.PROVIDERS_WRITE.key, PluginBridgeArgMode.STRING_ARGS,
                    returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.models.delete", "id")
                        if (checkNotNull(api).deleteModel(id)) "true" else "false"
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "mcp",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_mcp_list", PluginPermission.MCP_READ.key, PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginMcpServerDto.serializer()), checkNotNull(api).listMcpServers()) }),
                PluginBridgeMethod("get", "__mio_mcp_get", PluginPermission.MCP_READ.key, PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.mcp.get", "id")
                        json.encodeToString(PluginMcpServerDto.serializer().nullable, checkNotNull(api).getMcpServer(id))
                    }),
                PluginBridgeMethod("upsert", "__mio_mcp_upsert", PluginPermission.MCP_WRITE.key, PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val dto = PluginBridgeCodec.decodeRequired<PluginMcpServerDto>(args.getOrNull(0), "mio.mcp.upsert")
                        json.encodeToString(PluginMcpServerDto.serializer(), checkNotNull(api).upsertMcpServer(dto))
                    }),
                PluginBridgeMethod("delete", "__mio_mcp_delete", PluginPermission.MCP_WRITE.key, PluginBridgeArgMode.STRING_ARGS,
                    returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.mcp.delete", "id")
                        if (checkNotNull(api).deleteMcpServer(id)) "true" else "false"
                    }),
            ),
        ),
    )

    fun forPlugin(manifest: PluginManifest, api: PluginConfigAndProviderApi?): Map<String, PluginBridge> =
        if (api == null) emptyMap() else groupsFor(api).toBridges(manifest.permissions)

    val MIO_CONFIG_PREAMBLE: String = groupsFor(null).generateJsPreamble()
}
