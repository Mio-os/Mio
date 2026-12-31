package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchQueryResult
import com.mine.mio.core.model.WebSearchSettings
import com.mine.mio.core.model.WebSearchService
import kotlinx.coroutines.flow.Flow

interface WebSearchSettingsRepository {
    val settings: Flow<WebSearchSettings>
    suspend fun save(service: WebSearchService, creating: Boolean)
    suspend fun setServiceEnabled(id: String, enabled: Boolean)
    suspend fun remove(id: String)
}

fun interface WebSearchRepository {
    suspend fun search(connection: WebSearchConnection, query: String, limit: Int): WebSearchQueryResult
}
