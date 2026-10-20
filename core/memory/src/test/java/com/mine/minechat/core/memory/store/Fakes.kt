package com.mine.minechat.core.memory.store

import com.mine.minechat.core.memory.dao.MemoryFileDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.memory.dao.MemorySceneDao
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemoryProgressEntity
import com.mine.minechat.core.memory.entity.MemoryRunEntity
import com.mine.minechat.core.memory.entity.MemorySceneEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** 测试用内存 DAO 三件（语义镜像 Room SQL：场景版本倒排 / trim 保最新 N 版）。 */
class FakeMemoryFileDao : MemoryFileDao {
    val files = mutableMapOf<Triple<String, String, String>, MemoryFileEntity>()

    override fun observeByScope(scopeType: String, scopeId: String): Flow<List<MemoryFileEntity>> =
        flow { emit(getByScope(scopeType, scopeId)) }

    override suspend fun getByScope(scopeType: String, scopeId: String): List<MemoryFileEntity> =
        files.values.filter { it.scopeType == scopeType && it.scopeId == scopeId }.sortedBy { it.path }

    override suspend fun getFile(scopeType: String, scopeId: String, path: String): MemoryFileEntity? =
        files[Triple(scopeType, scopeId, path)]

    override suspend fun upsert(entity: MemoryFileEntity) {
        files[Triple(entity.scopeType, entity.scopeId, entity.path)] = entity
    }

    override suspend fun delete(scopeType: String, scopeId: String, path: String) {
        files.remove(Triple(scopeType, scopeId, path))
    }

    override suspend fun deleteByScope(scopeType: String, scopeId: String) {
        files.keys.removeAll { it.first == scopeType && it.second == scopeId }
    }
}

class FakeMemorySceneDao : MemorySceneDao {
    val scenes = mutableListOf<MemorySceneEntity>()

    override suspend fun getVersionsOfSession(sessionId: String): List<MemorySceneEntity> =
        scenes.filter { it.sessionId == sessionId }.sortedByDescending { it.createdAt }

    override suspend fun insert(entity: MemorySceneEntity) {
        scenes += entity
    }

    override suspend fun trimToRecent(sessionId: String, keep: Int) {
        val keepIds = getVersionsOfSession(sessionId).take(keep).map { it.id }.toSet()
        scenes.removeAll { it.sessionId == sessionId && it.id !in keepIds }
    }

    override suspend fun deleteBySession(sessionId: String) {
        scenes.removeAll { it.sessionId == sessionId }
    }
}

class FakeMemoryProgressDao : MemoryProgressDao {
    val rows = mutableListOf<MemoryProgressEntity>()

    override suspend fun getConsolidatedMessageIds(scopeType: String, scopeId: String): List<String> =
        rows.filter { it.scopeType == scopeType && it.scopeId == scopeId }.map { it.messageId }

    override suspend fun insertAll(entities: List<MemoryProgressEntity>) {
        rows += entities
        // REPLACE 语义：同主键不重复
        rows.distinctBy { Triple(it.scopeType, it.scopeId, it.messageId) }.let { rows.clear(); rows.addAll(it) }
    }

    override suspend fun deleteSessionProgress(sessionId: String) {
        rows.removeAll { it.scopeType == "SESSION" && it.scopeId == sessionId }
    }

    override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>) {
        rows.removeAll { it.scopeType == "GLOBAL" && it.messageId in messageIds }
    }
}

/** 沉淀历史假 DAO（insert 全存；查询倒序限量；清空按 scope 键）。 */
class FakeMemoryRunDao : MemoryRunDao {
    private val state = MutableStateFlow<List<MemoryRunEntity>>(emptyList())

    val inserted = mutableListOf<MemoryRunEntity>()

    override suspend fun insert(entity: MemoryRunEntity) {
        inserted += entity
        state.value = (state.value + entity)
    }

    override fun runsByScope(scopeType: String, scopeId: String): Flow<List<MemoryRunEntity>> =
        state.map { rows ->
            rows.filter { it.scopeType == scopeType && it.scopeId == scopeId }
                .sortedByDescending { it.finishedAt }
                .take(MemoryRunDao.LIMIT)
        }

    override suspend fun clearByScope(scopeType: String, scopeId: String) {
        state.value = state.value.filterNot { it.scopeType == scopeType && it.scopeId == scopeId }
    }
}
