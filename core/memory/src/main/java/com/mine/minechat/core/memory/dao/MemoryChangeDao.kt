package com.mine.minechat.core.memory.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mine.minechat.core.memory.entity.MemoryChangeEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MemoryChangeDao {
    @Insert
    suspend fun insert(rows: List<MemoryChangeEntity>)

    @Query("SELECT * FROM memory_changes WHERE scopeType=:type AND scopeId=:scope ORDER BY at DESC, id DESC LIMIT 100")
    fun observe(type: String, scope: String): Flow<List<MemoryChangeEntity>>

    @Query("SELECT DISTINCT sourceMessage FROM memory_changes WHERE sourceSession=:session AND forgotten=1 AND sourceMessage != ''")
    suspend fun forgottenSources(session: String): List<String>

    @Query("SELECT * FROM memory_changes WHERE scopeType=:type AND scopeId=:scope AND category=:category AND fileName=:name AND factKey=:fact ORDER BY id DESC LIMIT 1")
    suspend fun latest(type: String, scope: String, category: String, name: String, fact: String): MemoryChangeEntity?

    @Query("UPDATE memory_changes SET summary='', forgotten=1 WHERE lineage=:lineage")
    suspend fun forget(lineage: String)

    @Query("DELETE FROM memory_changes WHERE scopeType=:type AND scopeId=:scope")
    suspend fun deleteScope(type: String, scope: String)
}
