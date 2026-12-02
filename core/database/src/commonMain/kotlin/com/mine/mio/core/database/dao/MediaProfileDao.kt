package com.mine.mio.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.mio.core.database.entity.MediaProfileEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaProfileDao {
    @Query("SELECT * FROM media_profile WHERE kind = :kind ORDER BY updated_at DESC, id ASC")
    fun observeByKind(kind: String): Flow<List<MediaProfileEntity>>

    @Query("SELECT * FROM media_profile WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MediaProfileEntity?

    @Upsert
    suspend fun upsert(entity: MediaProfileEntity)

    @Query("DELETE FROM media_profile WHERE id = :id")
    suspend fun delete(id: String)
}
