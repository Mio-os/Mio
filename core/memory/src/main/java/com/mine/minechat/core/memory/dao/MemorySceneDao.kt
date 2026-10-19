package com.mine.minechat.core.memory.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mine.minechat.core.memory.entity.MemorySceneEntity

/** 会话状态卡版本链 DAO（SESSION 域，方案 D6：追加版本行 + 锚消息 id）。 */
@Dao
interface MemorySceneDao {

    @Query("SELECT * FROM memory_scene WHERE session_id = :sessionId ORDER BY created_at DESC")
    suspend fun getVersionsOfSession(sessionId: String): List<MemorySceneEntity>

    @Insert
    suspend fun insert(entity: MemorySceneEntity)

    /** 只保留最近 keep 版（裁老防长会话无限增长）。 */
    @Query(
        """
        DELETE FROM memory_scene WHERE session_id = :sessionId AND id NOT IN (
            SELECT id FROM memory_scene WHERE session_id = :sessionId
            ORDER BY created_at DESC LIMIT :keep
        )
        """,
    )
    suspend fun trimToRecent(sessionId: String, keep: Int)

    @Query("DELETE FROM memory_scene WHERE session_id = :sessionId")
    suspend fun deleteBySession(sessionId: String)
}
