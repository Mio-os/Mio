package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 工具级配置的 DataStore 读写（本地工具组自身的持久化设置），供 ToolSettingsRepositoryImpl 调用
class ToolSettingsDataStore(private val store: DataStore<Preferences>) {

    private val vercelGatewayKey = stringPreferencesKey("vercel_gateway_api_key")

    val vercelGatewayApiKey: Flow<String> = store.data.map { it[vercelGatewayKey].orEmpty() }

    suspend fun setVercelGatewayApiKey(apiKey: String) {
        val value = apiKey.trim()
        store.edit { prefs ->
            if (value.isEmpty()) prefs.remove(vercelGatewayKey) else prefs[vercelGatewayKey] = value
        }
    }

    private val webSearchKey = stringPreferencesKey("web_search_config")

    val webSearchConfig = store.data.map { it[webSearchKey] }

    suspend fun editWebSearchConfig(transform: (String?) -> String) {
        store.edit { it[webSearchKey] = transform(it[webSearchKey]) }
    }

    private val keyHanimeCookie = stringPreferencesKey("hanime_cookie")
    private val keyMcpLongTaskServers = stringSetPreferencesKey("mcp_long_task_servers")
    private val keyMcpOAuthTokens = stringPreferencesKey("mcp_oauth_tokens")

    val hanimeCookie: Flow<String> = store.data.map { prefs -> prefs[keyHanimeCookie] ?: "" }

    suspend fun setHanimeCookie(cookie: String) {
        store.edit { prefs -> prefs[keyHanimeCookie] = cookie }
    }

    val mcpLongTaskServerIds: Flow<Set<String>> = store.data.map { prefs -> prefs[keyMcpLongTaskServers].orEmpty() }

    suspend fun setMcpLongTask(serverId: String, enabled: Boolean) {
        store.edit { prefs ->
            val current = prefs[keyMcpLongTaskServers].orEmpty()
            prefs[keyMcpLongTaskServers] = if (enabled) current + serverId else current - serverId
        }
    }

    val mcpOAuthTokensRaw: Flow<String> = store.data.map { prefs -> prefs[keyMcpOAuthTokens].orEmpty() }

    suspend fun editMcpOAuthTokensRaw(transform: (String) -> String) {
        store.edit { prefs ->
            val updated = transform(prefs[keyMcpOAuthTokens].orEmpty())
            if (updated.isBlank()) prefs.remove(keyMcpOAuthTokens) else prefs[keyMcpOAuthTokens] = updated
        }
    }
}
