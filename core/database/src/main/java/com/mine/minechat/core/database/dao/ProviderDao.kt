package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.ProviderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ProviderDao {
    @Query("SELECT * FROM provider ORDER BY sort_order ASC")
    fun observeAll(): Flow<List<ProviderEntity>>

    /** 非响应式全量快照：语音配置整体回写时做连接匹配（baseUrl+apiKey）用。 */
    @Query("SELECT * FROM provider ORDER BY sort_order ASC")
    suspend fun getAll(): List<ProviderEntity>

    @Query("SELECT * FROM provider WHERE id = :id")
    suspend fun getById(id: String): ProviderEntity?

    @Upsert
    suspend fun upsert(provider: ProviderEntity)

    @Delete
    suspend fun delete(provider: ProviderEntity)

    @Query("DELETE FROM provider WHERE id = :id")
    suspend fun deleteById(id: String)

    /** 拖拽排序：写入单个服务的顺序位 */
    @Query("UPDATE provider SET sort_order = :sortOrder WHERE id = :id")
    suspend fun updateSortOrder(id: String, sortOrder: Int)

    /** 新建追加到末尾用：当前最大 sort_order（空表返回 null）。 */
    @Query("SELECT MAX(sort_order) FROM provider")
    suspend fun maxSortOrder(): Int?
}