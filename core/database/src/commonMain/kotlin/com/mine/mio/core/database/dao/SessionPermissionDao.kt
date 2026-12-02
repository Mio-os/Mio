package com.mine.mio.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.mio.core.database.entity.SessionPermissionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionPermissionDao {
    @Query("SELECT * FROM session_permission")
    fun observeAll(): Flow<List<SessionPermissionEntity>>

    @Upsert
    suspend fun upsert(entity: SessionPermissionEntity)

    @Query("DELETE FROM session_permission WHERE session_id = :sessionId")
    suspend fun delete(sessionId: String)

    @Query("DELETE FROM session_permission WHERE session_id NOT IN (:sessionIds)")
    suspend fun deleteNotIn(sessionIds: List<String>)

    @Query("DELETE FROM session_permission")
    suspend fun deleteAll()
}
