package com.mine.mio.core.database.db

import androidx.room.ColumnInfo
import androidx.room.ConstructedBy
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.Transaction
import androidx.room.Upsert

// 持久化日维度用量账本：复合主键 (day, assistant_id, model_wire_id)，无任何外键，
// 删除会话、助手或模型绝不级联清除历史用量；model_wire_id 恒为请求用模型 ID（非显示名/非 UUID）。
@Entity(
    tableName = "daily_usage",
    primaryKeys = ["day", "assistant_id", "model_wire_id"],
    indices = [
        Index("day"),
        Index("assistant_id"),
        Index("model_wire_id"),
    ],
)
data class DailyUsageEntity(
    val day: String,
    @ColumnInfo(name = "assistant_id") val assistantId: String,
    @ColumnInfo(name = "model_wire_id") val modelWireId: String,
    @ColumnInfo(name = "assistant_name_snapshot") val assistantNameSnapshot: String = "",
    @ColumnInfo(name = "provider_type") val providerType: String = "",
    @ColumnInfo(name = "prompt_tokens") val promptTokens: Long = 0L,
    @ColumnInfo(name = "completion_tokens") val completionTokens: Long = 0L,
    @ColumnInfo(name = "cached_tokens") val cachedTokens: Long = 0L,
    @ColumnInfo(name = "user_messages") val userMessages: Long = 0L,
    @ColumnInfo(name = "assistant_messages") val assistantMessages: Long = 0L,
    @ColumnInfo(name = "request_count") val requestCount: Long = 0L,
    @ColumnInfo(name = "model_time_ms") val modelTimeMs: Long = 0L,
    @ColumnInfo(name = "tool_time_ms") val toolTimeMs: Long = 0L,
    @ColumnInfo(name = "ttft_sum_ms") val ttftSumMs: Long = 0L,
    @ColumnInfo(name = "ttft_count") val ttftCount: Long = 0L,
)

// 单行节点级档案：记录本节点首次使用时间、活跃天数、累计新建会话数及一次性存量回填标记。
@Entity(tableName = "usage_node_meta")
data class UsageNodeMetaEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    @ColumnInfo(name = "first_used_at") val firstUsedAt: Long = 0L,
    @ColumnInfo(name = "active_days") val activeDays: Int = 0,
    @ColumnInfo(name = "last_active_day") val lastActiveDay: String = "",
    @ColumnInfo(name = "total_sessions_created") val totalSessionsCreated: Long = 0L,
    val backfilled: Boolean = false,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}

data class UsageMetricsRow(
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val userMessages: Long,
    val assistantMessages: Long,
    val requestCount: Long,
    val modelTimeMs: Long,
    val toolTimeMs: Long,
    val ttftSumMs: Long,
    val ttftCount: Long,
)

data class DailyUsageRow(
    val day: String,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val userMessages: Long,
    val assistantMessages: Long,
    val requestCount: Long,
)

data class AssistantUsageRow(
    val assistantId: String,
    val nameSnapshot: String,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val userMessages: Long,
    val assistantMessages: Long,
    val requestCount: Long,
)

data class ModelUsageRow(
    val modelWireId: String,
    val providerType: String,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val assistantMessages: Long,
    val requestCount: Long,
    val modelTimeMs: Long,
)

@Dao
interface UsageLedgerDao {
    // 原子增量记账：来多少加多少，并发安全、只增不减。
    @Query(
        """
        INSERT INTO daily_usage (
            day, assistant_id, model_wire_id, assistant_name_snapshot, provider_type,
            prompt_tokens, completion_tokens, cached_tokens,
            user_messages, assistant_messages, request_count,
            model_time_ms, tool_time_ms, ttft_sum_ms, ttft_count
        ) VALUES (
            :day, :assistantId, :modelWireId, :assistantNameSnapshot, :providerType,
            :promptTokens, :completionTokens, :cachedTokens,
            :userMessages, :assistantMessages, :requestCount,
            :modelTimeMs, :toolTimeMs, :ttftSumMs, :ttftCount
        )
        ON CONFLICT(day, assistant_id, model_wire_id) DO UPDATE SET
            assistant_name_snapshot = CASE
                WHEN excluded.assistant_name_snapshot != '' THEN excluded.assistant_name_snapshot
                ELSE daily_usage.assistant_name_snapshot
            END,
            provider_type = CASE
                WHEN excluded.provider_type != '' THEN excluded.provider_type
                ELSE daily_usage.provider_type
            END,
            prompt_tokens = daily_usage.prompt_tokens + excluded.prompt_tokens,
            completion_tokens = daily_usage.completion_tokens + excluded.completion_tokens,
            cached_tokens = daily_usage.cached_tokens + excluded.cached_tokens,
            user_messages = daily_usage.user_messages + excluded.user_messages,
            assistant_messages = daily_usage.assistant_messages + excluded.assistant_messages,
            request_count = daily_usage.request_count + excluded.request_count,
            model_time_ms = daily_usage.model_time_ms + excluded.model_time_ms,
            tool_time_ms = daily_usage.tool_time_ms + excluded.tool_time_ms,
            ttft_sum_ms = daily_usage.ttft_sum_ms + excluded.ttft_sum_ms,
            ttft_count = daily_usage.ttft_count + excluded.ttft_count
        """,
    )
    suspend fun recordDelta(
        day: String,
        assistantId: String,
        modelWireId: String,
        assistantNameSnapshot: String = "",
        providerType: String = "",
        promptTokens: Long = 0L,
        completionTokens: Long = 0L,
        cachedTokens: Long = 0L,
        userMessages: Long = 0L,
        assistantMessages: Long = 0L,
        requestCount: Long = 0L,
        modelTimeMs: Long = 0L,
        toolTimeMs: Long = 0L,
        ttftSumMs: Long = 0L,
        ttftCount: Long = 0L,
    )

