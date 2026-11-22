package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetRenderResolution
import com.mine.minechat.core.model.PetSettings
import kotlinx.coroutines.flow.Flow

interface PetSettingsRepository {
    val settings: Flow<PetSettings>
    suspend fun bind(binding: PetBinding)
    suspend fun selectModel(path: String?)
    suspend fun setResolution(resolution: PetRenderResolution)
    suspend fun bindTts(profileId: String?)
    suspend fun setAutoSpeak(enabled: Boolean)
    suspend fun setShowInApp(enabled: Boolean)
    suspend fun setShowOutsideApp(enabled: Boolean)
}
