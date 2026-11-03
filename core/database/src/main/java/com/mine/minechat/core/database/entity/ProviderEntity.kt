package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 服务商实体，表 `provider`。
 * 对齐 domain `Provider`；`type` 存 `ProviderType.name`（OpenAI / Google / Claude…）。
 * 连接配置单份（`base_url` / `path` / `api_key`）：格式创建即定型，不再按格式各存一份。
 *
 * `provider_kind` 存 `ProviderKind.name`（MODEL / VOICE）：显式区分「通用模型提供商」与
 * 「语音专用渠道」。core:database 不依赖 core:model，故这里是字符串 + 字面默认值；
 * 解析/回落由 `Mappers.kt` 负责。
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
    /** MODEL = 聊天/图像/嵌入/重排通用；VOICE = TTS/ASR 专用。 */
    @ColumnInfo(name = "provider_kind", defaultValue = "MODEL") val kind: String = "MODEL",
)