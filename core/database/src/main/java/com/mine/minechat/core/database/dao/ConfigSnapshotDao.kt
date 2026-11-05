package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.ConfigSnapshotEntity
import kotlinx.coroutines.flow.Flow

// 配置层表 DAO：唯一写入口 @Upsert；查询一律带 scope，防跨层串读。
@Dao
interface ConfigSnapshotDao {

    @Query("SELECT * FROM config_snapshot WHERE scope = :scope AND owner_id = :ownerId LIMIT 1")
    suspend fun get(scope: String, ownerId: String): ConfigSnapshotEntity?

    @Query("SELECT * FROM config_snapshot WHERE scope = :scope AND owner_id = :ownerId LIMIT 1")
    fun observe(scope: String, ownerId: String): Flow<ConfigSnapshotEntity?>

    // 某层的全部行（列表页一次取齐，避免逐会话 N+1）。
    @Query("SELECT * FROM config_snapshot WHERE scope = :scope")
    suspend fun listByScope(scope: String): List<ConfigSnapshotEntity>

    // 某层全部行的订阅（助手列表跟着配置热更新）。
    @Query("SELECT * FROM config_snapshot WHERE scope = :scope")
    fun observeByScope(scope: String): Flow<List<ConfigSnapshotEntity>>

    @Upsert
    suspend fun upsert(entity: ConfigSnapshotEntity)

    @Query("DELETE FROM config_snapshot WHERE scope = :scope AND owner_id = :ownerId")
    suspend fun delete(scope: String, ownerId: String)

    // 批量删（删会话/删助手级联清配置行）。
    @Query("DELETE FROM config_snapshot WHERE scope = :scope AND owner_id IN (:ownerIds)")
    suspend fun deleteByIds(scope: String, ownerIds: List<String>)
}
