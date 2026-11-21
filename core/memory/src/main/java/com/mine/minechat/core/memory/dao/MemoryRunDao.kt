package com.mine.minechat.core.memory.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mine.minechat.core.memory.entity.MemoryRunEntity
import kotlinx.coroutines.flow.Flow

// 沉淀历史 DAO（scope 复合键查询；列表弹窗消费，倒序限量）。
@Dao
interface MemoryRunDao {

    @Insert
    suspend fun insert(entity: MemoryRunEntity)

    @Query("SELECT * FROM memory_runs WHERE scopeType = :scopeType AND scopeId = :scopeId ORDER BY finishedAt DESC LIMIT $LIMIT")
    fun runsByScope(scopeType: String, scopeId: String): Flow<List<MemoryRunEntity>>

    @Query("DELETE FROM memory_runs WHERE scopeType = :scopeType AND scopeId = :scopeId")
    suspend fun clearByScope(scopeType: String, scopeId: String)

    // TTL 扫除：finishedAt 早于宽限线的 run 行（过程工件即弃，记忆文件不受影响）。
    @Query("DELETE FROM memory_runs WHERE finishedAt < :cutoff")
    suspend fun deleteExpiredBefore(cutoff: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM memory_progress WHERE scope_type = 'AUTOMATION_RUN' AND scope_id = :runId)")
    suspend fun hasRunReceipt(runId: String): Boolean

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun insertReceipt(receipt: com.mine.minechat.core.memory.entity.MemoryProgressEntity)

    @Query("DELETE FROM memory_progress WHERE scope_type != 'AUTOMATION_RUN' OR consolidated_at < :cutoff")
    suspend fun deleteExpiredWindowReceipts(cutoff: Long)

    companion object {
        // 历史列表上限（弹窗显示量级）。
        const val LIMIT = 50
    }
}
