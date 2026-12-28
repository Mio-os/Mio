package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.StorageStats
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

interface StorageStatsRepository {
    fun observeStats(): Flow<StorageStats>
    suspend fun computeStats(): StorageStats = observeStats().first()
}
