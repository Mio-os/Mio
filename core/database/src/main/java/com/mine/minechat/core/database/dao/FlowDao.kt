package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.FlowEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FlowDao {
    @Query("SELECT * FROM flow ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<FlowEntity>>

    @Query("SELECT * FROM flow WHERE id = :id")
    suspend fun getById(id: String): FlowEntity?

    @Upsert
    suspend fun upsert(flow: FlowEntity)

    @Query("DELETE FROM flow WHERE id = :id")
    suspend fun deleteById(id: String)
}
