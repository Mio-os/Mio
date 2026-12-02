package com.mine.mio.core.memory.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mine.mio.core.memory.entity.MemoryChangeEntity

@Dao
interface MemoryChangeDao {
    @Insert
    suspend fun insert(rows: List<MemoryChangeEntity>)

    @Query("SELECT DISTINCT source_message FROM memory_changes WHERE source_session=:session AND forgotten=1 AND source_message != ''")
    suspend fun forgottenSources(session: String): List<String>

    @Query("SELECT * FROM memory_changes WHERE scope_type=:type AND scope_id=:scope AND category=:category AND file_name=:name AND fact_key=:fact ORDER BY id DESC LIMIT 1")
    suspend fun latest(type: String, scope: String, category: String, name: String, fact: String): MemoryChangeEntity?

    @Query("UPDATE memory_changes SET summary='', forgotten=1 WHERE lineage=:lineage")
    suspend fun forget(lineage: String)

    @Query("DELETE FROM memory_changes WHERE scope_type=:type AND scope_id=:scope")
    suspend fun deleteScope(type: String, scope: String)
}
