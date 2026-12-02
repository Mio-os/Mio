package com.mine.mio.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.mio.core.database.entity.ServerSettingEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ServerSettingDao {
    @Query("SELECT * FROM server_setting WHERE namespace = :namespace ORDER BY `key` ASC")
    fun observeNamespace(namespace: String): Flow<List<ServerSettingEntity>>

    @Query("SELECT * FROM server_setting WHERE namespace = :namespace ORDER BY `key` ASC")
    suspend fun getNamespace(namespace: String): List<ServerSettingEntity>

    @Query("SELECT value FROM server_setting WHERE namespace = :namespace AND `key` = :key LIMIT 1")
    fun observeValue(namespace: String, key: String): Flow<String?>

    @Query("SELECT value FROM server_setting WHERE namespace = :namespace AND `key` = :key LIMIT 1")
    suspend fun getValue(namespace: String, key: String): String?

    @Upsert
    suspend fun upsert(entity: ServerSettingEntity)

    @Query("DELETE FROM server_setting WHERE namespace = :namespace AND `key` = :key")
    suspend fun delete(namespace: String, key: String)
}
