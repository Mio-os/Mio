package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 自动化任务行（automation_tasks）：一个任务 = 一行；triggers 序列化为 JSON 数组（多选 OR）；
// 执行配置放在 agent_config，任务行记录触发、默认来源和运行计数。
@Entity(tableName = "automation_tasks", indices = [Index("kind"), Index("enabled")])
data class AutomationTaskEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "title") val title: String,
    // SYSTEM | USER
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "enabled") val enabled: Boolean,
    // sealed AutomationTrigger 数组序列化 JSON
    @ColumnInfo(name = "triggers_json") val triggersJson: String,
    // SESSION | ASSISTANT | GLOBAL（SESSION = schedule_* 工具内部形态，UI 不暴露）
    @ColumnInfo(name = "anchor_type") val anchorType: String,
    @ColumnInfo(name = "anchor_id") val anchorId: String,
    // SESSION_WAKE | CHILD
    @ColumnInfo(name = "execution") val execution: String,
    @ColumnInfo(name = "config_base_scope") val configBaseScope: String = "GLOBAL",
    @ColumnInfo(name = "config_base_owner_id") val configBaseOwnerId: String = "",
    @ColumnInfo(name = "recurring") val recurring: Boolean,
    @ColumnInfo(name = "max_runs") val maxRuns: Int?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "next_fire_at") val nextFireAt: Long?,
    @ColumnInfo(name = "last_run_at") val lastRunAt: Long?,
    @ColumnInfo(name = "run_count") val runCount: Int,
    @ColumnInfo(name = "consecutive_misses") val consecutiveMisses: Int,
)

// 自动化运行行（automation_runs）：一次触发认领一条宿主运行。倒序限量查询。
@Entity(tableName = "automation_runs", indices = [Index("taskId"), Index("started_at"),
    Index(value = ["taskId", "trigger_key", "logical_target"], unique = true)])
data class AutomationRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "taskId") val taskId: String,
    @ColumnInfo(name = "session_id") val sessionId: String?,
    @ColumnInfo(name = "kernel_run_id") val kernelRunId: String? = null,
    @ColumnInfo(name = "trigger_key") val triggerKey: String? = null,
    @ColumnInfo(name = "logical_target") val logicalTarget: String? = null,
    @ColumnInfo(name = "source_session_id") val sourceSessionId: String? = null,
    @ColumnInfo(name = "source_reply_id") val sourceReplyId: String? = null,
    @ColumnInfo(name = "rule_version") val ruleVersion: Long? = null,
    @ColumnInfo(name = "input_ids") val inputIds: String = "[]",
    @ColumnInfo(name = "config_snapshot") val configSnapshot: String? = null,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "finished_at") val finishedAt: Long?,
    // RUNNING | COMPLETED | FAILED | SKIPPED
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "error") val error: String?,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "usage_prompt_tokens") val usagePromptTokens: Int?,
    @ColumnInfo(name = "usage_completion_tokens") val usageCompletionTokens: Int?,
)
@Entity(
    tableName = "automation_round_cursors",
    primaryKeys = ["task_id", "session_id"],
    foreignKeys = [
        ForeignKey(entity = AutomationTaskEntity::class, parentColumns = ["id"], childColumns = ["task_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["session_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("session_id")],
)
data class AutomationRoundCursorEntity(
    @ColumnInfo(name = "task_id") val taskId: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "last_claimed_turn_at") val lastClaimedTurnAt: Long,
    @ColumnInfo(name = "claimed_users") val claimedUsers: String = "[]",
    // 兼容现有主库表结构，写入新计数时清空旧值。
    @ColumnInfo(name = "consumed_messages") val legacyConsumedMessages: String = "[]",
)
