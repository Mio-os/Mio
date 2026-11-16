package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.dao.RegexScriptDao
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.entity.RegexGroupEntity
import com.mine.minechat.core.database.entity.RegexScriptEntity
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalCoroutinesApi::class)
class RegexRepositoryImpl(
    private val scripts: RegexScriptDao,
    private val db: MineChatDatabase,
) : RegexRepository {
    private val groups = db.regexGroupDao()
    private val presets = db.presetDao()

    override val globalScripts: Flow<List<RegexScript>> =
        scripts.observeGlobal().map { rows -> rows.map { it.toDomain() } }

    override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> =
        scripts.observeByOwner(assistantId).map { rows -> rows.map { it.toDomain(assistantId) } }

    override fun observeByPreset(presetId: String): Flow<List<RegexScript>> =
        presets.observeById(presetId).flatMapLatest { preset ->
            observeByGroups(preset?.regexGroupIdsJson.orEmpty().fromJsonArrayString(), null)
                .map { list -> list.map { it.copy(presetId = presetId, scope = com.mine.minechat.core.model.RegexScope.PRESET) } }
        }

    override fun observeByGroup(groupId: String): Flow<List<RegexScript>> =
        scripts.observeByGroup(groupId).map { list ->
            val owner = groups.getById(groupId)?.ownerAssistantId
            list.map { it.toDomain(owner) }
        }

    override fun observeByGroups(groupIds: List<String>, assistantId: String?): Flow<List<RegexScript>> =
        if (groupIds.isEmpty()) flowOf(emptyList()) else scripts.observeByGroups(groupIds.distinct(), assistantId)
            .map { it.inGroupOrder(groupIds) }

    override suspend fun getByGroups(groupIds: List<String>, assistantId: String?): List<RegexScript> =
        if (groupIds.isEmpty()) emptyList() else scripts.getByGroups(groupIds.distinct(), assistantId).inGroupOrder(groupIds)

    private fun List<RegexScriptEntity>.inGroupOrder(groupIds: List<String>): List<RegexScript> {
        val byGroup = groupBy { it.groupId }
        return groupIds.distinct().flatMap { id -> byGroup[id].orEmpty().map { it.toDomain() } }
    }

    override suspend fun getByPreset(presetId: String): List<RegexScript> =
        getByGroups(presets.getById(presetId)?.regexGroupIdsJson.orEmpty().fromJsonArrayString(), null)
            .map { it.copy(presetId = presetId, scope = com.mine.minechat.core.model.RegexScope.PRESET) }

    override suspend fun getById(id: String): RegexScript? = scripts.getById(id)?.withOwner()

    override suspend fun getByIds(ids: List<String>): List<RegexScript> {
        if (ids.isEmpty()) return emptyList()
        val byId = scripts.getByIds(ids).associateBy { it.id }
        return ids.distinct().mapNotNull { byId[it]?.withOwner() }
    }

    private suspend fun RegexScriptEntity.withOwner() = toDomain(groups.getById(groupId)?.ownerAssistantId)

    override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> =
        scripts.getByOwner(assistantId).map { it.toDomain(assistantId) }

    override suspend fun upsert(script: RegexScript) {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val existing = scripts.getById(script.id)
            val groupId = groupFor(script, now)
            val order = if (existing != null && existing.groupId == groupId) {
                script.sortOrder.takeIf { it >= 0 } ?: existing.sortOrder
            } else scripts.nextOrder(groupId)
            scripts.upsert(script.copy(groupId = groupId, sortOrder = order).toEntity(existing?.createdAt ?: now, now))
        }
    }

    private suspend fun groupFor(script: RegexScript, now: Long): String {
        val ownerId = script.ownerAssistantId
        if (ownerId != null) {
            return groups.getByOwner(ownerId)?.id ?: ensureGroup("assistant-regex:$ownerId", "私有正则", now, ownerId)
        }
        val presetId = script.presetId
        if (presetId != null) {
            val preset = checkNotNull(presets.getById(presetId)) { "预设不存在" }
            val refs = preset.regexGroupIdsJson.fromJsonArrayString()
            script.groupId?.takeIf { it in refs }?.let { return it }
            val id = ensureGroup("preset-regex:$presetId", preset.name, now)
            if (id !in refs) presets.upsert(preset.copy(regexGroupIdsJson = (refs + id).toJsonArrayString(), updatedAt = now))
            return id
        }
        return script.groupId ?: ensureGroup("builtin-regex-shared", "未分类", now)
    }

    private suspend fun ensureGroup(id: String, name: String, now: Long, owner: String? = null): String {
        if (groups.getById(id) == null) groups.upsert(RegexGroupEntity(id, name, owner, now, now))
        return id
    }

    override suspend fun delete(id: String) {
        scripts.deleteById(id)
    }
}
