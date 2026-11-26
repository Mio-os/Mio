package com.mine.mio.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 消息实体（消息树节点），表 `message`：parentId 表达树叉，swipeGroupId+versionIndex+isSelected 表达同轮多版本。
// parent_id 自引用级联删：删中间节点递归删整棵子树。
@Entity(
    tableName = "message",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["parent_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("session_id"),
        Index("parent_id"),
        Index("swipe_group_id"),
        Index(value = ["session_id", "created_at"]),
        Index(value = ["session_id", "run_id"]),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    val role: String,
    @ColumnInfo(name = "parent_id") val parentId: String?,
    @ColumnInfo(name = "swipe_group_id") val swipeGroupId: String?,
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
    @ColumnInfo(name = "run_id") val runId: String? = null,
)