package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.dao.RegexScriptDao
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 正则脚本仓库实现：单表 `regex_scripts`（三来源用列区分，无明细子表，流即完整对象）。
 * [getByIds] 保持入参 id 顺序、缺失跳过（助手引用的全局正则按引用序解析）。
 */
class RegexRepositoryImpl(
    private val regexScriptDao: RegexScriptDao,
    private val db: MineChatDatabase,
) : RegexRepository {

    override val globalScripts: Flow<List<RegexScript>> =
        regexScriptDao.observeGlobal().map { list -> list.map { it.toDomain() } }

    override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> =
        regexScriptDao.observeByOwner(assistantId).map { list -> list.map { it.toDomain() } }

    override fun observeByPreset(presetId: String): Flow<List<RegexScript>> =
        regexScriptDao.observeByPreset(presetId).map { list -> list.map { it.toDomain() } }

    override fun observeByGroup(groupId: String): Flow<List<RegexScript>> =
        regexScriptDao.observeByGroup(groupId).map { list -> list.map { it.toDomain() } }

    override suspend fun getByPreset(presetId: String): List<RegexScript> =
        regexScriptDao.getByPreset(presetId).map { it.toDomain() }

    override suspend fun getById(id: String): RegexScript? =
        regexScriptDao.getById(id)?.toDomain()

    override suspend fun getByIds(ids: List<String>): List<RegexScript> {
        if (ids.isEmpty()) return emptyList()
        val byId = regexScriptDao.getByIds(ids).associateBy { it.id }
        return ids.mapNotNull { id -> byId[id]?.toDomain() }
    }

    override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> =
        regexScriptDao.getByOwner(assistantId).map { it.toDomain() }

    override suspend fun upsert(script: RegexScript) {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val existing = regexScriptDao.getById(script.id)
            regexScriptDao.upsert(
                script.toEntity(
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                ),
            )
        }
    }

    override suspend fun delete(id: String) {
        regexScriptDao.deleteById(id)
    }
}
