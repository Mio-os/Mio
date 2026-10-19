package com.mine.minechat.core.memory.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 会话状态卡版本实体，表 `memory_scene`（独立桶 memory.db，方案 D6）。
 * SESSION 域现场卡：每次覆写 = **追加新版本行**，`anchor_message_id` = 写入时当前链尾消息 id
 * （对齐摘要 folded_from_id 锚点语义）；读取 = 锚在当前选中链祖先集里的最新版本——分叉各自演进。
 * 版本保留最近 N 版（DAO trim），会话删除不级联（M1 手动清理，方案 §5 知情项）。
 */
@Entity(
    tableName = "memory_scene",
    indices = [Index(value = ["session_id", "created_at"])],
)
data class MemorySceneEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "anchor_message_id") val anchorMessageId: String,
    /** 状态卡 markdown：frontmatter（present/location/time/status）+ 正文关键事件。 */
    val content: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)
