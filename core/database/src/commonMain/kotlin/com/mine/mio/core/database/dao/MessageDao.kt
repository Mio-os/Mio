package com.mine.mio.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import com.mine.mio.core.database.entity.MessageEntity

// 消息树 DAO：承载「多轮 + 版本切换 + 树叉」查询；删消息由 parent_id 自引用级联删子树。
@Dao
interface MessageDao {
    // 取某会话整棵消息树（扁平行，内存按 parent 重组）。
    @Query("SELECT * FROM message WHERE session_id = :sessionId ORDER BY created_at ASC")
    suspend fun getBySession(sessionId: String): List<MessageEntity>

    @Query("""
        SELECT id, parent_id, swipe_group_id, version_index, is_selected, created_at
        FROM message WHERE session_id = :sessionId ORDER BY created_at ASC
    """)
    suspend fun getPath(sessionId: String): List<MessagePathRow>

    @Query("""SELECT id, role, created_at AS time, finished_at AS ended, substr(content,1,100) AS preview,
        prompt_tokens AS input, completion_tokens AS output, stats_request_count AS requests,
        stats_model_time_ms AS modelMs, stats_tool_time_ms AS toolMs, stats_ttft_sum_ms AS firstSum,
        stats_ttft_count AS firstCount FROM message WHERE session_id = :sessionId ORDER BY created_at,id""")
    fun observeHistory(sessionId: String): kotlinx.coroutines.flow.Flow<List<MessageHistoryRow>>

