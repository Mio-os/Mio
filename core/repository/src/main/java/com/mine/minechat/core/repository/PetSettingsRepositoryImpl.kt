package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.PetSettingsDataStore
import com.mine.minechat.core.domain.repository.PetSettingsRepository
import com.mine.minechat.core.model.PetBinding

class PetSettingsRepositoryImpl(private val store: PetSettingsDataStore) : PetSettingsRepository {
    override val settings = store.settings
    override suspend fun bind(binding: PetBinding) = store.bind(binding)
    override suspend fun saveSessionIfPending(binding: PetBinding, sessionId: String) =
        store.saveSessionIfPending(binding, sessionId)
    override suspend fun setAutoSpeak(enabled: Boolean) = store.setAutoSpeak(enabled)
    override suspend fun selectModel(path: String) = store.selectModel(path)
}
