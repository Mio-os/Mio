package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.dao.RegexGroupDao
import com.mine.minechat.core.database.dao.RegexScriptDao
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.entity.RegexGroupEntity
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.model.RegexGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.util.UUID

/**
 * 全局正则组仓库实现：组表 `regex_groups` + 成员列 `regex_scripts.group_id`。
 * [groupsWithCount] 由组流与聚合计数流 combine（脚本增删自动回流）；
 * [delete] 在同事务内先删组内脚本再删组行（group_id 无 FK，级联在此保证）。
 */
class RegexGroupRepositoryImpl(
    private val groupDao: RegexGroupDao,
    private val scriptDao: RegexScriptDao,
    private val db: MineChatDatabase,
) : RegexGroupRepository {

    override val groupsWithCount: Flow<List<RegexGroup>> =
        combine(groupDao.observeAll(), groupDao.observeGroupCounts()) { groups, counts ->
            val countByGroup = counts.associate { it.groupId to it.scriptCount }
            groups.map { it.toDomain(countByGroup[it.id] ?: 0) }
        }

    override suspend fun getById(id: String): RegexGroup? =
        groupDao.getById(id)?.toDomain(groupDao.countScripts(id))

    override suspend fun create(name: String): String {
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        groupDao.upsert(RegexGroupEntity(id = id, name = name, createdAt = now, updatedAt = now))
        return id
    }

    override suspend fun rename(id: String, name: String) {
        val existing = groupDao.getById(id) ?: return
        groupDao.upsert(existing.copy(name = name, updatedAt = System.currentTimeMillis()))
    }

    override suspend fun delete(id: String) {
        db.withTransaction {
            scriptDao.deleteByGroupId(id)
            groupDao.deleteById(id)
        }
    }
}
