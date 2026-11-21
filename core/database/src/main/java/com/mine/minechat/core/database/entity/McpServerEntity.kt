package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

// MCP 服务器实体，表 `mcp_server`：transport 存枚举 name 字符串；args 存 JSON 数组字符串。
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