package com.mine.minechat.core.memory.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import kotlinx.coroutines.flow.Flow

/** 记忆文件 DAO（GLOBAL / ASSISTANT 域 markdown 文件库）。 */
@Dao
interface MemoryFileDao {

    @Query("SELECT * FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId ORDER BY path")
    fun observeByScope(scopeType: String, scopeId: String): Flow<List<MemoryFileEntity>>

    @Query("SELECT * FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId ORDER BY path")
    suspend fun getByScope(scopeType: String, scopeId: String): List<MemoryFileEntity>

    @Query(
        "SELECT * FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId AND path = :path",
    )
    suspend fun getFile(scopeType: String, scopeId: String, path: String): MemoryFileEntity?

    @Upsert
    suspend fun upsert(entity: MemoryFileEntity)

    @Query("DELETE FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId AND path = :path")
    suspend fun delete(scopeType: String, scopeId: String, path: String)

    @Query("DELETE FROM memory_file WHERE scope_type = :scopeType AND scope_id = :scopeId")
    suspend fun deleteByScope(scopeType: String, scopeId: String)
}
