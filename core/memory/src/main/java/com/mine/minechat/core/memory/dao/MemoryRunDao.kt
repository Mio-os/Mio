package com.mine.minechat.core.memory.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

// 记忆工具事务凭据与旧运行记录的过期清理。
@Dao
interface MemoryRunDao {

    // TTL 扫除：finishedAt 早于宽限线的 run 行（过程工件即弃，记忆文件不受影响）。
    @Query("DELETE FROM memory_runs WHERE finishedAt < :cutoff")
    suspend fun deleteExpiredBefore(cutoff: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM memory_progress WHERE scope_type = 'AUTOMATION_RUN' AND scope_id = :runId)")
    suspend fun hasRunReceipt(runId: String): Boolean

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun insertReceipt(receipt: com.mine.minechat.core.memory.entity.MemoryProgressEntity)

    @Query("DELETE FROM memory_progress WHERE scope_type != 'AUTOMATION_RUN' OR consolidated_at < :cutoff")
    suspend fun deleteExpiredWindowReceipts(cutoff: Long)
}
