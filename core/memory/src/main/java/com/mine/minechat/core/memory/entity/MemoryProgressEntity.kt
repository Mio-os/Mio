package com.mine.minechat.core.memory.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

// 每次成功提交的自动化记忆事务记录一条回执。表名和列名沿用现有 memory.db。
@Entity(
    tableName = "memory_progress",
    primaryKeys = ["scope_type", "scope_id", "message_id"],
)
data class MemoryProgressEntity(
    @ColumnInfo(name = "scope_type") val scopeType: String,
    // AUTOMATION_RUN 的 scope_id 对应执行会话。
    @ColumnInfo(name = "scope_id") val scopeId: String = "",
    @ColumnInfo(name = "message_id") val messageId: String,
    @ColumnInfo(name = "consolidated_at") val consolidatedAt: Long,
)
