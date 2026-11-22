package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.PetSettingsDataStore
import com.mine.minechat.core.domain.repository.PetSettingsRepository
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetRenderResolution

class PetSettingsRepositoryImpl(private val store: PetSettingsDataStore) : PetSettingsRepository {
    override val settings = store.settings
    override suspend fun bind(binding: PetBinding) = store.bind(binding)
    override suspend fun selectModel(path: String?) = store.selectModel(path)
    override suspend fun setResolution(resolution: PetRenderResolution) = store.setResolution(resolution)
    override fun observeSpeech(assistantId: String) = store.observeSpeech(assistantId)
    override suspend fun bindTts(assistantId: String, profileId: String?) = store.bindTts(assistantId, profileId)
    override suspend fun setAutoSpeak(assistantId: String, enabled: Boolean) = store.setAutoSpeak(assistantId, enabled)
}
