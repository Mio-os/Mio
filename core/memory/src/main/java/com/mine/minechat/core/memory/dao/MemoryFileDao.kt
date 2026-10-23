package com.mine.minechat.core.memory.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import kotlinx.coroutines.flow.Flow

/** 记忆文件 DAO（三级同构文件库：四元组主键 scope+category+name）。 */
@Dao
interface MemoryFileDao {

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

    @Query("DELETE FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId")
    suspend fun deleteByScope(scopeType: String, scopeId: String)

    /** 常驻开关 + 池内顺序一次写（只改两列，不碰 content / updated_at）。 */
    @Query(
        "UPDATE memory_file SET pinned = :pinned, sort_order = :sortOrder " +
            "WHERE scope_type = :scopeType AND scope_id = :scopeId AND category = :category AND name = :name",
    )
    suspend fun setPinned(
        scopeType: String,
        scopeId: String,
        category: String,
        name: String,
        pinned: Boolean,
        sortOrder: Int,
    )

    /** 池内注入顺序（拖拽结束一次性写回；只改 sort_order）。 */
    @Query(
        "UPDATE memory_file SET sort_order = :sortOrder WHERE scope_type = :scopeType AND scope_id = :scopeId " +
            "AND category = :category AND name = :name",
    )
    suspend fun setSortOrder(scopeType: String, scopeId: String, category: String, name: String, sortOrder: Int)

    /** 池装配用：该级该栏的常驻文件，按 sort_order 升序（同值按 name 兜底稳定）。 */
    @Query(
        "SELECT * FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId " +
            "AND category = :category AND pinned = 1 ORDER BY sort_order, name",
    )
    suspend fun getPinned(scopeType: String, scopeId: String, category: String): List<MemoryFileEntity>
}
