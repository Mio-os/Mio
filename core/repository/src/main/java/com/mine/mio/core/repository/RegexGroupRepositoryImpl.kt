package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.RegexGroupDao
import com.mine.mio.core.database.entity.RegexGroupEntity
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.model.RegexGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.util.UUID

// 全局正则组仓库实现：组表 + 成员列；groupsWithCount 由组流与计数流 combine，
// delete 同事务先删组内脚本再删组行（group_id 无 FK，级联在此保证）
class RegexGroupRepositoryImpl(
    private val groupDao: RegexGroupDao,
) : RegexGroupRepository {

    override val groupsWithCount: Flow<List<RegexGroup>> =
        combine(groupDao.observeAll(), groupDao.observeGroupCounts()) { groups, counts ->
            val countByGroup = counts.associate { it.groupId to it.scriptCount }
            groups.map { it.toDomain(countByGroup[it.id] ?: 0) }
        }

    override suspend fun getById(id: String): RegexGroup? =
        groupDao.getById(id)?.toDomain(groupDao.countScripts(id))

    override suspend fun create(name: String): String = create(name, null)

    override suspend fun create(name: String, ownerAssistantId: String?): String {
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val normalizedOwner = ownerAssistantId?.trim()?.takeIf { it.isNotEmpty() }
        groupDao.upsert(
            RegexGroupEntity(
                id = id,
                name = name,
                ownerAssistantId = normalizedOwner,
                createdAt = now,
                updatedAt = now,
            ),
        )
        return id
    }

    override suspend fun rename(id: String, name: String) {
        val existing = groupDao.getById(id) ?: return
        groupDao.upsert(existing.copy(name = name, updatedAt = System.currentTimeMillis()))
    }

    override suspend fun delete(id: String) {
        groupDao.deleteById(id)
    }
}
