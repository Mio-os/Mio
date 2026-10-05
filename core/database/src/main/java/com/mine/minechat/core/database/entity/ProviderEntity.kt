package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 服务商实体，表 `provider`。
 * 对齐 domain `Provider`；`type` 存 `ProviderType.name`（OpenAI / Google / Claude…）。
 * BaseUrl / Path 按三种 API 格式各存一份（openai / google / claude 各 6 列），APIKey 单列共用。
 */
@Entity(tableName = "provider")
data class ProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "provider_type") val type: String,
    @ColumnInfo(name = "base_url_openai") val baseUrlOpenai: String = "",
    @ColumnInfo(name = "base_url_google") val baseUrlGoogle: String = "",
    @ColumnInfo(name = "base_url_claude") val baseUrlClaude: String = "",
    @ColumnInfo(name = "api_key") val apiKey: String = "",
    @ColumnInfo(name = "path_openai") val pathOpenai: String = "",
    @ColumnInfo(name = "path_google") val pathGoogle: String = "",
    @ColumnInfo(name = "path_claude") val pathClaude: String = "",
    val enabled: Boolean = true,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
)