package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// 模型实体，表 `model`：归属 provider（级联删）；type/modalities 存枚举 name 字符串。
// id = 主键（UUID），wire_id = 请求用模型名；context_tokens 0 = 未手填（消费侧用默认窗口）。
@Entity(
    tableName = "model",
    foreignKeys = [
        ForeignKey(
            entity = ProviderEntity::class,
            parentColumns = ["id"],
            childColumns = ["provider_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("provider_id")],
)
data class ModelEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "wire_id", defaultValue = "") val wireId: String = "",
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "provider_id") val providerId: String,
    @ColumnInfo(name = "model_type") val type: String = "CHAT",
    @ColumnInfo(name = "input_modalities") val inputModalities: String = "TEXT",
    @ColumnInfo(name = "output_modalities") val outputModalities: String = "TEXT",
    @ColumnInfo(name = "context_tokens", defaultValue = "0") val contextTokens: Int = 0,
    // 模型级采样双件（null = 关闭 = 不进请求体）
    val temperature: Float? = null,
    @ColumnInfo(name = "top_p") val topP: Float? = null,
    @ColumnInfo(name = "max_output_tokens") val maxOutputTokens: Int? = null,
    // 模型级思考配置 JSON（空串 = 跟随所属提供商类型默认）；非 CHAT 模型不写。
    @ColumnInfo(name = "thinking_config", defaultValue = "") val thinkingConfig: String = "",
    // 能力私有参数 JSON（非 CHAT 用，形状由 type 决定）；禁止放密钥——秘密只住 provider.api_key。
    @ColumnInfo(name = "capability_config", defaultValue = "") val capabilityConfig: String = "",
    val enabled: Boolean = true,
)