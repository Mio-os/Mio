package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 模型实体，表 `model`。
 * 归属 provider（CASCADE：删服务商连其模型一起删）。
 * `type` / `inputModalities` / `outputModalities` 存枚举 name；`abilities` 逗号分隔 `ModelAbility.name`。
 * 身份：`id` = 主键（新行随机 UUID；存量行 = 旧 wire 名，v17 迁移原样保留），
 * `wire_id` = 请求用模型名（"gpt-4o"，v17 加列并从旧 id 回填），domain `ModelInfo.providerId` 直对 `provider_id`（FK）。
 *
 * `context_tokens` = 模型级上下文窗口（token 数，用户手填，纯数字）；**0 = 未手填**
 * （消费侧按 `ModelInfo.DEFAULT_CONTEXT_TOKENS` = 262000 生效，不落库）。
 * ⚠ 本列的 `defaultValue` 与 `MIGRATION_21_22` 的 `DEFAULT 0` 必须同源；实体侧声明了默认值 ⇒
 * Room 的 schema 校验会真的比较它（不声明则该项跳过，先例见 `MIGRATION_19_20` 注释）。见 `design/docs/上下文压缩实现.md`。
 */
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
    val abilities: String = "",
    @ColumnInfo(name = "context_tokens", defaultValue = "0") val contextTokens: Int = 0,
    /** 模型级思考配置 JSON（空串 = 跟随所属提供商类型默认）；非 CHAT 模型不写。 */
    @ColumnInfo(name = "thinking_config", defaultValue = "") val thinkingConfig: String = "",
    /**
     * 能力私有参数 JSON（非 CHAT 用；空串 = 无）。形状由 [type] 决定：
     * TTS/ASR 放 protocol/path/voice/format/language 等；未来 IMAGE/VIDEO 放各自参数。
     * **禁止放密钥/token**——秘密只住 `provider.api_key`。
     */
    @ColumnInfo(name = "capability_config", defaultValue = "") val capabilityConfig: String = "",
    val enabled: Boolean = true,
)