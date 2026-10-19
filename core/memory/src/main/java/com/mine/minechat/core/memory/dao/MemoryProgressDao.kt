package com.mine.minechat.core.memory.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mine.minechat.core.memory.entity.MemoryProgressEntity

/** 整理进度 DAO（消息 id 锚，方案 D5）。 */
@Dao
interface MemoryProgressDao {

    /** 该域已整理过的消息 id 集（整理器一次拉全、内存做差集）。 */
    @Query("SELECT message_id FROM memory_progress WHERE scope_type = :scopeType AND scope_id = :scopeId")
    suspend fun getConsolidatedMessageIds(scopeType: String, scopeId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<MemoryProgressEntity>)

    /** SESSION 域进度按会话清（会话记忆清理）。 */
    @Query("DELETE FROM memory_progress WHERE scope_type = 'SESSION' AND scope_id = :sessionId")
    suspend fun deleteSessionProgress(sessionId: String)

    /** GLOBAL 域进度按消息 id 清（会话删除时防悬挂，分批调用）。 */
    @Query("DELETE FROM memory_progress WHERE scope_type = 'GLOBAL' AND message_id IN (:messageIds)")
    suspend fun deleteGlobalProgressByMessages(messageIds: List<String>)
}
