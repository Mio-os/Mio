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

    /**
     * 同 [observeAll] 排序的**直查**（suspend，绕过 Flow）：「刚写完就要读」的路径必须用直查——
     * Flow 的值经 invalidation tracker 异步重发射，upsert 事务返回后 Flow 快照可能仍是写前旧值
     * （首启播种后 bootstrap 兜底读空 = 整块静默跳过，2026-10-15 真机定罪）。
     */
    @Query("SELECT * FROM assistant ORDER BY sort_order ASC, created_at ASC")
    suspend fun getAll(): List<AssistantEntity>

    @Query("SELECT * FROM assistant WHERE id = :id")
    suspend fun getById(id: String): AssistantEntity?

    @Upsert
    suspend fun upsert(assistant: AssistantEntity)

    @Delete
    suspend fun delete(assistant: AssistantEntity)

    /**
     * 清扫指不到任何模型行的**悬空软引用**（2026-09-29）：删模型 / 删提供商（模型随之级联）后调用。
     *
     * 三个引用列都是软引用（无 FK，见 [AssistantEntity] 的口径），所以删模型**必须**配一次清扫；
     * 不清的话助手侧留着指向空处的 id——胶囊显示「未选择」（按 id 查不到），
     * 而按 id 判空的可用性判据会说「已配置」，两处各说各话（真机走查抓到的原貌）。
     *
     * 写回的「未配置」取值与写入路径逐字一致：`model_id` → NULL（`Mappers` 存列时 `ifBlank { null }`）、
     * `compress_model_id` / `image_model_id` → `''`（非空列，默认值即空串）。故清扫过的行与用户手动
     * 「取消选择」的行不可区分。
     *
     * 一条 `@Transaction` 包三个 UPDATE：三列必须同生同死，中途失败留一半 = 又一种半悬空态。
     * 返回受影响行数（= 三个 UPDATE 之和），仅供测试与排查，调用方不消费。
     */
    @Transaction
    suspend fun clearOrphanModelRefs(): Int =
        clearOrphanModelId() + clearOrphanCompressModelId() + clearOrphanImageModelId()

    @Query(
        "UPDATE assistant SET model_id = NULL " +
            "WHERE model_id IS NOT NULL AND model_id <> '' AND model_id NOT IN (SELECT id FROM model)",
    )
    suspend fun clearOrphanModelId(): Int

    // v42：压缩/生图两个模型引用已随配置迁入 config_snapshot（payload JSON），清扫改打 payload 列。
    // json_extract / json_set 依赖 JSON1 扩展——Android 8.0（API 26）起系统 SQLite 自带，本项目 minSdk = 26 ⇒ 可用。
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