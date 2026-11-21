package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetSettings
import kotlinx.coroutines.flow.Flow

interface PetSettingsRepository {
    val settings: Flow<PetSettings>
    suspend fun bind(binding: PetBinding)
    suspend fun saveSessionIfPending(binding: PetBinding, sessionId: String)
    suspend fun setAutoSpeak(enabled: Boolean)
    suspend fun selectModel(path: String)
}
