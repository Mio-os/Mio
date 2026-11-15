package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.ToolSettingsDataStore
import com.mine.minechat.core.domain.repository.WebSearchSettingsRepository
import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchSettings
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

internal class WebSearchSettingsRepositoryImpl(
    private val dataStore: ToolSettingsDataStore,
) : WebSearchSettingsRepository {
    override val settings = dataStore.webSearchConfig.map(::decodeSettings)

    override suspend fun save(connection: WebSearchConnection, makeDefault: Boolean) {
        dataStore.editWebSearchConfig {
            val settings = decodeSettings(it)
            Json.encodeToString(settings.copy(
                defaultEngine = if (makeDefault || settings.defaultEngine == null) connection.engine else settings.defaultEngine,
                connections = settings.connections + (connection.engine to connection),
            ))
        }
    }

    override suspend fun remove(connection: WebSearchConnection) {
        dataStore.editWebSearchConfig {
            val settings = decodeSettings(it)
            Json.encodeToString(settings.copy(
                defaultEngine = settings.defaultEngine.takeUnless { engine -> engine == connection.engine },
                connections = settings.connections - connection.engine,
            ))
        }
    }

    private fun decodeSettings(raw: String?) =
        raw?.let { Json.decodeFromString<WebSearchSettings>(it) } ?: WebSearchSettings()
}
