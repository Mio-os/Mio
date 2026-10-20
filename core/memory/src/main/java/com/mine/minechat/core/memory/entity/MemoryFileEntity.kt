package com.mine.minechat.core.memory.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * 记忆文件实体，表 `memory_file`（独立桶 memory.db）：三级同构文件库（GLOBAL / ASSISTANT / SESSION）。
 * 四元组主键 = (scope_type, scope_id, category, name)——级（隔离字段）+ 栏（画像/综合，一等列）
 * + 名（中文主题词，即显示标题）+ content（frontmatter + 正文全文）。
 * category 列存 MemoryCategory.name（PROFILE / COMPREHENSIVE）。
 */
@Entity(
    tableName = "memory_file",
    primaryKeys = ["scope_type", "scope_id", "category", "name"],
)
data class MemoryFileEntity(
    @ColumnInfo(name = "scope_type") val scopeType: String,
    /** GLOBAL 归一空串（免 null 语义）；ASSISTANT = 助手 id；SESSION = 会话 id。 */
    @ColumnInfo(name = "scope_id") val scopeId: String = "",
    /** PROFILE = 用户画像 / COMPREHENSIVE = 综合记忆。 */
    val category: String,
    val name: String,
    val content: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