    @Query("SELECT * FROM message WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<MessageEntity>

    // 会话内是否已有任何消息（EXISTS 短路，不拉行）。
    @Query("SELECT EXISTS(SELECT 1 FROM message WHERE session_id = :sessionId)")
    suspend fun hasAnyInSession(sessionId: String): Boolean

    // 单条消息（重生成/切换时读原行取组信息）。
    @Query("SELECT * FROM message WHERE id = :id")
    suspend fun getById(id: String): MessageEntity?

    // 某轮当前激活（显示）的版本。
    @Query("SELECT * FROM message WHERE swipe_group_id = :groupId AND is_selected = 1 LIMIT 1")
    suspend fun getSelectedOfGroup(groupId: String): MessageEntity?

    // 某轮全部版本（左右切换时按 version_index 遍历）。
    @Query("SELECT * FROM message WHERE swipe_group_id = :groupId ORDER BY version_index ASC")
    suspend fun getVersionsOfGroup(groupId: String): List<MessageEntity>

    // 某条消息的孩子（树叉；内存按 swipe_group_id 去重取代表）。
    @Query("SELECT * FROM message WHERE parent_id = :parentId ORDER BY created_at ASC")
    suspend fun getChildren(parentId: String): List<MessageEntity>

    // 把同轮全部版本置为「未选中」（切换选中前的清场）。
    @Query("UPDATE message SET is_selected = 0 WHERE swipe_group_id = :groupId")
    suspend fun clearSelectedOfGroup(groupId: String)

    // 把指定行置为「当前选中」。
    @Query("UPDATE message SET is_selected = 1 WHERE id = :id")
    suspend fun select(id: String)

    // 把 oldParentId 名下全部孩子整体改挂到 newParentId（上下文压缩插/展开摘要各用一次）。
    // newParentId 必须已落库（自引用 FK 即时校验）；excludeId 传新就位节点 id 防自环。
    @Query("UPDATE message SET parent_id = :newParentId WHERE parent_id = :oldParentId AND id != :excludeId")
    suspend fun reparentChildren(oldParentId: String, newParentId: String, excludeId: String)

    @Upsert
    suspend fun upsert(message: MessageEntity)

    // 批量插入（会话分叉/窗口 fork 的事务体：整批新行一次落库，id 均为调用方重铸的新 id）
    @Insert
    suspend fun insertAll(messages: List<MessageEntity>)

    @Query("DELETE FROM message WHERE id = :id")
    suspend fun deleteById(id: String)

    // 主页统计聚合口径：token 不按 is_selected 过滤（烧掉即计）；消息数过滤 is_selected；cached 独立求和不并入 prompt。

    // 主页统计单遍条件聚合：今日/累计 × token/消息数 一次扫描出齐（since = 设备本地零点 epoch millis）。
    // role 过滤值由调用侧传 ChatRole.User.name，不在 SQL 里写字面量（防静默错数）。
    @Query(
        """
        SELECT COALESCE(SUM(prompt_tokens), 0) AS totalPromptTokens,
               COALESCE(SUM(completion_tokens), 0) AS totalCompletionTokens,
               COALESCE(SUM(cached_tokens), 0) AS totalCachedTokens,
               COALESCE(SUM(CASE WHEN created_at >= :since THEN prompt_tokens ELSE 0 END), 0) AS todayPromptTokens,
               COALESCE(SUM(CASE WHEN created_at >= :since THEN completion_tokens ELSE 0 END), 0) AS todayCompletionTokens,
               COALESCE(SUM(CASE WHEN created_at >= :since THEN cached_tokens ELSE 0 END), 0) AS todayCachedTokens,
               COALESCE(SUM(CASE WHEN role = :userRole AND is_selected = 1 THEN 1 ELSE 0 END), 0) AS totalMessages,
               COALESCE(SUM(CASE WHEN role = :userRole AND is_selected = 1 AND created_at >= :since THEN 1 ELSE 0 END), 0) AS todayMessages
        FROM message
        """
    )
    suspend fun loadHomeUsageSnapshot(since: Long, userRole: String): HomeUsageSnapshot

    // 首次建账一次性存量回填查询：关联 session/assistant/model/provider 解析请求用模型 ID（wire_id）。
    @Query(
        """
        SELECT m.created_at AS createdAt,
               m.role AS role,
               m.is_selected AS isSelected,
               COALESCE(s.assistant_id, '') AS assistantId,
               COALESCE(a.name, '') AS assistantName,
               COALESCE(NULLIF(md.wire_id, ''), m.model_id, '') AS modelWireId,
               COALESCE(p.provider_type, '') AS providerType,
               COALESCE(m.prompt_tokens, 0) AS promptTokens,
               COALESCE(m.completion_tokens, 0) AS completionTokens,
               COALESCE(m.cached_tokens, 0) AS cachedTokens,
               COALESCE(m.stats_request_count, 0) AS requestCount,
               COALESCE(m.stats_model_time_ms, 0) AS modelTimeMs,
               COALESCE(m.stats_tool_time_ms, 0) AS toolTimeMs,
               COALESCE(m.stats_ttft_sum_ms, 0) AS ttftSumMs,
               COALESCE(m.stats_ttft_count, 0) AS ttftCount
        FROM message m
        LEFT JOIN session s ON m.session_id = s.id
        LEFT JOIN assistant a ON s.assistant_id = a.id
        LEFT JOIN model md ON m.model_id = md.id
        LEFT JOIN provider p ON md.provider_id = p.id
        """
    )
    suspend fun loadUsageBackfillRows(): List<MessageUsageBackfillRow>
}

data class MessageUsageBackfillRow(
    val createdAt: Long,
    val role: String,
    val isSelected: Boolean,
    val assistantId: String,
    val assistantName: String,
    val modelWireId: String,
    val providerType: String,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val requestCount: Long,
    val modelTimeMs: Long,
    val toolTimeMs: Long,
    val ttftSumMs: Long,
    val ttftCount: Long,
)

// 主页统计单遍聚合行（loadHomeUsageSnapshot 的投影，AS 别名逐字对齐字段名）。
data class HomeUsageSnapshot(
    val totalPromptTokens: Long,
    val totalCompletionTokens: Long,
    val totalCachedTokens: Long,
    val todayPromptTokens: Long,
    val todayCompletionTokens: Long,
    val todayCachedTokens: Long,
    val totalMessages: Long,
    val todayMessages: Long,
)
data class MessagePathRow(
    val id: String,
    @ColumnInfo(name = "parent_id") val parentId: String?,
    @ColumnInfo(name = "swipe_group_id") val swipeGroupId: String?,
    @ColumnInfo(name = "version_index") val versionIndex: Int,
    @ColumnInfo(name = "is_selected") val isSelected: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

data class MessageHistoryRow(
    val id: String, val role: String, val time: Long, val ended: Long?, val preview: String,
    val input: Int?, val output: Int?, val requests: Int?, val modelMs: Long?, val toolMs: Long?,
    val firstSum: Long?, val firstCount: Int?,
)
