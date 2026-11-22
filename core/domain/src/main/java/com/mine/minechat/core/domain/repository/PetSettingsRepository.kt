package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetRenderResolution
import com.mine.minechat.core.model.PetSettings
import com.mine.minechat.core.model.PetSpeechSettings
import kotlinx.coroutines.flow.Flow

interface PetSettingsRepository {
    val settings: Flow<PetSettings>
    suspend fun bind(binding: PetBinding)
    suspend fun selectModel(path: String?)
    suspend fun setResolution(resolution: PetRenderResolution)
    fun observeSpeech(assistantId: String): Flow<PetSpeechSettings>
    suspend fun bindTts(assistantId: String, profileId: String?)
    suspend fun setAutoSpeak(assistantId: String, enabled: Boolean)
}
