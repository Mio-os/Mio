package com.mine.minechat.core.memory.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

// 整理进度实体（memory_progress）：进度锚 = 消息 id（消息树分支安全），复合主键 (scope_type, scope_id, message_id)，
// 一条消息每域只整理一次；跨桶软引用无 FK，悬挂行无害。
@Entity(
    tableName = "memory_progress",
    primaryKeys = ["scope_type", "scope_id", "message_id"],
)
data class MemoryProgressEntity(
    @ColumnInfo(name = "scope_type") val scopeType: String,
    // SESSION = 会话 id；GLOBAL = ""。
    @ColumnInfo(name = "scope_id") val scopeId: String = "",
    @ColumnInfo(name = "message_id") val messageId: String,
    @ColumnInfo(name = "consolidated_at") val consolidatedAt: Long,
)
