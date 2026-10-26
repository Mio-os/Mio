package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.ConfigSnapshotEntity
import kotlinx.coroutines.flow.Flow

/**
 * 配置层表 DAO（2026-10-26）：唯一写入口是 `@Upsert`（主键 = `"<scope>:<ownerId>"`），
 * 同层同主恒一行 —— 「读-改-写」的串行化由调用方（`SessionRepositoryImpl.updateConfig`）保证。
 *
 * 查询一律带 `scope`：`GLOBAL` 行 owner_id 为空串，与任何实体 id 都不会撞，
 * 但仍按 scope 过一遍，防将来加新 scope 时串读。
 */
@Dao
interface ConfigSnapshotDao {

    @Query("SELECT * FROM config_snapshot WHERE scope = :scope AND owner_id = :ownerId LIMIT 1")
    suspend fun get(scope: String, ownerId: String): ConfigSnapshotEntity?

    @Query("SELECT * FROM config_snapshot WHERE scope = :scope AND owner_id = :ownerId LIMIT 1")
    fun observe(scope: String, ownerId: String): Flow<ConfigSnapshotEntity?>

    /** 某层的全部行（列表页一次取齐，避免逐会话 N+1）。 */
    @Query("SELECT * FROM config_snapshot WHERE scope = :scope")
    suspend fun listByScope(scope: String): List<ConfigSnapshotEntity>

    /** 某层全部行的**订阅**（助手列表要跟着配置变化热更新，v42）。 */
    @Query("SELECT * FROM config_snapshot WHERE scope = :scope")
    fun observeByScope(scope: String): Flow<List<ConfigSnapshotEntity>>

    @Upsert
    suspend fun upsert(entity: ConfigSnapshotEntity)

    @Query("DELETE FROM config_snapshot WHERE scope = :scope AND owner_id = :ownerId")
    suspend fun delete(scope: String, ownerId: String)

    /** 批量删（删会话/删助手级联清配置行）。 */
    @Query("DELETE FROM config_snapshot WHERE scope = :scope AND owner_id IN (:ownerIds)")
    suspend fun deleteByIds(scope: String, ownerIds: List<String>)
}
