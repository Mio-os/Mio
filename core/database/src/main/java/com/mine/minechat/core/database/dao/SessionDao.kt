package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.SessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    /** 侧边栏会话列表：只列主会话（v39 显式 session_type；不再靠 parent_session_id 是否为空推断）。 */
    @Query("SELECT * FROM session WHERE assistant_id = :assistantId AND session_type = 'MAIN' ORDER BY pinned DESC, updated_at DESC")
    fun observeByAssistant(assistantId: String): Flow<List<SessionEntity>>

    /** 子代理面板：某父会话名下的子代理会话（新→旧）。 */
    @Query("SELECT * FROM session WHERE parent_session_id = :parentSessionId AND session_type = 'SUBAGENT' ORDER BY created_at DESC")
    fun observeChildren(parentSessionId: String): Flow<List<SessionEntity>>

    /** 某助手名下全部会话 id（含 SUBAGENT 子会话）。删助手前收集——行随 FK 级联消失，删后就查不到了。 */
    @Query("SELECT id FROM session WHERE assistant_id = :assistantId")
    suspend fun idsByAssistant(assistantId: String): List<String>

    /** 父会话的子代理会话 id（删父级联删子用）。 */
    @Query("SELECT id FROM session WHERE parent_session_id = :parentSessionId AND session_type = 'SUBAGENT'")
    suspend fun childIds(parentSessionId: String): List<String>

    /**
     * 会话子树 id（含根）：删会话要连子代理会话、孙代一起删。
     * `parent_session_id` 是软引用（无 FK），只删根会留下不可见的子会话行与它们的消息。
     */
    @Query(
        "WITH RECURSIVE subtree(id) AS (" +
            "SELECT id FROM session WHERE id = :rootId " +
            "UNION " +
            "SELECT s.id FROM session s JOIN subtree st ON s.parent_session_id = st.id" +
            ") SELECT id FROM subtree",
    )
    suspend fun subtreeIds(rootId: String): List<String>

    /**
     * 孤儿扫除（v36 行随消息存亡）：出生锚已指向不存在消息的子会话行整行删除
     * （消息随 FK 级联）。挂三个时机：删消息后 / resetAfter 后 / 启动对账。
     * 无锚行（origin_message_id IS NULL）不参与——直调面语义永生，同旧口径。
     */
    @Query(
        "DELETE FROM session WHERE session_type = 'SUBAGENT' AND origin_message_id IS NOT NULL " +
            "AND origin_message_id NOT IN (SELECT id FROM message)",
    )
    suspend fun sweepOrphanChildren()

    /**
     * P9 空行扫除：零消息的 MAIN 会话行整行删除（急建「新聊天」被放弃的尸体）。
     * [keep] = 当前选中（保活）；[cutoff] = 宽限线（创建早于它才扫——刚急建的行不误伤竞态）。
     */
    @Query(
        "DELETE FROM session WHERE session_type = 'MAIN' AND id NOT IN (:keep) AND created_at < :cutoff " +
            "AND id NOT IN (SELECT session_id FROM message)",
    )
    suspend fun sweepEmptySessions(keep: List<String>, cutoff: Long)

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