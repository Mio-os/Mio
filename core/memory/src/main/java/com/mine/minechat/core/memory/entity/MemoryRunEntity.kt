package com.mine.minechat.core.memory.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 沉淀历史行（M3 后演进·用户拍板「历史记录可清空」）：一条 = 一次沉淀 run 的归档
 * （含失败 run——失败原因也是历史）。键 = scope 复合键（GLOBAL 空串 / ASSISTANT:aid / SESSION:sid），
 * 查询倒序取最近 [com.mine.minechat.core.memory.dao.MemoryRunDao.LIMIT] 条。
 * v4→v5（2026-10-21 任务代理 T2）：加 usage 两列（token 账本；失败 run / 服务端不回 = null；清库口径）。
 */
@Entity(
    tableName = "memory_runs",
    indices = [Index("scopeType", "scopeId")],
)
data class MemoryRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "scopeType") val scopeType: String,
    @ColumnInfo(name = "scopeId") val scopeId: String,
    @ColumnInfo(name = "finishedAt") val finishedAt: Long,
    @ColumnInfo(name = "fullReview") val fullReview: Boolean,
    /** 变更文件名集（换行分隔；文件名规范不含换行）。 */
    @ColumnInfo(name = "changedFiles") val changedFiles: String,
    @ColumnInfo(name = "deletedFiles") val deletedFiles: String,
    @ColumnInfo(name = "error") val error: String?,
    @ColumnInfo(name = "durationMs") val durationMs: Long,
    /** 本次 run 输入 token（null = 服务端未回 usage）。 */
    @ColumnInfo(name = "usagePromptTokens") val usagePromptTokens: Int? = null,
    /** 本次 run 输出 token（与输入列同有同无）。 */
    @ColumnInfo(name = "usageCompletionTokens") val usageCompletionTokens: Int? = null,
)
