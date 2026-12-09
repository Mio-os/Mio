package com.mine.mio.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.mio.core.database.entity.SessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    // 侧边栏会话列表：只列主会话。
    @Query("SELECT * FROM session WHERE assistant_id = :assistantId AND session_type = 'MAIN' ORDER BY pinned DESC, updated_at DESC")
    fun observeByAssistant(assistantId: String): Flow<List<SessionEntity>>

    // 全部主会话（新→旧；自动化任务「指定会话」锚选择器）
    @Query("SELECT * FROM session WHERE session_type = 'MAIN' ORDER BY updated_at DESC")
    fun observeAllMain(): Flow<List<SessionEntity>>

    // 删除回退：某助手最近一条有真实消息的 MAIN 会话（序同列表：置顶优先、活跃优先）
    @Query(
        "SELECT * FROM session WHERE assistant_id = :assistantId AND session_type = 'MAIN' " +
            "AND id IN (SELECT session_id FROM message) " +
            "ORDER BY pinned DESC, updated_at DESC LIMIT 1",
    )
    suspend fun latestWithMessages(assistantId: String): SessionEntity?

    // 同一父会话的全部子代理。
    @Query("SELECT * FROM session WHERE parent_session_id = :parentSessionId ORDER BY created_at DESC")
    fun observeChildren(parentSessionId: String): Flow<List<SessionEntity>>

    // 某助手名下全部会话 id（含子会话）。删助手前收集——行随 FK 级联消失，删后就查不到了。
    @Query("SELECT id FROM session WHERE assistant_id = :assistantId")
    suspend fun idsByAssistant(assistantId: String): List<String>

    // 全部主会话 id（Rounds 触发器冷启补评用：逐会话查待整理轮次）。
    @Query("SELECT id FROM session WHERE session_type = 'MAIN'")
    suspend fun mainSessionIds(): List<String>

    // 全部现存会话 id（含主会话与子会话，供存储孤儿手动扫描核对真值）。
    @Query("SELECT id FROM session")
    suspend fun allSessionIds(): List<String>

    // 会话子树 id（含根）：删会话连子代理会话一起删（parent_session_id 是软引用无 FK）。
    @Query(
        "WITH RECURSIVE subtree(id) AS (" +
            "SELECT id FROM session WHERE id = :rootId " +
            "UNION " +
            "SELECT s.id FROM session s JOIN subtree st ON s.parent_session_id = st.id" +
            ") SELECT id FROM subtree",
    )
    suspend fun subtreeIds(rootId: String): List<String>

    // 孤儿扫除：出生锚已指向不存在消息的子会话行整行删除；无锚行不参与（直调面语义永生）。
    @Query(
        "DELETE FROM session WHERE session_type = 'SUBAGENT' AND origin_message_id IS NOT NULL " +
            "AND origin_message_id NOT IN (SELECT id FROM message)",
    )
    suspend fun sweepOrphanChildren()

    // 空行扫除：零消息的 MAIN 会话整行删除；keep = 保活，cutoff = 宽限线（刚建的不误伤）。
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

    // 更新「最后消息时间」，用于会话列表按活跃度排序。
    @Query("UPDATE session SET updated_at = :timestamp WHERE id = :id")
    suspend fun touch(id: String, timestamp: Long)

    // 置顶 / 取消置顶（批量）。
    @Query("UPDATE session SET pinned = :pinned WHERE id IN (:ids)")
    suspend fun setPinned(ids: List<String>, pinned: Boolean)

    // 重命名会话标题。
    @Query("UPDATE session SET title = :title WHERE id = :id")
    suspend fun rename(id: String, title: String)

    // 挂载 / 切换 / 卸载会话角色卡（null = 不挂载助手）。
    @Query("UPDATE session SET assistant_id = :assistantId WHERE id = :id")
    suspend fun setAssistant(id: String, assistantId: String?)

    // 批量删除（级联删各自消息）。
    @Query("DELETE FROM session WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    // 过期派生会话：updated_at 早于宽限线的整行 id，供 TTL 清扫。
    @Query("SELECT id FROM session WHERE session_type = 'SUBAGENT' AND updated_at < :cutoff")
    suspend fun derivedIdsExpiredBefore(cutoff: Long): List<String>

    @Query("SELECT COUNT(*) FROM session WHERE session_type = 'MAIN'")
    suspend fun countMainSessions(): Int

    @Query("SELECT COUNT(*) FROM session WHERE session_type != 'MAIN'")
    suspend fun countDerivedSessions(): Int

    @Query("SELECT assistant_id AS assistantId, COUNT(*) AS count FROM session WHERE session_type = 'MAIN' GROUP BY assistant_id")
    suspend fun countMainByAssistant(): List<AssistantSessionCountRow>
}

data class AssistantSessionCountRow(
    val assistantId: String?,
    val count: Long,
)