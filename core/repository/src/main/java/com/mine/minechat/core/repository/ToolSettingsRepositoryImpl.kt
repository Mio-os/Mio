package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.ToolSettingsDataStore
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.repository.security.ApiKeyCipher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

// 工具级配置实现：委托 ToolSettingsDataStore（preferences 落盘），OAuth 令牌经 ApiKeyCipher 加密存储。
// per-tool 禁用/常驻例外两轴（D7）已于 2026-11-10 退役。
class ToolSettingsRepositoryImpl(
    private val dataStore: ToolSettingsDataStore,
    private val cipher: ApiKeyCipher,
) : ToolSettingsRepository {

    override val vercelGatewayApiKey = dataStore.vercelGatewayApiKey

    override suspend fun setVercelGatewayApiKey(apiKey: String) = dataStore.setVercelGatewayApiKey(apiKey)

    override val hanimeCookie: Flow<String> = dataStore.hanimeCookie

    override suspend fun setHanimeCookie(cookie: String) = dataStore.setHanimeCookie(cookie)

    override val mcpLongTaskServerIds: Flow<Set<String>> = dataStore.mcpLongTaskServerIds

    override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) =
        dataStore.setMcpLongTask(serverId, enabled)

    override val mcpOAuthTokens: Flow<Map<String, String>> = dataStore.mcpOAuthTokensRaw.map { raw ->
        parseMap(raw).mapValues { (_, enc) -> cipher.decrypt(enc) }.filterValues { it.isNotBlank() }
    }

    override suspend fun setMcpOAuthToken(serverId: String, tokenJson: String?) {
        dataStore.editMcpOAuthTokensRaw { raw ->
            val map = parseMap(raw).toMutableMap()
            val cleaned = tokenJson?.trim().orEmpty()
            if (cleaned.isEmpty()) map.remove(serverId) else map[serverId] = cipher.encrypt(cleaned)
            if (map.isEmpty()) "" else JsonObject(map.mapValues { JsonPrimitive(it.value) }).toString()
        }
    }

    private fun parseMap(raw: String): Map<String, String> = runCatching {
        if (raw.isBlank()) return emptyMap()
        Json.parseToJsonElement(raw).jsonObject.entries.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.contentOrNull?.let { k to it }
        }.toMap()
    }.getOrDefault(emptyMap())
}
