package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.McpServerEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface McpServerDao {
    @Query("SELECT * FROM mcp_server ORDER BY sort_order ASC, created_at ASC")
    fun observeAll(): Flow<List<McpServerEntity>>

    @Query("SELECT * FROM mcp_server WHERE id = :id")
    suspend fun getById(id: String): McpServerEntity?

    @Upsert
    suspend fun upsert(server: McpServerEntity)

    @Delete
    suspend fun delete(server: McpServerEntity)
}