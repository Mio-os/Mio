package com.mine.mio.core.memory.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.mine.mio.core.memory.entity.MemoryFileEntity
import kotlinx.coroutines.flow.Flow

data class MemoryScopeRow(
    val scope_type: String,
    val scope_id: String,
)

// 记忆文件 DAO（三级同构文件库：四元组主键 scope+category+name）。
@Dao
interface MemoryFileDao {

    @Query("SELECT DISTINCT scope_type, scope_id FROM memory_file WHERE scope_type != 'GLOBAL'")
    suspend fun listNonGlobalScopes(): List<MemoryScopeRow>

    @Query("SELECT * FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId ORDER BY name")
    fun observeByScope(scopeType: String, scopeId: String): Flow<List<MemoryFileEntity>>

    @Query("SELECT * FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId ORDER BY name")
    suspend fun getByScope(scopeType: String, scopeId: String): List<MemoryFileEntity>

    @Query(
        "SELECT * FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId " +
            "AND category = :category AND name = :name",
    )
    suspend fun getFile(scopeType: String, scopeId: String, category: String, name: String): MemoryFileEntity?

    @Upsert
    suspend fun upsert(entity: MemoryFileEntity)

    @Query(
        "DELETE FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId " +
            "AND category = :category AND name = :name",
    )
    suspend fun delete(scopeType: String, scopeId: String, category: String, name: String)

    // 原子重命名：单事务内写新删旧，异常时整体回滚不丢原文件。
    @Transaction
    suspend fun replaceRenamed(oldName: String, entity: MemoryFileEntity) {
        upsert(entity)
        delete(entity.scopeType, entity.scopeId, entity.category, oldName)
    }

    @Query("DELETE FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId")
    suspend fun deleteByScope(scopeType: String, scopeId: String)

    // 常驻开关（只改 pinned 一列，不碰 sort_order / content / updated_at）。
    @Query(
        "UPDATE memory_file SET pinned = :pinned " +
            "WHERE scope_type = :scopeType AND scope_id = :scopeId AND category = :category AND name = :name",
    )
    suspend fun setPinned(
        scopeType: String,
        scopeId: String,
        category: String,
        name: String,
        pinned: Boolean,
    )

    // 全列注入顺序（拖拽结束一次性写回；只改 sort_order）。
    @Query(
        "UPDATE memory_file SET sort_order = :sortOrder WHERE scope_type = :scopeType AND scope_id = :scopeId " +
            "AND category = :category AND name = :name",
    )
    suspend fun setSortOrder(scopeType: String, scopeId: String, category: String, name: String, sortOrder: Int)

    // 单事务原子重排：避免逐条 UPDATE 触发 Room 吐出重复 sort_order 的半成品序导致拖拽松手闪回。
    @Transaction
    suspend fun reorder(scopeType: String, scopeId: String, category: String, orderedNames: List<String>) {
        orderedNames.forEachIndexed { index, name ->
            setSortOrder(scopeType, scopeId, category, name, index)
        }
    }

    // 该级该栏现存最大 sort_order（新建文件排尾用；空栏回 null）。
    @Query(
        "SELECT MAX(sort_order) FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId " +
            "AND category = :category",
    )
    suspend fun maxSortOrder(scopeType: String, scopeId: String, category: String): Int?
}
