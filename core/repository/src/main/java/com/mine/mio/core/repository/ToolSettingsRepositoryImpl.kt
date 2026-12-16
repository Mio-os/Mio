package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.ServerSettingDao
import com.mine.mio.core.database.entity.ServerSettingEntity
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.repository.security.ApiKeyCipher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

// 工具级配置实现：落盘 mio.db server_setting 表（namespace = "tool_settings"），OAuth 令牌经 ApiKeyCipher 加密存储。
class ToolSettingsRepositoryImpl(
    private val dao: ServerSettingDao,
    private val cipher: ApiKeyCipher,
) : ToolSettingsRepository {

    private val writeMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    override val vercelGatewayApiKey: Flow<String> =
        dao.observeValue(NAMESPACE, KEY_VERCEL_GATEWAY).map { it?.let(cipher::decrypt).orEmpty() }

    override suspend fun setVercelGatewayApiKey(apiKey: String) {
        val value = apiKey.trim()
        if (value.isEmpty()) dao.delete(NAMESPACE, KEY_VERCEL_GATEWAY)
        else dao.upsert(
            ServerSettingEntity(NAMESPACE, KEY_VERCEL_GATEWAY, cipher.encrypt(value), System.currentTimeMillis()),
        )
    }

    override val hanimeCookie: Flow<String> =
        dao.observeValue(NAMESPACE, KEY_HANIME_COOKIE).map { it?.let(cipher::decrypt).orEmpty() }

    override suspend fun setHanimeCookie(cookie: String) {
        val value = cookie.trim()
        if (value.isEmpty()) dao.delete(NAMESPACE, KEY_HANIME_COOKIE)
        else dao.upsert(
            ServerSettingEntity(NAMESPACE, KEY_HANIME_COOKIE, cipher.encrypt(value), System.currentTimeMillis()),
        )
    }

    override val mcpLongTaskServerIds: Flow<Set<String>> =
        dao.observeValue(NAMESPACE, KEY_MCP_LONG_TASK_SERVERS).map { raw ->
            if (raw.isNullOrBlank()) emptySet()
            else runCatching { json.decodeFromString<Set<String>>(raw) }.getOrDefault(emptySet())
        }

    override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = writeMutex.withLock {
        val raw = dao.getValue(NAMESPACE, KEY_MCP_LONG_TASK_SERVERS)
        val current = if (raw.isNullOrBlank()) emptySet()
        else runCatching { json.decodeFromString<Set<String>>(raw) }.getOrDefault(emptySet())
        val updated = if (enabled) current + serverId else current - serverId
        if (updated.isEmpty()) dao.delete(NAMESPACE, KEY_MCP_LONG_TASK_SERVERS)
        else dao.upsert(
            ServerSettingEntity(NAMESPACE, KEY_MCP_LONG_TASK_SERVERS, json.encodeToString(updated), System.currentTimeMillis()),
        )
    }

    override val mcpOAuthTokens: Flow<Map<String, String>> =
        dao.observeValue(NAMESPACE, KEY_MCP_OAUTH_TOKENS).map { raw ->
            parseMap(raw.orEmpty()).mapValues { (_, enc) -> cipher.decrypt(enc) }.filterValues { it.isNotBlank() }
        }

    override suspend fun setMcpOAuthToken(serverId: String, tokenJson: String?) = writeMutex.withLock {
        val raw = dao.getValue(NAMESPACE, KEY_MCP_OAUTH_TOKENS).orEmpty()
        val map = parseMap(raw).toMutableMap()
        val cleaned = tokenJson?.trim().orEmpty()
        if (cleaned.isEmpty()) map.remove(serverId) else map[serverId] = cipher.encrypt(cleaned)
        if (map.isEmpty()) {
            dao.delete(NAMESPACE, KEY_MCP_OAUTH_TOKENS)
        } else {
            val encoded = JsonObject(map.mapValues { JsonPrimitive(it.value) }).toString()
            dao.upsert(ServerSettingEntity(NAMESPACE, KEY_MCP_OAUTH_TOKENS, encoded, System.currentTimeMillis()))
        }
    }

    private fun parseMap(raw: String): Map<String, String> = runCatching {
        if (raw.isBlank()) return emptyMap()
        Json.parseToJsonElement(raw).jsonObject.entries.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.contentOrNull?.let { k to it }
        }.toMap()
    }.getOrDefault(emptyMap())

    internal companion object {
        const val NAMESPACE = "tool_settings"
        const val KEY_VERCEL_GATEWAY = "vercel_gateway_api_key"
        const val KEY_WEB_SEARCH = "web_search_config"
        const val KEY_HANIME_COOKIE = "hanime_cookie"
        const val KEY_MCP_LONG_TASK_SERVERS = "mcp_long_task_servers"
        const val KEY_MCP_OAUTH_TOKENS = "mcp_oauth_tokens"
    }
}
