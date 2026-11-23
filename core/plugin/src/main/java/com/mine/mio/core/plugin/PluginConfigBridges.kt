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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json

// Batch C 权限门控桥（settings / stats / providers / models.write / mcp）。
internal object PluginConfigBridges {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun forPlugin(manifest: PluginManifest, api: PluginConfigAndProviderApi?): Map<String, PluginBridge> {
        if (api == null) return emptyMap()
        val perms = manifest.permissions.toSet()
        return buildMap {
            if (PluginPermission.SETTINGS_READ.key in perms) {
                put("__mio_settings_profile", PluginBridge { json.encodeToString(PluginUserProfileDto.serializer(), runBlocking { api.getUserProfile() }) })
                put("__mio_settings_global", PluginBridge { json.encodeToString(PluginGlobalConfigDto.serializer(), runBlocking { api.getGlobalConfig() }) })
                put("__mio_settings_selection", PluginBridge { json.encodeToString(PluginSelectionDto.serializer(), runBlocking { api.getSelection() }) })
                put("__mio_settings_theme", PluginBridge { json.encodeToString(PluginThemeDto.serializer(), runBlocking { api.getTheme() }) })
            }
            if (PluginPermission.SETTINGS_WRITE.key in perms) {
                put("__mio_settings_update_profile", PluginBridge { args ->
                    val dto = decodeReq<PluginUserProfileDto>(args.getOrNull(0), "mio.settings.updateUserProfile")
                    json.encodeToString(PluginUserProfileDto.serializer(), runBlocking { api.updateUserProfile(dto) })
                })
                put("__mio_settings_update_global", PluginBridge { args ->
                    val dto = decodeReq<PluginGlobalConfigDto>(args.getOrNull(0), "mio.settings.updateGlobalConfig")
                    json.encodeToString(PluginGlobalConfigDto.serializer(), runBlocking { api.updateGlobalConfig(dto) })
                })
                put("__mio_settings_select", PluginBridge { args ->
                    val dto = decodeReq<PluginSelectionDto>(args.getOrNull(0), "mio.settings.select")
                    json.encodeToString(PluginSelectionDto.serializer(), runBlocking { api.updateSelection(dto) })
                })
            }
            if (PluginPermission.STATS_READ.key in perms) {
                put("__mio_stats_usage", PluginBridge { json.encodeToString(PluginUsageStatsDto.serializer(), runBlocking { api.getUsageStats() }) })
                put("__mio_stats_storage", PluginBridge { json.encodeToString(PluginStorageStatsDto.serializer(), runBlocking { api.getStorageStats() }) })
                put("__mio_stats_jobs", PluginBridge {
                    json.encodeToString(ListSerializer(PluginBackgroundJobDto.serializer()), runBlocking { api.listBackgroundJobs() })
                })
            }
            if (PluginPermission.PROVIDERS_READ.key in perms) {
                put("__mio_providers_list", PluginBridge {
                    json.encodeToString(ListSerializer(PluginProviderDto.serializer()), runBlocking { api.listProviders() })
                })
                put("__mio_providers_get", PluginBridge { args ->
                    val id = req(args, 0, "mio.providers.get", "id")
                    json.encodeToString(PluginProviderDto.serializer().nullable, runBlocking { api.getProvider(id) })
                })
            }
            if (PluginPermission.PROVIDERS_WRITE.key in perms) {
                put("__mio_providers_upsert", PluginBridge { args ->
                    val dto = decodeReq<PluginProviderDto>(args.getOrNull(0), "mio.providers.upsert")
                    json.encodeToString(PluginProviderDto.serializer(), runBlocking { api.upsertProvider(dto) })
                })
                put("__mio_providers_delete", PluginBridge { args ->
                    val id = req(args, 0, "mio.providers.delete", "id")
                    if (runBlocking { api.deleteProvider(id) }) "true" else "false"
                })
                put("__mio_models_upsert", PluginBridge { args ->
                    val dto = decodeReq<PluginModelWriteDto>(args.getOrNull(0), "mio.models.upsert")
                    json.encodeToString(PluginModelSummary.serializer(), runBlocking { api.upsertModel(dto) })
                })
                put("__mio_models_delete", PluginBridge { args ->
                    val id = req(args, 0, "mio.models.delete", "id")
                    if (runBlocking { api.deleteModel(id) }) "true" else "false"
                })
            }
            if (PluginPermission.MCP_READ.key in perms) {
                put("__mio_mcp_list", PluginBridge {
                    json.encodeToString(ListSerializer(PluginMcpServerDto.serializer()), runBlocking { api.listMcpServers() })
                })
                put("__mio_mcp_get", PluginBridge { args ->
                    val id = req(args, 0, "mio.mcp.get", "id")
                    json.encodeToString(PluginMcpServerDto.serializer().nullable, runBlocking { api.getMcpServer(id) })
                })
            }
            if (PluginPermission.MCP_WRITE.key in perms) {
                put("__mio_mcp_upsert", PluginBridge { args ->
                    val dto = decodeReq<PluginMcpServerDto>(args.getOrNull(0), "mio.mcp.upsert")
                    json.encodeToString(PluginMcpServerDto.serializer(), runBlocking { api.upsertMcpServer(dto) })
                })
                put("__mio_mcp_delete", PluginBridge { args ->
                    val id = req(args, 0, "mio.mcp.delete", "id")
                    if (runBlocking { api.deleteMcpServer(id) }) "true" else "false"
                })
            }
        }
    }

