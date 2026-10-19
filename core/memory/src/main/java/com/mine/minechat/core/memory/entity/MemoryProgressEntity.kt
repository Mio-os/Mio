package com.mine.minechat.core.memory.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * 整理进度实体，表 `memory_progress`（独立桶 memory.db，方案 D5）。
 * **进度锚 = 消息 id**（不用时间戳）：消息树天然分支安全——regenerate / fork / 编辑分裂
 * 都不改已整理消息 id ⇒ rikkahub 三处时间戳特判天然免疫；分叉出的新消息是新 id、各自整理。
 * 复合主键 = (scope_type, scope_id, message_id)：一条消息每域只整理一次。
 * session_id/message_id 为跨桶软引用（主库行 id），无 FK；悬挂行无害（消息不在链上即永不再整理）。
 */
@Entity(
    tableName = "memory_progress",
    primaryKeys = ["scope_type", "scope_id", "message_id"],
)
data class MemoryProgressEntity(
    @ColumnInfo(name = "scope_type") val scopeType: String,
    /** SESSION = 会话 id；GLOBAL = ""。 */
    @ColumnInfo(name = "scope_id") val scopeId: String = "",
    @ColumnInfo(name = "message_id") val messageId: String,
    @ColumnInfo(name = "consolidated_at") val consolidatedAt: Long,
)
