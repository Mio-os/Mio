package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.ModelEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {
    /** 全量观察：先按提供商手动顺序（provider.sort_order）分组、组内按模型名字母序——与「提供商页」拖拽顺序一致 */
    @Query(
        """
        SELECT model.* FROM model
        JOIN provider ON model.provider_id = provider.id
        ORDER BY provider.sort_order ASC, model.display_name ASC
        """
    )
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM model WHERE provider_id = :providerId ORDER BY display_name ASC")
    suspend fun getByProvider(providerId: String): List<ModelEntity>

    /** 按类型取全量（语音仓库同步 TTS/ASR 用）。 */
    @Query("SELECT * FROM model WHERE model_type IN (:types)")
    suspend fun getByTypes(types: List<String>): List<ModelEntity>

    @Query("SELECT COUNT(*) FROM model WHERE provider_id = :providerId")
    suspend fun countByProvider(providerId: String): Int

    @Query("SELECT * FROM model WHERE id = :id")
    suspend fun getById(id: String): ModelEntity?

    /** 同提供商下 wire 模型判重（远端目录重复挂载 → 复用既有行主键更新，不另插新行）。 */
    @Query("SELECT id FROM model WHERE provider_id = :providerId AND wire_id = :wireId LIMIT 1")
    suspend fun findIdByWire(providerId: String, wireId: String): String?

    @Upsert
    suspend fun upsert(model: ModelEntity)

    @Query("DELETE FROM model WHERE id = :id")
    suspend fun deleteById(id: String)
}