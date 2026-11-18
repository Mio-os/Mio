package com.mine.minechat.core.repository.generation

import com.mine.minechat.core.datastore.AdvancedImageProfileStore
import com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

class AdvancedImageProfiles(private val store: AdvancedImageProfileStore) : AdvancedImageProfileRepository {
    private val json = Json { ignoreUnknownKeys = true }
    override val profiles = store.records.map { rows ->
        rows.map { json.decodeFromString<AdvancedImageProfile>(it) }.sortedWith(compareBy({ it.name }, { it.id }))
    }
    override suspend fun save(profile: AdvancedImageProfile) = store.write(profile.id, json.encodeToString(profile))
    override suspend fun delete(id: String) = store.write(id, null)
}
