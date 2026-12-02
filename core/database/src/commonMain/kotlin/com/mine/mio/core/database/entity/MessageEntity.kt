package com.mine.mio.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 消息实体（自由组合线性槽位模型），表 `message`：
// 同一楼（slot_id）所有版本共享 slot_order；时间线 = 各楼 is_selected=1 按 slot_order 升序拼接，切换任一楼版本不影响下游。
@Entity(
    tableName = "message",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("session_id"),
        Index(value = ["session_id", "is_selected", "slot_order"]),
        Index(value = ["session_id", "slot_id", "version_index"]),
        Index(value = ["session_id", "created_at"]),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    val role: String,
    @ColumnInfo(name = "slot_id") val slotId: String,
    @ColumnInfo(name = "slot_order") val slotOrder: Long = 0L,
    @ColumnInfo(name = "version_index") val versionIndex: Int = 0,
    @ColumnInfo(name = "is_selected") val isSelected: Boolean = true,
    val content: String,
    // 消息来源 kind（MessageSource 小写字面量；null = 旧行，回读侧回落 user）。
    @ColumnInfo(name = "source") val source: String? = null,
    @ColumnInfo(name = "model_id") val modelId: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "finished_at") val finishedAt: Long? = null,
    @ColumnInfo(name = "prompt_tokens") val promptTokens: Int? = null,
    @ColumnInfo(name = "completion_tokens") val completionTokens: Int? = null,
    @ColumnInfo(name = "cached_tokens") val cachedTokens: Int? = null,
    // 最后一轮请求的真实 usage（与上面「本次生成累计」分立）。
    @ColumnInfo(name = "last_prompt_tokens") val lastPromptTokens: Int? = null,
    @ColumnInfo(name = "last_completion_tokens") val lastCompletionTokens: Int? = null,
    @ColumnInfo(name = "last_cached_tokens") val lastCachedTokens: Int? = null,
    // 任务级生成统计。
    @ColumnInfo(name = "stats_request_count") val statsRequestCount: Int? = null,
    @ColumnInfo(name = "stats_model_time_ms") val statsModelTimeMs: Long? = null,
    @ColumnInfo(name = "stats_tool_time_ms") val statsToolTimeMs: Long? = null,
    @ColumnInfo(name = "stats_ttft_sum_ms") val statsTtftSumMs: Long? = null,
    @ColumnInfo(name = "interrupted") val interrupted: Boolean = false,
    @ColumnInfo(name = "stats_ttft_count") val statsTtftCount: Int? = null,
)