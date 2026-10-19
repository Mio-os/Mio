package com.mine.minechat.core.memory.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * 记忆文件实体，表 `memory_file`（独立桶 memory.db，方案 §3.4）。
 * GLOBAL（及二期 ASSISTANT）域的 markdown 文件库：`content` = frontmatter + 正文全文，
 * 虚拟路径 `path` 只是标识符不是磁盘路径；SESSION 域状态卡不在此表（走 `memory_scene`）。
 * 复合主键 = (scope_type, scope_id, path)，对齐 rikkahub「主键 assistant_id + path」先例。
 */
@Entity(
    tableName = "memory_file",
    primaryKeys = ["scope_type", "scope_id", "path"],
)
data class MemoryFileEntity(
    @ColumnInfo(name = "scope_type") val scopeType: String,
    /** GLOBAL 归一空串（免 null 语义）；ASSISTANT = 助手 id。 */
    @ColumnInfo(name = "scope_id") val scopeId: String = "",
    val path: String,
    val content: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
