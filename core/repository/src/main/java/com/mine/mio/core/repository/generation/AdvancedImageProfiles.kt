package com.mine.mio.core.repository.generation

import com.mine.mio.core.database.dao.MediaProfileDao
import com.mine.mio.core.database.entity.MediaProfileEntity
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.model.generation.AdvancedImageProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal class AdvancedImageProfiles(
    private val dao: MediaProfileDao,
    private val keys: ImageProfileKeys,
    private val graphs: ComfyWorkflowStore? = null,
) : AdvancedImageProfileRepository {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override val profiles = dao.observeByKind(MediaProfileEntity.KIND_IMAGE).map { rows ->
        rows.map { row ->
            val r = json.parseToJsonElement(row.payloadJson).jsonObject
            json.decodeFromJsonElement<AdvancedImageProfile>(graphs?.restore(r) ?: r)
        }.sortedWith(compareBy({ it.name }, { it.id }))
    }.flowOn(Dispatchers.IO)

    override suspend fun access(id: String): AdvancedImageAccess? = withContext(Dispatchers.IO) {
        val entity = dao.getById(id)?.takeIf { it.kind == MediaProfileEntity.KIND_IMAGE } ?: return@withContext null
        val record = json.parseToJsonElement(entity.payloadJson).jsonObject
        val profile = json.decodeFromJsonElement<AdvancedImageProfile>(graphs?.restore(record) ?: record)
        val key = record["sealedKey"]?.jsonPrimitive?.content?.let { keys.open(id, it) }.orEmpty()
        AdvancedImageAccess(profile, key)
    }

    override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = withContext(Dispatchers.IO) {
        require(apiKey.all { it.code in 33..126 }) { "请填写有效的 API Key" }
        val record = buildJsonObject {
            json.encodeToJsonElement(profile).jsonObject.forEach { (field, value) -> put(field, value) }
            if (apiKey.isNotEmpty()) put("sealedKey", keys.seal(profile.id, apiKey))
        }
        val payload = (graphs?.archive(record) ?: record).toString()
        dao.upsert(
            MediaProfileEntity(
                id = profile.id,
                kind = MediaProfileEntity.KIND_IMAGE,
                payloadJson = payload,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    override suspend fun delete(id: String) = dao.delete(id)
}
