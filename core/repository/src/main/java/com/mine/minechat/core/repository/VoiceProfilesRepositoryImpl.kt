package com.mine.minechat.core.repository

import com.mine.minechat.core.datastore.VoiceProfilesDataStore
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.flow.Flow

/** 语音配置列表实现：委托 [VoiceProfilesDataStore]（JSON 数组落 DataStore，零 schema 变更）。 */
class VoiceProfilesRepositoryImpl(
    private val dataStore: VoiceProfilesDataStore,
) : VoiceProfilesRepository {

    override val profiles: Flow<List<VoiceProfile>> = dataStore.profiles

    override suspend fun save(profiles: List<VoiceProfile>) = dataStore.save(profiles)
}
