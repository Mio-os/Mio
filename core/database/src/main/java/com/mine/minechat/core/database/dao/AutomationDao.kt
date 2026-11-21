package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.AutomationRoundCursorEntity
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

    @Upsert
    suspend fun upsert(entity: AutomationTaskEntity)

    @Query("DELETE FROM automation_tasks WHERE id = :id AND kind != 'SYSTEM'")
    suspend fun delete(id: String): Int

    @Query("DELETE FROM automation_tasks WHERE anchor_id = :anchorId AND kind != 'SYSTEM'")
    suspend fun deleteByAnchor(anchorId: String)

    @Query("""
        UPDATE automation_tasks SET next_fire_at = :nextFireAt,
            last_run_at = COALESCE(:firedAt, last_run_at),
            run_count = run_count + CASE WHEN :firedAt IS NULL THEN 0 ELSE 1 END,
            consecutive_misses = CASE WHEN :firedAt IS NULL THEN consecutive_misses ELSE 0 END
        WHERE id = :id AND enabled = 1 AND updated_at = :updatedAt AND next_fire_at IS :previousFireAt
    """)
    suspend fun advanceSchedule(
        id: String, updatedAt: Long, previousFireAt: Long?, nextFireAt: Long?, firedAt: Long?,
    ): Int
}

// 自动化运行账本：记录、认领、投递恢复与结算。
@Dao
interface AutomationRunDao {
    @Query("SELECT * FROM automation_runs WHERE taskId = :taskId AND trigger_key = :key AND logical_target = :target LIMIT 1")
    suspend fun claimed(taskId: String, key: String, target: String): AutomationRunEntity?

    @Query("SELECT error FROM automation_runs WHERE session_id = :sessionId AND status IN ('FAILED', 'SKIPPED') ORDER BY id DESC LIMIT 1")
    fun observeExecutionError(sessionId: String): kotlinx.coroutines.flow.Flow<String?>

    @androidx.room.Insert
    suspend fun insert(entity: AutomationRunEntity): Long

    @Query("UPDATE automation_runs SET session_id = :sessionId WHERE id = :id AND status = 'RUNNING'")
    suspend fun setTarget(id: Long, sessionId: String)

    @Query("UPDATE automation_runs SET status = :status, error = :error, finished_at = :ended, duration_ms = :duration WHERE id = :id AND status = 'RUNNING'")
    suspend fun finish(id: Long, status: String, error: String?, ended: Long, duration: Long)

    @Query("SELECT * FROM automation_runs WHERE kernel_run_id IS NOT NULL AND status = 'RUNNING'")
    suspend fun unfinishedDeliveries(): List<AutomationRunEntity>

    @Query("DELETE FROM automation_runs WHERE started_at < :cutoff")
    suspend fun deleteExpiredBefore(cutoff: Long)
}

@Dao
interface AutomationRoundCursorDao {
    @Query("SELECT claimed_users FROM automation_round_cursors WHERE task_id = :taskId AND session_id = :sessionId")
    suspend fun claimedUsers(taskId: String, sessionId: String): String?

    @Query("SELECT last_claimed_turn_at FROM automation_round_cursors WHERE task_id = :taskId AND session_id = :sessionId")
    suspend fun lastClaimed(taskId: String, sessionId: String): Long?

    @Upsert
    suspend fun upsert(cursor: AutomationRoundCursorEntity)
}
