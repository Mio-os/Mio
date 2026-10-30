package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.VoiceSettingsDataStore
import com.mine.minechat.core.domain.repository.VoiceSettingsRepository
import com.mine.minechat.core.model.VoiceSettings
import kotlinx.coroutines.flow.Flow

/** 语音配置实现：委托 [VoiceSettingsDataStore]（preferences 落盘，独立文件 voice_settings）。 */
class VoiceSettingsRepositoryImpl(
    private val dataStore: VoiceSettingsDataStore,
) : VoiceSettingsRepository {

    override val settings: Flow<VoiceSettings> = dataStore.settings

    override suspend fun setTtsProvider(providerId: String) = dataStore.setTtsProvider(providerId)

    override suspend fun setTtsModel(model: String) = dataStore.setTtsModel(model)

    override suspend fun setTtsVoice(voice: String) = dataStore.setTtsVoice(voice)

    override suspend fun setTtsFormat(format: String) = dataStore.setTtsFormat(format)

    override suspend fun setTtsMaxChars(raw: Int) = dataStore.setTtsMaxChars(raw)

    override suspend fun setAsrProvider(providerId: String) = dataStore.setAsrProvider(providerId)

    override suspend fun setAsrModel(model: String) = dataStore.setAsrModel(model)
}
