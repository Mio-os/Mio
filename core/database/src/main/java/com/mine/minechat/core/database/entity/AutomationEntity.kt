package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// 自动化任务行（automation_tasks）：一个任务 = 一行；triggers 序列化为 JSON 数组（多选 OR）；
// 三件套（model/preset/tool_groups）空 = 继承锚（2026-11-09 v2）。
@Entity(tableName = "automation_tasks", indices = [Index("kind"), Index("enabled")])
data class AutomationTaskEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "prompt") val prompt: String,
    // SYSTEM | USER
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "enabled") val enabled: Boolean,
    // sealed AutomationTrigger 数组序列化 JSON
    @ColumnInfo(name = "triggers_json") val triggersJson: String,
    // SESSION | ASSISTANT | GLOBAL
    @ColumnInfo(name = "anchor_type") val anchorType: String,
    @ColumnInfo(name = "anchor_id") val anchorId: String,
    // DELIVER | CHILD | MEMORY
    @ColumnInfo(name = "execution") val execution: String,
    // TO_SESSION | NOTIFY | SILENT
    @ColumnInfo(name = "return_policy") val returnPolicy: String,
    // 三件套：模型 / 预设（"" = 继承锚）；工具组（"[]" = 继承锚）
    @ColumnInfo(name = "model_id") val modelId: String,
    @ColumnInfo(name = "preset_id") val presetId: String,
    @ColumnInfo(name = "tool_groups_json") val toolGroupsJson: String,
    @ColumnInfo(name = "recurring") val recurring: Boolean,
    @ColumnInfo(name = "max_runs") val maxRuns: Int?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "next_fire_at") val nextFireAt: Long?,
    @ColumnInfo(name = "last_run_at") val lastRunAt: Long?,
    @ColumnInfo(name = "run_count") val runCount: Int,
    @ColumnInfo(name = "consecutive_misses") val consecutiveMisses: Int,
)

// 自动化运行行（automation_runs）：一次触发 = 一行；fan-out 逐目标各一条。倒序限量查询。
@Entity(tableName = "automation_runs", indices = [Index("taskId"), Index("started_at")])
data class AutomationRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "taskId") val taskId: String,
    @ColumnInfo(name = "session_id") val sessionId: String?,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "finished_at") val finishedAt: Long?,
    // RUNNING | COMPLETED | FAILED | SKIPPED
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "error") val error: String?,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "usage_prompt_tokens") val usagePromptTokens: Int?,
    @ColumnInfo(name = "usage_completion_tokens") val usageCompletionTokens: Int?,
)
