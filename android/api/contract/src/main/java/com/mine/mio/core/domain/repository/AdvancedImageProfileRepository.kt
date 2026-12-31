package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.generation.AdvancedImageProfile
import kotlinx.coroutines.flow.Flow

class AdvancedImageAccess(val profile: AdvancedImageProfile, val apiKey: String)

interface AdvancedImageProfileRepository {
    val profiles: Flow<List<AdvancedImageProfile>>
    suspend fun access(id: String): AdvancedImageAccess?
    suspend fun save(profile: AdvancedImageProfile, apiKey: String)
    suspend fun delete(id: String)
}
