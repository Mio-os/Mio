package com.mine.minechat.core.subagent.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mine.minechat.core.subagent.entity.SubagentMessageEntity
import com.mine.minechat.core.subagent.entity.SubagentSessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SubagentSessionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: SubagentSessionEntity)

    @Query("SELECT * FROM subagent_sessions WHERE id = :id")
    suspend fun getById(id: String): SubagentSessionEntity?

    @Query("SELECT * FROM subagent_sessions WHERE parentSessionId = :parentSessionId ORDER BY createdAt DESC")
    fun observeByParent(parentSessionId: String): Flow<List<SubagentSessionEntity>>

    /** 启动对账：上次进程死亡遗留的 RUNNING → INTERRUPTED。 */
    @Query(
        "UPDATE subagent_sessions SET status = 'INTERRUPTED', finishedAt = :now, " +
            "error = '进程中断（应用被杀），本次执行已失联' WHERE status = 'RUNNING'",
    )
    suspend fun markRunningAsInterrupted(now: Long)

    @Query("DELETE FROM subagent_sessions WHERE parentSessionId = :parentSessionId")
    suspend fun deleteByParent(parentSessionId: String)

    /** 超出保留帽的会话 id（按创建时间倒序第 keep 条之后）。 */
    @Query(
        "SELECT id FROM subagent_sessions WHERE parentSessionId = :parentSessionId " +
            "ORDER BY createdAt DESC LIMIT -1 OFFSET :keep",
    )
    suspend fun idsBeyondKeep(parentSessionId: String, keep: Int): List<String>

    @Query("DELETE FROM subagent_sessions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}

@Dao
interface SubagentMessageDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(messages: List<SubagentMessageEntity>)

    @Query("SELECT * FROM subagent_messages WHERE subagentId = :subagentId ORDER BY seq ASC")
    suspend fun getBySubagent(subagentId: String): List<SubagentMessageEntity>

    /** 只读页面实时观察（子代理运行中逐步落 transcript，页面跟着刷新）。 */
    @Query("SELECT * FROM subagent_messages WHERE subagentId = :subagentId ORDER BY seq ASC")
    fun observeBySubagent(subagentId: String): Flow<List<SubagentMessageEntity>>

    @Query("DELETE FROM subagent_messages WHERE subagentId IN (:subagentIds)")
    suspend fun deleteBySubagents(subagentIds: List<String>)
}
