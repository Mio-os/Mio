package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.ToolSettingsDataStore
import com.mine.minechat.core.domain.repository.WebSearchSettingsRepository
import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchEngine
import com.mine.minechat.core.model.WebSearchService
import com.mine.minechat.core.model.WebSearchSettings
import com.mine.minechat.core.model.WebSearchToolNamePattern
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.decodeFromJsonElement

internal class WebSearchSettingsRepositoryImpl(
    private val dataStore: ToolSettingsDataStore,
) : WebSearchSettingsRepository {
    override val settings = dataStore.webSearchConfig.map(::decodeWebSearchSettings)

    override suspend fun save(service: WebSearchService, creating: Boolean) = update { settings ->
        require(WebSearchToolNamePattern.matches(service.toolName) && service.toolName != "web_search") {
            "标识符须以英文字母开头，最多 64 字符，可用字母、数字、下划线和连字符"
        }
        require(service.displayName.isNotBlank()) { "请填写显示名称" }
        require(settings.services.none { it.id != service.id && it.toolName == service.toolName }) { "工具标识符已存在" }
        val existing = settings.services.firstOrNull { it.id == service.id }
        if (creating) {
            require(existing == null) { "此实例已经保存" }
            settings.copy(services = settings.services + service)
        } else {
            require(existing != null) { "此服务已删除" }
            require(existing.toolName == service.toolName && existing.connection.engine == service.connection.engine)
            settings.copy(services = settings.services.map {
                if (it.id == service.id) service.copy(enabled = it.enabled) else it
            })
        }
    }

    override suspend fun setServiceEnabled(id: String, enabled: Boolean) = update { settings ->
        settings.copy(services = settings.services.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    override suspend fun remove(id: String) = update { settings ->
        settings.copy(services = settings.services.filterNot { it.id == id })
    }

    private suspend fun update(transform: (WebSearchSettings) -> WebSearchSettings) {
        dataStore.editWebSearchConfig { Json.encodeToString(transform(decodeWebSearchSettings(it))) }
    }
}

internal fun decodeWebSearchSettings(raw: String?): WebSearchSettings {
    if (raw == null) return WebSearchSettings()
    val node = Json.parseToJsonElement(raw).jsonObject
    if ("connections" !in node && "defaultEngine" !in node) {
        val settings = Json.decodeFromJsonElement<WebSearchSettings>(JsonObject(node - "enabled"))
        if (node["enabled"]?.let { Json.decodeFromJsonElement<Boolean>(it) } == false) {
            return settings.copy(services = settings.services.map { it.copy(enabled = false) })
        }
        return settings
    }
    val defaultEngine = node["defaultEngine"]?.let { Json.decodeFromJsonElement<WebSearchEngine?>(it) }
    val connections = node["connections"]?.let {
        Json.decodeFromJsonElement<Map<WebSearchEngine, WebSearchConnection>>(it)
    }.orEmpty()
    return WebSearchSettings(services = connections.values.map { connection ->
        val prefix = connection.engine.name.lowercase()
        WebSearchService(
            id = "legacy-$prefix",
            toolName = "${prefix}_search",
            displayName = "${connection.engine.label} 搜索",
            connection = connection,
            enabled = connection.engine == defaultEngine,
        )
    })
}
