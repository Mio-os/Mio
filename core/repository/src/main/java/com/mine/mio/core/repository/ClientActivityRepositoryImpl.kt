package com.mine.mio.core.repository

import com.mine.mio.core.datastore.ClientActivityDataStore
import com.mine.mio.core.domain.repository.ClientActivityRepository
import com.mine.mio.core.model.ClientActivityStats
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.ZoneId

class ClientActivityRepositoryImpl(
    private val store: ClientActivityDataStore,
) : ClientActivityRepository {

    override val stats: Flow<ClientActivityStats> = store.stats

    override suspend fun recordLaunch() {
        val now = System.currentTimeMillis()
        store.record(now = now, today = LocalDate.now(ZoneId.systemDefault()).toString(), incrementLaunch = true)
    }

    override suspend fun recordForegroundDay() {
        val now = System.currentTimeMillis()
        store.record(now = now, today = LocalDate.now(ZoneId.systemDefault()).toString(), incrementLaunch = false)
    }
}
