package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetSettings
import kotlinx.coroutines.flow.Flow

interface PetSettingsRepository {
    val settings: Flow<PetSettings>
    suspend fun bind(binding: PetBinding, modelPath: String)
    suspend fun saveSessionIfPending(binding: PetBinding, bindingCode: String?, sessionId: String): Boolean
    suspend fun setAutoSpeak(enabled: Boolean)
}
