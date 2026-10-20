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
}
