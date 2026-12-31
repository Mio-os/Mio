package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.PetSettings
import com.mine.mio.core.model.PetSize
import kotlinx.coroutines.flow.Flow

interface PetSettingsRepository {
    val settings: Flow<PetSettings>
    suspend fun bind(binding: PetBinding)
    suspend fun selectModel(path: String?)
    suspend fun setSize(size: PetSize)
    suspend fun setSizePercent(percent: Int) = Unit
    suspend fun setAutoRoam(enabled: Boolean)
    suspend fun bindTts(profileId: String?)
    suspend fun setAutoSpeak(enabled: Boolean)
    suspend fun setShowInApp(enabled: Boolean)
    suspend fun setShowOutsideApp(enabled: Boolean)
}