    @Query("SELECT * FROM usage_node_meta WHERE id = 1")
    suspend fun getMeta(): UsageNodeMetaEntity?

    @Upsert
    suspend fun upsertMeta(meta: UsageNodeMetaEntity)

    @Transaction
    suspend fun touchActivity(now: Long, day: String, sessionIncrement: Long = 0L) {
        val current = getMeta() ?: UsageNodeMetaEntity()
        val firstUsed = when {
            current.firstUsedAt <= 0L -> now
            now > 0L && now < current.firstUsedAt -> now
            else -> current.firstUsedAt
        }
        val nextDays = if (day.isNotBlank() && day != current.lastActiveDay) {
            current.activeDays + 1
        } else {
            current.activeDays
        }
        val nextLastDay = if (day.isNotBlank() && day > current.lastActiveDay) day else current.lastActiveDay
        upsertMeta(
            current.copy(
                firstUsedAt = firstUsed,
                activeDays = nextDays,
                lastActiveDay = nextLastDay,
                totalSessionsCreated = current.totalSessionsCreated + sessionIncrement,
            ),
        )
    }

    @Query(
        """
        SELECT COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
               COALESCE(SUM(completion_tokens), 0) AS completionTokens,
               COALESCE(SUM(cached_tokens), 0) AS cachedTokens,
               COALESCE(SUM(user_messages), 0) AS userMessages,
               COALESCE(SUM(assistant_messages), 0) AS assistantMessages,
               COALESCE(SUM(request_count), 0) AS requestCount,
               COALESCE(SUM(model_time_ms), 0) AS modelTimeMs,
               COALESCE(SUM(tool_time_ms), 0) AS toolTimeMs,
               COALESCE(SUM(ttft_sum_ms), 0) AS ttftSumMs,
               COALESCE(SUM(ttft_count), 0) AS ttftCount
        FROM daily_usage
        WHERE (:sinceDay = '' OR day >= :sinceDay)
        """,
    )
    suspend fun aggregateSince(sinceDay: String): UsageMetricsRow

    @Query(
        """
        SELECT day,
               COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
               COALESCE(SUM(completion_tokens), 0) AS completionTokens,
               COALESCE(SUM(cached_tokens), 0) AS cachedTokens,
               COALESCE(SUM(user_messages), 0) AS userMessages,
               COALESCE(SUM(assistant_messages), 0) AS assistantMessages,
               COALESCE(SUM(request_count), 0) AS requestCount
        FROM daily_usage
        WHERE day >= :sinceDay
        GROUP BY day
        ORDER BY day ASC
        """,
    )
    suspend fun dailySeriesSince(sinceDay: String): List<DailyUsageRow>

    @Query(
        """
        SELECT assistant_id AS assistantId,
               MAX(assistant_name_snapshot) AS nameSnapshot,
               COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
               COALESCE(SUM(completion_tokens), 0) AS completionTokens,
               COALESCE(SUM(cached_tokens), 0) AS cachedTokens,
               COALESCE(SUM(user_messages), 0) AS userMessages,
               COALESCE(SUM(assistant_messages), 0) AS assistantMessages,
               COALESCE(SUM(request_count), 0) AS requestCount
        FROM daily_usage
        WHERE assistant_id != '' AND (:sinceDay = '' OR day >= :sinceDay)
        GROUP BY assistant_id
        ORDER BY (COALESCE(SUM(prompt_tokens), 0) + COALESCE(SUM(completion_tokens), 0)) DESC,
                 (COALESCE(SUM(user_messages), 0) + COALESCE(SUM(assistant_messages), 0)) DESC
        """,
    )
    suspend fun byAssistantSince(sinceDay: String): List<AssistantUsageRow>

    @Query(
        """
        SELECT model_wire_id AS modelWireId,
               MAX(provider_type) AS providerType,
               COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
               COALESCE(SUM(completion_tokens), 0) AS completionTokens,
               COALESCE(SUM(cached_tokens), 0) AS cachedTokens,
               COALESCE(SUM(assistant_messages), 0) AS assistantMessages,
               COALESCE(SUM(request_count), 0) AS requestCount,
               COALESCE(SUM(model_time_ms), 0) AS modelTimeMs
        FROM daily_usage
        WHERE model_wire_id != '' AND (:sinceDay = '' OR day >= :sinceDay)
        GROUP BY model_wire_id
        ORDER BY (COALESCE(SUM(prompt_tokens), 0) + COALESCE(SUM(completion_tokens), 0)) DESC,
                 COALESCE(SUM(request_count), 0) DESC
        """,
    )
    suspend fun byModelSince(sinceDay: String): List<ModelUsageRow>

    @Query("SELECT COUNT(DISTINCT day) FROM daily_usage")
    suspend fun distinctActiveDays(): Int

    @Query("SELECT MAX(day) FROM daily_usage")
    suspend fun latestActiveDay(): String?
}

// 独立持久化账本数据库（usage.db）：独立于主库 mio.db，主库结构重建时不丢失历史统计。
@Database(
    entities = [DailyUsageEntity::class, UsageNodeMetaEntity::class],
    version = 1,
    exportSchema = false,
)
@ConstructedBy(UsageDatabaseConstructor::class)
abstract class UsageDatabase : RoomDatabase() {
    abstract fun usageLedgerDao(): UsageLedgerDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object UsageDatabaseConstructor : RoomDatabaseConstructor<UsageDatabase> {
    override fun initialize(): UsageDatabase
}
