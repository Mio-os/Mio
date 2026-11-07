package com.mine.minechat.core.memory.store

import com.mine.minechat.core.memory.dao.MemoryFileDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemoryProgressEntity
import com.mine.minechat.core.memory.entity.MemoryRunEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

// 测试用内存 DAO（语义镜像 Room SQL；键 = scope+category+name 四元组）。
class FakeMemoryFileDao : MemoryFileDao {
    val files = mutableMapOf<QuadrupleKey, MemoryFileEntity>()

    override fun observeByScope(scopeType: String, scopeId: String): Flow<List<MemoryFileEntity>> =
        flow { emit(getByScope(scopeType, scopeId)) }

    override suspend fun getByScope(scopeType: String, scopeId: String): List<MemoryFileEntity> =
        files.values.filter { it.scopeType == scopeType && it.scopeId == scopeId }.sortedBy { it.name }

    override suspend fun getFile(scopeType: String, scopeId: String, category: String, name: String): MemoryFileEntity? =
        files[QuadrupleKey(scopeType, scopeId, category, name)]

    override suspend fun upsert(entity: MemoryFileEntity) {
        files[QuadrupleKey(entity.scopeType, entity.scopeId, entity.category, entity.name)] = entity
    }

    override suspend fun delete(scopeType: String, scopeId: String, category: String, name: String) {
        files.remove(QuadrupleKey(scopeType, scopeId, category, name))
    }

    override suspend fun deleteByScope(scopeType: String, scopeId: String) {
        files.keys.removeAll { it.scopeType == scopeType && it.scopeId == scopeId }
    }

    override suspend fun setPinned(
        scopeType: String,
        scopeId: String,
        category: String,
        name: String,
        pinned: Boolean,
        sortOrder: Int,
    ) {
        val key = QuadrupleKey(scopeType, scopeId, category, name)
        files[key]?.let { files[key] = it.copy(pinned = pinned, sortOrder = sortOrder) }
    }

    override suspend fun setSortOrder(
        scopeType: String,
        scopeId: String,
        category: String,
        name: String,
        sortOrder: Int,
    ) {
        val key = QuadrupleKey(scopeType, scopeId, category, name)
        files[key]?.let { files[key] = it.copy(sortOrder = sortOrder) }
    }

    override suspend fun getPinned(
        scopeType: String,
        scopeId: String,
        category: String,
    ): List<MemoryFileEntity> = files.values
        .filter { it.scopeType == scopeType && it.scopeId == scopeId && it.category == category && it.pinned }
        .sortedWith(compareBy({ it.sortOrder }, { it.name }))

    // 四元组键（scope_type, scope_id, category, name）。
    data class QuadrupleKey(
        val scopeType: String,
        val scopeId: String,
        val category: String,
        val name: String,
    ) {
        val first: String get() = scopeType
        val second: String get() = scopeId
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

// 沉淀历史假 DAO（insert 全存；查询倒序限量；清空按 scope 键）。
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

    override suspend fun deleteExpiredBefore(cutoff: Long) {
        state.value = state.value.filterNot { it.finishedAt < cutoff }
    }
}
