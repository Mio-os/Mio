package com.mine.minechat.core.memory.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * 记忆文件实体，表 `memory_file`（独立桶 memory.db）：三级同构文件库（GLOBAL / ASSISTANT / SESSION）。
 * 四元组主键 = (scope_type, scope_id, category, name)——级（隔离字段）+ 栏（画像/综合，一等列）
 * + 名（中文主题词，即显示标题）+ content（frontmatter + 正文全文）。
 * category 列存 MemoryCategory.name（PROFILE / COMPREHENSIVE）。
 *
 * **注入两列（v5→v6，2026-10-23）**：[pinned] = 常驻开关（进该级该栏的注入池）；
 * [sortOrder] = 池内注入顺序（升序，越小越前）。二者只影响 `{{memory_*}}` /
 * `{{profile_*}}` 六宏的池内容，不改变列表页展示序与工具寻址。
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
    /** 常驻开关：true = 该文件进对应「级 × 栏」的注入池（默认关）。 */
    @ColumnInfo(name = "pinned", defaultValue = "0") val pinned: Boolean = false,
    /** 池内注入顺序（升序，越小越前；同值按 name 兜底）。 */
    @ColumnInfo(name = "sort_order", defaultValue = "0") val sortOrder: Int = 0,
)
