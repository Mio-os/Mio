package com.mine.minechat.core.repository.generation

import com.mine.minechat.core.datastore.VideoProfileStore
import com.mine.minechat.core.domain.repository.VideoProfileRepository
import com.mine.minechat.core.domain.repository.VideoAccess
import com.mine.minechat.core.model.generation.VideoProfile
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal class VideoProfiles(private val store: VideoProfileStore,
    private val keys: VideoProfileKeys = VideoProfileKeys(), private val graphs: ComfyWorkflowStore? = null) : VideoProfileRepository {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    override val profiles = store.records.map { rows ->
        rows.map {
            val r = json.parseToJsonElement(it).jsonObject
            json.decodeFromJsonElement<VideoProfile>(graphs?.restore(r) ?: r)
        }.sortedWith(compareBy({ it.name }, { it.id }))
    }.flowOn(Dispatchers.IO)
    override suspend fun access(id: String): VideoAccess? = withContext(Dispatchers.IO) {
        val record = store.read(id)?.let { json.parseToJsonElement(it).jsonObject } ?: return@withContext null
        val profile = json.decodeFromJsonElement<VideoProfile>(graphs?.restore(record) ?: record)
        val key = record["sealedKey"]?.jsonPrimitive?.content?.let { keys.open(id, it) }.orEmpty()
        VideoAccess(profile, key)
    }
    override suspend fun save(profile: VideoProfile, apiKey: String) = withContext(Dispatchers.IO) {
        require(profile.baseUrl.isNotBlank()) { "请填写本配置的 API 地址" }
        require((apiKey.isNotEmpty() || profile.protocol == com.mine.minechat.core.model.generation.VideoProtocol.COMFYUI) && apiKey.all { it.code in 33..126 }) { "请填写有效的 API Key" }
        val record = buildJsonObject {
            json.encodeToJsonElement(profile).jsonObject.forEach { (field, value) -> put(field, value) }
            if (apiKey.isNotEmpty()) put("sealedKey", keys.seal(profile.id, apiKey))
        }
        store.write(profile.id, (graphs?.archive(record) ?: record).toString())
    }
    override suspend fun delete(id: String) = store.write(id, null)
}
