package com.mine.minechat.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mine.minechat.core.database.entity.SessionEntity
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

    // 子代理面板：某父会话名下的真子代理会话（新→旧）；2026-11-09 面板分家——只列 SUBAGENT，
    // MEMORY/AUTO 各归各的面板（沉淀会话列表 / 自动化页），不再混列。
    @Query("SELECT * FROM session WHERE parent_session_id = :parentSessionId AND session_type = 'SUBAGENT' ORDER BY created_at DESC")
    fun observeChildren(parentSessionId: String): Flow<List<SessionEntity>>

    // 沉淀会话列表（会话域）：某源会话名下的 MEMORY 子会话（新→旧）。
    @Query("SELECT * FROM session WHERE parent_session_id = :parentSessionId AND session_type = 'MEMORY' ORDER BY created_at DESC")
    fun observeMemoryChildren(parentSessionId: String): Flow<List<SessionEntity>>

    // 沉淀会话列表（全局域）：挂 builtin_system 名下的 MEMORY 会话（parent 为空，新→旧）。
    @Query("SELECT * FROM session WHERE parent_session_id IS NULL AND session_type = 'MEMORY' ORDER BY created_at DESC")
    fun observeGlobalMemorySessions(): Flow<List<SessionEntity>>

    // 沉淀会话列表（助手域）：源会话属于该助手的 MEMORY 子会话并集（新→旧）。
    @Query(
        "SELECT * FROM session WHERE session_type = 'MEMORY' AND parent_session_id IN " +
            "(SELECT id FROM session WHERE assistant_id = :assistantId) ORDER BY created_at DESC",
    )
    fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<SessionEntity>>

    // 某助手名下全部会话 id（含子会话）。删助手前收集——行随 FK 级联消失，删后就查不到了。
    @Query("SELECT id FROM session WHERE assistant_id = :assistantId")
    suspend fun idsByAssistant(assistantId: String): List<String>

    // 全部主会话 id（Rounds 触发器冷启补评用：逐会话查待整理轮次）。
    @Query("SELECT id FROM session WHERE session_type = 'MAIN'")
    suspend fun mainSessionIds(): List<String>

    // 父会话的子代理会话 id（删父级联删子用）。
    @Query("SELECT id FROM session WHERE parent_session_id = :parentSessionId AND session_type = 'SUBAGENT'")
    suspend fun childIds(parentSessionId: String): List<String>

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

    // 批量删除（级联删各自消息）。
    @Query("DELETE FROM session WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    // 过期派生会话（子代理/记忆沉淀/自动化）：updated_at 早于宽限线的整行 id，供 TTL 清扫。
    @Query("SELECT id FROM session WHERE session_type IN ('SUBAGENT', 'MEMORY', 'AUTO') AND updated_at < :cutoff")
    suspend fun derivedIdsExpiredBefore(cutoff: Long): List<String>
}