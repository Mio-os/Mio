package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchQueryResult
import com.mine.minechat.core.model.WebSearchSettings
import kotlinx.coroutines.flow.Flow

interface WebSearchSettingsRepository {
    val settings: Flow<WebSearchSettings>
    suspend fun save(connection: WebSearchConnection, makeDefault: Boolean)
    suspend fun remove(connection: WebSearchConnection)
}

fun interface WebSearchRepository {
    suspend fun search(connection: WebSearchConnection, query: String, limit: Int): WebSearchQueryResult
}
