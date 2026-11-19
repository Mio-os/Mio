package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.dao.RegexScriptDao
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.entity.RegexGroupEntity
import com.mine.minechat.core.database.entity.RegexScriptEntity
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

class RegexRepositoryImpl(
    private val scripts: RegexScriptDao,
    private val db: MineChatDatabase,
) : RegexRepository {
    private val groups = db.regexGroupDao()

    override val globalScripts: Flow<List<RegexScript>> =
        scripts.observeGlobal().map { rows -> rows.map { it.toDomain() } }

    override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> =
        scripts.observeByOwner(assistantId).map { rows -> rows.map { it.toDomain(assistantId) } }

    override fun observeByPreset(presetId: String): Flow<List<RegexScript>> =
        scripts.observeByPreset(presetId).map { rows -> rows.map { it.toDomain() } }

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
        scripts.getByPreset(presetId).map { it.toDomain() }

    override suspend fun getById(id: String): RegexScript? = scripts.getById(id)?.withOwner()

    override suspend fun getByIds(ids: List<String>): List<RegexScript> {
        if (ids.isEmpty()) return emptyList()
        val byId = scripts.getByIds(ids).associateBy { it.id }
        return ids.distinct().mapNotNull { byId[it]?.withOwner() }
    }

    private suspend fun RegexScriptEntity.withOwner() = toDomain(groupId?.let { groups.getById(it)?.ownerAssistantId })

    override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> =
        scripts.getByOwner(assistantId).map { it.toDomain(assistantId) }

    override suspend fun upsert(script: RegexScript) {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val existing = scripts.getById(script.id)
            val groupId = if (script.presetId == null) groupFor(script, now) else null
            val order = if (existing != null && existing.groupId == groupId && existing.presetId == script.presetId) {
                script.sortOrder.takeIf { it >= 0 } ?: existing.sortOrder
            } else if (groupId != null) scripts.nextOrder(groupId) else scripts.nextPresetOrder(requireNotNull(script.presetId))
            scripts.upsert(script.copy(groupId = groupId, sortOrder = order).toEntity(existing?.createdAt ?: now, now))
        }
    }

    private suspend fun groupFor(script: RegexScript, now: Long): String {
        val ownerId = script.ownerAssistantId
        if (ownerId != null) {
            return groups.getByOwner(ownerId)?.id ?: ensureGroup("assistant-regex:$ownerId", "私有正则", now, ownerId)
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
