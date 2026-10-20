package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 服务商实体，表 `provider`。
 * 对齐 domain `Provider`；`type` 存 `ProviderType.name`（OpenAI / Google / Claude…）。
 * 连接配置单份（`base_url` / `path` / `api_key`）：格式创建即定型，不再按格式各存一份。
 */
@Entity(tableName = "provider")
data class ProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "provider_type") val type: String,
    @ColumnInfo(name = "base_url") val baseUrl: String = "",
    @ColumnInfo(name = "api_key") val apiKey: String = "",
    val path: String = "",
    val enabled: Boolean = true,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
)