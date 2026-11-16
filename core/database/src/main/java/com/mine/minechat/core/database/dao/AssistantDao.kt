package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.AssistantEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AssistantDao {
    @Query("SELECT * FROM assistant ORDER BY sort_order ASC, created_at ASC")
    fun observeAll(): Flow<List<AssistantEntity>>

    // 同 observeAll 排序的直查：刚写完就要读的路径用直查，Flow 快照可能仍是写前旧值。
    @Query("SELECT * FROM assistant ORDER BY sort_order ASC, created_at ASC")
    suspend fun getAll(): List<AssistantEntity>

    @Query("SELECT * FROM assistant WHERE id = :id")
    suspend fun getById(id: String): AssistantEntity?

    @Upsert
    suspend fun upsert(assistant: AssistantEntity)

    @Delete
    suspend fun delete(assistant: AssistantEntity)

    @Transaction
    suspend fun clearOrphanModelRefs(): Int =
        clearOrphanModelOverride("$.chatModelId") + clearOrphanModelOverride("$.compressModelId") +
            clearOrphanModelOverride("$.imageModelId")

    @Query(
        "UPDATE agent_config SET overrides_json = json_set(overrides_json, :path, NULL) " +
            "WHERE json_extract(overrides_json, :path) <> '' " +
            "AND json_extract(overrides_json, :path) NOT IN (SELECT id FROM model)",
    )
    suspend fun clearOrphanModelOverride(path: String): Int
}
