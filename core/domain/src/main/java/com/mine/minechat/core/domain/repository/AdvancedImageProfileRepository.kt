package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.generation.AdvancedImageProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

interface AdvancedImageProfileRepository {
    val profiles: Flow<List<AdvancedImageProfile>>
    suspend fun getById(id: String): AdvancedImageProfile? = profiles.first().find { it.id == id }
    suspend fun save(profile: AdvancedImageProfile)
    suspend fun delete(id: String)
}
