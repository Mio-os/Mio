package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.generation.VideoProfile
import kotlinx.coroutines.flow.Flow

class VideoAccess(val profile: VideoProfile, val apiKey: String)

interface VideoProfileRepository {
    val profiles: Flow<List<VideoProfile>>
    suspend fun access(id: String): VideoAccess?
    suspend fun save(profile: VideoProfile, apiKey: String)
    suspend fun delete(id: String)
}
