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

    // 清扫指不到模型行的悬空软引用：删模型/删提供商后同事务调用，把引用写回「未配置」；返回受影响行数仅供排查。
    @Transaction
    suspend fun clearOrphanModelRefs(): Int =
        clearOrphanModelId() + clearOrphanCompressModelId() + clearOrphanImageModelId()

    @Query(
        "UPDATE assistant SET model_id = NULL " +
            "WHERE model_id IS NOT NULL AND model_id <> '' AND model_id NOT IN (SELECT id FROM model)",
    )
    suspend fun clearOrphanModelId(): Int

    // 压缩/生图模型引用住 config_snapshot payload，清扫打 payload 列（json1 扩展 minSdk 26 起自带）。
    @Query(
        "UPDATE config_snapshot SET payload = json_set(payload, '$.compressModelId', '') " +
            "WHERE scope = 'ASSISTANT' " +
            "AND json_extract(payload, '$.compressModelId') <> '' " +
            "AND json_extract(payload, '$.compressModelId') NOT IN (SELECT id FROM model)",
    )
    suspend fun clearOrphanCompressModelId(): Int

    @Query(
        "UPDATE config_snapshot SET payload = json_set(payload, '$.imageModelId', '') " +
            "WHERE scope = 'ASSISTANT' " +
            "AND json_extract(payload, '$.imageModelId') <> '' " +
            "AND json_extract(payload, '$.imageModelId') NOT IN (SELECT id FROM model)",
    )
    suspend fun clearOrphanImageModelId(): Int
}