    private fun req(args: List<String>, index: Int, apiName: String, param: String): String =
        args.getOrNull(index).orEmpty().trim().ifBlank { throw PluginException("$apiName 缺少参数 $param") }

    private inline fun <reified T> decodeReq(raw: String?, apiName: String): T {
        if (raw.isNullOrBlank() || raw == "undefined" || raw == "null") throw PluginException("$apiName 缺少必填对象参数")
        return runCatching { json.decodeFromString<T>(raw) }
            .getOrElse { throw PluginException("$apiName 参数非法：${it.message ?: "JSON 错误"}") }
    }

    val MIO_CONFIG_PREAMBLE: String = """
        (function() {
          var st = {};
          if (typeof __mio_settings_profile === "function") {
            st.userProfile = function() { return JSON.parse(__mio_settings_profile()); };
            st.globalConfig = function() { return JSON.parse(__mio_settings_global()); };
            st.selection = function() { return JSON.parse(__mio_settings_selection()); };
            st.theme = function() { return JSON.parse(__mio_settings_theme()); };
          }
          if (typeof __mio_settings_update_profile === "function") {
            st.updateUserProfile = function(p) { return JSON.parse(__mio_settings_update_profile(JSON.stringify(p || {}))); };
            st.updateGlobalConfig = function(p) { return JSON.parse(__mio_settings_update_global(JSON.stringify(p || {}))); };
            st.select = function(p) { return JSON.parse(__mio_settings_select(JSON.stringify(p || {}))); };
          }
          if (Object.keys(st).length > 0) mio.settings = st;

          if (typeof __mio_stats_usage === "function") {
            mio.stats = {
              usage: function() { return JSON.parse(__mio_stats_usage()); },
              storage: function() { return JSON.parse(__mio_stats_storage()); },
              jobs: function() { return JSON.parse(__mio_stats_jobs()); }
            };
          }

          var pr = {};
          if (typeof __mio_providers_list === "function") {
            pr.list = function() { return JSON.parse(__mio_providers_list()); };
            pr.get = function(id) { return JSON.parse(__mio_providers_get(String(id || ""))); };
          }
          if (typeof __mio_providers_upsert === "function") {
            pr.upsert = function(obj) { return JSON.parse(__mio_providers_upsert(JSON.stringify(obj || {}))); };
            pr.delete = function(id) { return __mio_providers_delete(String(id || "")) === "true"; };
            if (!mio.models) mio.models = {};
            mio.models.upsert = function(obj) { return JSON.parse(__mio_models_upsert(JSON.stringify(obj || {}))); };
            mio.models.delete = function(id) { return __mio_models_delete(String(id || "")) === "true"; };
          }
          if (Object.keys(pr).length > 0) mio.providers = pr;

          var mc = {};
          if (typeof __mio_mcp_list === "function") {
            mc.list = function() { return JSON.parse(__mio_mcp_list()); };
            mc.get = function(id) { return JSON.parse(__mio_mcp_get(String(id || ""))); };
          }
          if (typeof __mio_mcp_upsert === "function") {
            mc.upsert = function(obj) { return JSON.parse(__mio_mcp_upsert(JSON.stringify(obj || {}))); };
            mc.delete = function(id) { return __mio_mcp_delete(String(id || "")) === "true"; };
          }
          if (Object.keys(mc).length > 0) mio.mcp = mc;
        })();
    """.trimIndent()
}
