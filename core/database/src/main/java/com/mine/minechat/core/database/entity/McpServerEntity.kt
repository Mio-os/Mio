package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * MCP 服务器实体，表 `mcp_server`。对齐 domain `McpServer`。
 * [transport] 存枚举 `.name` 字符串（骨架期零 TypeConverter）；[args] **JSON 数组**存 List
 * （参数是自由文本可含逗号，旧逗号拼接读侧宽容兼容——见 `MappersCodec.parseArgsColumn`）。
 */
@Entity(tableName = "mcp_server")
data class McpServerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val transport: String,
    val url: String = "",
    val command: String = "",
    val args: String = "",
    @ColumnInfo(name = "headers_json") val headersJson: String = "",
    val enabled: Boolean = true,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)