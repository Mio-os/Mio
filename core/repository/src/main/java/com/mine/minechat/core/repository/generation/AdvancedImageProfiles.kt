package com.mine.minechat.core.repository.generation

import com.mine.minechat.core.datastore.AdvancedImageProfileStore
import com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository
import com.mine.minechat.core.domain.repository.AdvancedImageAccess
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal class AdvancedImageProfiles(private val store: AdvancedImageProfileStore,
    private val keys: ImageProfileKeys = ImageProfileKeys()) : AdvancedImageProfileRepository {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    override val profiles = store.records.map { rows ->
        rows.map { json.decodeFromString<AdvancedImageProfile>(it) }.sortedWith(compareBy({ it.name }, { it.id }))
    }
    override suspend fun access(id: String): AdvancedImageAccess? = withContext(Dispatchers.IO) {
        val record = store.read(id)?.let { json.parseToJsonElement(it).jsonObject } ?: return@withContext null
        val profile = json.decodeFromJsonElement<AdvancedImageProfile>(record)
        val key = record["sealedKey"]?.jsonPrimitive?.content?.let { keys.open(id, it) }.orEmpty()
        AdvancedImageAccess(profile, key)
    }
    override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = withContext(Dispatchers.IO) {
        require(profile.baseUrl.isNotBlank()) { "请填写本配置的 API 地址" }
        require(apiKey.isNotEmpty() && apiKey.all { it.code in 33..126 }) { "请填写有效的 API Key" }
        val record = buildJsonObject {
            json.encodeToJsonElement(profile).jsonObject.forEach { (field, value) -> put(field, value) }
            put("sealedKey", keys.seal(profile.id, apiKey))
        }
        store.write(profile.id, record.toString())
    }
    override suspend fun delete(id: String) = store.write(id, null)
}
