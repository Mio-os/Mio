package com.mine.mio.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

// 服务商实体，表 `provider`：type/kind 存枚举 name 字符串（不依赖 core:model，解析由 Mappers 负责）；
// 连接配置单份（base_url / path / api_key）。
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
    // MODEL = 通用模型提供商；VOICE = 语音专用渠道。
    @ColumnInfo(name = "provider_kind", defaultValue = "MODEL") val kind: String = "MODEL",
    // 思考回传开关（历史轮思考内容随请求发回）；默认开。
    @ColumnInfo(name = "thinking_passback", defaultValue = "1") val thinkingPassback: Boolean = true,
    // 提供商级协议方言覆写 JSON（空串 = 遵循协议默认）。
    @ColumnInfo(name = "protocol_config", defaultValue = "") val protocolConfig: String = "",
)