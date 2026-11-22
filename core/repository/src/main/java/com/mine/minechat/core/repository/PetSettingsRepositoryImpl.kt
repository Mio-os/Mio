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
    override suspend fun bindTts(profileId: String?) = store.bindTts(profileId)
    override suspend fun setAutoSpeak(enabled: Boolean) = store.setAutoSpeak(enabled)
    override suspend fun setShowInApp(enabled: Boolean) = store.setShowInApp(enabled)
    override suspend fun setShowOutsideApp(enabled: Boolean) = store.setShowOutsideApp(enabled)
}
