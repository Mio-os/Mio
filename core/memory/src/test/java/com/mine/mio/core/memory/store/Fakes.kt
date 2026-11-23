package com.mine.mio.core.memory.store

import com.mine.mio.core.memory.dao.MemoryFileDao
import com.mine.mio.core.memory.dao.MemoryScopeRow
import com.mine.mio.core.memory.entity.MemoryFileEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

// 测试用内存 DAO（语义镜像 Room SQL；键 = scope+category+name 四元组）。
class FakeMemoryFileDao : MemoryFileDao {
    val files = mutableMapOf<QuadrupleKey, MemoryFileEntity>()

    override suspend fun listNonGlobalScopes(): List<MemoryScopeRow> =
        files.values.filter { it.scopeType != "GLOBAL" }
            .map { MemoryScopeRow(it.scopeType, it.scopeId) }
            .distinct()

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
    ) {
        val key = QuadrupleKey(scopeType, scopeId, category, name)
        files[key]?.let { files[key] = it.copy(pinned = pinned) }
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

    override suspend fun maxSortOrder(scopeType: String, scopeId: String, category: String): Int? =
        files.values
            .filter { it.scopeType == scopeType && it.scopeId == scopeId && it.category == category }
            .maxOfOrNull { it.sortOrder }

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

// 沉淀历史假 DAO（insert 全存；查询倒序限量；清空按 scope 键）。
