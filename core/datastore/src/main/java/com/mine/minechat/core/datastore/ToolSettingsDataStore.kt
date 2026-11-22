package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// name 决定落地文件：<filesDir>/datastore/tool_settings.preferences_pb
private val Context.toolSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "tool_settings")

// 工具级配置的 DataStore 读写（本地工具组自身的持久化设置），供 ToolSettingsRepositoryImpl 调用；新工具组配置在本文件加 key
class ToolSettingsDataStore(private val context: Context) {

    private val vercelGatewayKey = stringPreferencesKey("vercel_gateway_api_key")

    val vercelGatewayApiKey: Flow<String> = context.toolSettingsDataStore.data.map {
        it[vercelGatewayKey].orEmpty()
    }

    suspend fun setVercelGatewayApiKey(apiKey: String) {
        val value = apiKey.trim()
        context.toolSettingsDataStore.edit { prefs ->
            if (value.isEmpty()) prefs.remove(vercelGatewayKey) else prefs[vercelGatewayKey] = value
        }
    }

    private val webSearchKey = stringPreferencesKey("web_search_config")

    val webSearchConfig = context.toolSettingsDataStore.data.map { it[webSearchKey] }

    suspend fun editWebSearchConfig(transform: (String?) -> String) {
        context.toolSettingsDataStore.edit { it[webSearchKey] = transform(it[webSearchKey]) }
    }

    private val keyHanimeCookie = stringPreferencesKey("hanime_cookie")

    // MCP「长时任务运行」白名单（装 serverId 集合：服务器 id 运行期生成，静态 key 无从预置）
    private val keyMcpLongTaskServers = stringSetPreferencesKey("mcp_long_task_servers")

    // MCP OAuth 令牌表（JSON 字典：serverId → 密文串，具体加解密归 repository 层 ApiKeyCipher）
    private val keyMcpOAuthTokens = stringPreferencesKey("mcp_oauth_tokens")

    val hanimeCookie: Flow<String> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyHanimeCookie] ?: ""
    }

    suspend fun setHanimeCookie(cookie: String) {
        context.toolSettingsDataStore.edit { prefs -> prefs[keyHanimeCookie] = cookie }
    }

    val mcpLongTaskServerIds: Flow<Set<String>> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyMcpLongTaskServers].orEmpty()
    }

    // 开/关某 MCP 服务器的「长时任务运行」（只影响 tools/call 超时上限，不影响连接）
    suspend fun setMcpLongTask(serverId: String, enabled: Boolean) {
        context.toolSettingsDataStore.edit { prefs ->
            val current = prefs[keyMcpLongTaskServers].orEmpty()
            prefs[keyMcpLongTaskServers] = if (enabled) current + serverId else current - serverId
        }
    }

    val mcpOAuthTokensRaw: Flow<String> = context.toolSettingsDataStore.data.map { prefs ->
        prefs[keyMcpOAuthTokens].orEmpty()
    }

    suspend fun editMcpOAuthTokensRaw(transform: (String) -> String) {
        context.toolSettingsDataStore.edit { prefs ->
            val updated = transform(prefs[keyMcpOAuthTokens].orEmpty())
            if (updated.isBlank()) prefs.remove(keyMcpOAuthTokens) else prefs[keyMcpOAuthTokens] = updated
        }
    }

    // per-tool 禁用集与常驻例外表（D7 两轴）已于 2026-11-10 退役——旧键残值不读不写，无害留存。
}
