package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mine.minechat.core.database.entity.RunTerminalEntity

@Dao
interface RunTerminalDao {
    @Query("SELECT * FROM run_terminal")
    suspend fun load(): List<RunTerminalEntity>

    @Query("SELECT state FROM run_terminal WHERE run_id = :runId")
    suspend fun state(runId: String): String?

    @Insert
    suspend fun insert(record: RunTerminalEntity)
}
