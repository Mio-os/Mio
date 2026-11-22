package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.PetRenderResolution
import com.mine.mio.core.model.PetSettings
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
