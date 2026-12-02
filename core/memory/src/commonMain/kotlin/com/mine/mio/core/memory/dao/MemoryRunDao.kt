package com.mine.mio.core.memory.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

// 记忆提取游标与自动化记忆回执清理。
@Dao
interface MemoryRunDao {

    @Query("SELECT EXISTS(SELECT 1 FROM memory_progress WHERE scope_type = 'AUTOMATION_RUN' AND scope_id = :runId)")
    suspend fun hasRunReceipt(runId: String): Boolean

    @Query("SELECT message_id FROM memory_progress WHERE scope_type = 'EXTRACT_CURSOR' AND scope_id = :sessionId ORDER BY consolidated_at DESC LIMIT 1")
    suspend fun getExtractionCursor(sessionId: String): String?

    @Query("DELETE FROM memory_progress WHERE scope_type = 'EXTRACT_CURSOR' AND scope_id = :sessionId")
    suspend fun clearExtractionCursor(sessionId: String)

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun insertReceipt(receipt: com.mine.mio.core.memory.entity.MemoryProgressEntity)

    // 保留活跃提取游标，仅清扫历史过期回执行。
    @Query("DELETE FROM memory_progress WHERE scope_type != 'EXTRACT_CURSOR' AND consolidated_at < :cutoff")
    suspend fun deleteExpiredWindowReceipts(cutoff: Long)
}
