package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 消息实体（★ 核心：消息树节点），表 `message`。
 *
 * 两个正交维度表达「分支」：
 *  - [parentId] → 多轮 / 树叉（回复谁；首条 NULL；同父多子 = 叉）
 *  - [swipeGroupId] + [versionIndex] + [isSelected] → 版本 / 左右切换（同轮多措辞）
 *
 * 删中间节点：`parent_id` 自引用 ON DELETE CASCADE → SQLite 递归级联删整棵子树（对齐方案 §8）。
 */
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
    /** 消息来源 kind（`MessageSource` 小写字面量；null = 旧行/用户输入——回读侧回落 user）。 */
    @ColumnInfo(name = "source") val source: String? = null,
    @ColumnInfo(name = "model_id") val modelId: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "finished_at") val finishedAt: Long? = null,
    @ColumnInfo(name = "prompt_tokens") val promptTokens: Int? = null,
    @ColumnInfo(name = "completion_tokens") val completionTokens: Int? = null,
    @ColumnInfo(name = "cached_tokens") val cachedTokens: Int? = null,
    // —— 最后一轮请求的真实 usage：多轮工具循环时取**末轮**，与上面「本次生成累计」分立 ——
    @ColumnInfo(name = "last_prompt_tokens") val lastPromptTokens: Int? = null,
    @ColumnInfo(name = "last_completion_tokens") val lastCompletionTokens: Int? = null,
    @ColumnInfo(name = "last_cached_tokens") val lastCachedTokens: Int? = null,
    // —— 任务级生成统计——
    @ColumnInfo(name = "stats_request_count") val statsRequestCount: Int? = null,
    @ColumnInfo(name = "stats_model_time_ms") val statsModelTimeMs: Long? = null,
    @ColumnInfo(name = "stats_tool_time_ms") val statsToolTimeMs: Long? = null,
    @ColumnInfo(name = "stats_ttft_sum_ms") val statsTtftSumMs: Long? = null,
    @ColumnInfo(name = "stats_ttft_count") val statsTtftCount: Int? = null,
)