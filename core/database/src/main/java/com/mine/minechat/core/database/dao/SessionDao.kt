package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.SessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Query("SELECT * FROM session WHERE assistant_id = :assistantId ORDER BY pinned DESC, updated_at DESC")
    fun observeByAssistant(assistantId: String): Flow<List<SessionEntity>>

    @Query("SELECT * FROM session WHERE id = :id")
    suspend fun getById(id: String): SessionEntity?

    @Query("SELECT * FROM session WHERE id = :id")
    fun observeById(id: String): Flow<SessionEntity?>

    @Upsert
    suspend fun upsert(session: SessionEntity)

    @Query("DELETE FROM session WHERE id = :id")
    suspend fun deleteById(id: String)

    /** 更新「最后消息时间」，用于会话列表按活跃度排序 */
    @Query("UPDATE session SET updated_at = :timestamp WHERE id = :id")
    suspend fun touch(id: String, timestamp: Long)

    /** 置顶 / 取消置顶（批量） */
    @Query("UPDATE session SET pinned = :pinned WHERE id IN (:ids)")
    suspend fun setPinned(ids: List<String>, pinned: Boolean)

    /** 重命名会话标题 */
    @Query("UPDATE session SET title = :title WHERE id = :id")
    suspend fun rename(id: String, title: String)

    /** 批量删除（级联删各自消息，Room FK CASCADE） */
    @Query("DELETE FROM session WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}