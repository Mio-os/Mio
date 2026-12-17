package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.ServerSettingDao
import com.mine.mio.core.database.entity.ServerSettingEntity
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.model.WebSearchSettings
import com.mine.mio.core.model.WebSearchToolNamePattern
import com.mine.mio.core.model.validateWebSearchInstanceUrl
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class WebSearchSettingsRepositoryImpl(
    private val dao: ServerSettingDao,
) : WebSearchSettingsRepository {
    private val writeMutex = Mutex()

    override val settings = dao.observeValue(
        ToolSettingsRepositoryImpl.NAMESPACE,
        ToolSettingsRepositoryImpl.KEY_WEB_SEARCH,
    ).map(::decodeWebSearchSettings)

    override suspend fun save(service: WebSearchService, creating: Boolean) = update { settings ->
        val normalized = service.copy(
            toolName = service.toolName.trim(),
            displayName = service.displayName.trim(),
            description = service.description.trim(),
            connection = service.connection.copy(instanceUrl = service.connection.instanceUrl.trim()),
        )
        require(WebSearchToolNamePattern.matches(normalized.toolName) && normalized.toolName != "web_search") {
            "标识符须以英文字母开头，最多 64 字符，可用字母、数字、下划线和连字符"
        }
        require(normalized.displayName.isNotBlank()) { "请填写显示名称" }
        val urlError = validateWebSearchInstanceUrl(normalized.connection.engine, normalized.connection.instanceUrl)
        require(urlError == null) { urlError.orEmpty() }
        require(settings.services.none { it.id != normalized.id && it.toolName == normalized.toolName }) { "工具标识符已存在" }
        val existing = settings.services.firstOrNull { it.id == normalized.id }
        if (creating) {
            require(existing == null) { "此实例已经保存" }
            settings.copy(services = settings.services + normalized)
        } else {
            require(existing != null) { "此服务已删除" }
            require(existing.toolName == normalized.toolName && existing.connection.engine == normalized.connection.engine)
            settings.copy(services = settings.services.map {
                if (it.id == normalized.id) normalized.copy(enabled = it.enabled) else it
            })
        }
    }

    override suspend fun setServiceEnabled(id: String, enabled: Boolean) = update { settings ->
        settings.copy(services = settings.services.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    override suspend fun remove(id: String) = update { settings ->
        settings.copy(services = settings.services.filterNot { it.id == id })
    }

    private suspend fun update(transform: (WebSearchSettings) -> WebSearchSettings) = writeMutex.withLock {
        val raw = dao.getValue(ToolSettingsRepositoryImpl.NAMESPACE, ToolSettingsRepositoryImpl.KEY_WEB_SEARCH)
        val encoded = Json.encodeToString(transform(decodeWebSearchSettings(raw)))
        dao.upsert(
            ServerSettingEntity(
                namespace = ToolSettingsRepositoryImpl.NAMESPACE,
                key = ToolSettingsRepositoryImpl.KEY_WEB_SEARCH,
                value = encoded,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }
}

private val webSearchJson = Json { ignoreUnknownKeys = true }

internal fun decodeWebSearchSettings(raw: String?): WebSearchSettings {
    if (raw.isNullOrBlank()) return WebSearchSettings()
    return runCatching { webSearchJson.decodeFromString<WebSearchSettings>(raw) }
        .getOrDefault(WebSearchSettings())
}
