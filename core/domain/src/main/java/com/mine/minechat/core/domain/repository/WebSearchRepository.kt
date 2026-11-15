package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchQueryResult
import com.mine.minechat.core.model.WebSearchSettings
import com.mine.minechat.core.model.WebSearchService
import kotlinx.coroutines.flow.Flow

interface WebSearchSettingsRepository {
    val settings: Flow<WebSearchSettings>
    suspend fun save(service: WebSearchService, creating: Boolean)
    suspend fun setEnabled(enabled: Boolean)
    suspend fun setServiceEnabled(id: String, enabled: Boolean)
    suspend fun remove(id: String)
}

fun interface WebSearchRepository {
    suspend fun search(connection: WebSearchConnection, query: String, limit: Int): WebSearchQueryResult
}
