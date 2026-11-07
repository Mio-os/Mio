package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.AutomationRunEntity
import com.mine.minechat.core.database.entity.AutomationTaskEntity
import kotlinx.coroutines.flow.Flow

// 自动化任务 DAO：任务 CRUD + 启用面热流。
@Dao
interface AutomationTaskDao {

    @Query("SELECT * FROM automation_tasks ORDER BY kind ASC, updated_at DESC")
    fun observeAll(): Flow<List<AutomationTaskEntity>>

    @Query("SELECT * FROM automation_tasks WHERE id = :id")
    suspend fun getById(id: String): AutomationTaskEntity?

    @Query("SELECT * FROM automation_tasks WHERE enabled = 1")
    suspend fun getEnabled(): List<AutomationTaskEntity>

    @Upsert
    suspend fun upsert(entity: AutomationTaskEntity)

    @Query("DELETE FROM automation_tasks WHERE id = :id AND kind != 'SYSTEM'")
    suspend fun delete(id: String)

    @Query("DELETE FROM automation_tasks WHERE anchor_id = :anchorId")
    suspend fun deleteByAnchor(anchorId: String)

    @Query("UPDATE automation_tasks SET next_fire_at = :nextFireAt, last_run_at = :lastRunAt, run_count = :runCount, consecutive_misses = :misses WHERE id = :id")
    suspend fun updateObservation(id: String, nextFireAt: Long?, lastRunAt: Long?, runCount: Int, misses: Int)
}

// 自动化运行 DAO：run 历史（倒序限量）+ TTL 清扫。
@Dao
interface AutomationRunDao {

    @androidx.room.Insert
    suspend fun insert(entity: AutomationRunEntity): Long

    @Query("SELECT * FROM automation_runs WHERE taskId = :taskId ORDER BY started_at DESC LIMIT :limit")
    fun runsOf(taskId: String, limit: Int = 50): Flow<List<AutomationRunEntity>>

    @Query("DELETE FROM automation_runs WHERE taskId = :taskId")
    suspend fun clearByTask(taskId: String)

    @Query("DELETE FROM automation_runs WHERE started_at < :cutoff")
    suspend fun deleteExpiredBefore(cutoff: Long)
}
