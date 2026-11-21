package com.mine.minechat.core.memory.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

// 记忆文件实体（memory_file）：三级同构文件库，四元组主键 scope+category+name+content；
// pinned 只管进不进注入池；sortOrder = 全列列表序（常驻与否都参与），不改工具寻址。
@Entity(
    tableName = "memory_file",
    primaryKeys = ["scope_type", "scope_id", "category", "name"],
)
data class MemoryFileEntity(
    @ColumnInfo(name = "scope_type") val scopeType: String,
    // GLOBAL 归一空串；ASSISTANT = 助手 id；SESSION = 会话 id。
    @ColumnInfo(name = "scope_id") val scopeId: String = "",
    // PROFILE = 用户画像 / COMPREHENSIVE = 综合记忆。
    val category: String,
    val name: String,
    val content: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    // 常驻开关：true = 该文件进对应「级 × 栏」的注入池（默认关；不影响列表序）。
    @ColumnInfo(name = "pinned", defaultValue = "0") val pinned: Boolean = false,
    // 全列列表序（升序，越小越前；注入池按此序挑常驻项拼接；同值按 name 兜底）。
    @ColumnInfo(name = "sort_order", defaultValue = "0") val sortOrder: Int = 0,
)
