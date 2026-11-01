package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Modality
import com.mine.minechat.core.model.ThinkingConfig
import kotlinx.serialization.json.Json

/*
 * Model ↔ ModelEntity 映射。
 * 约定同 `Mappers.kt` 头注：枚举字段存 `.name` 字符串（零 TypeConverter），解析失败回退默认值；
 * 排序/时间戳属存储侧，不由映射负责。
 *
 * `thinking_config` 存 `ThinkingConfig` 整包 JSON：`encodeDefaults = true` 保证模板/档位表/选中档
 * 三项都落盘（这是模型资源属性，不是可选稀疏快照）；坏 JSON = null = 跟随协议默认。
 */
private val thinkingJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}

internal fun ModelInfo.toEntity() = ModelEntity(
    id = id,
    wireId = wireId,
    displayName = name,
    providerId = providerId,
    type = type.name,
    inputModalities = inputModalities.joinToString(",") { it.name },
    outputModalities = outputModalities.joinToString(",") { it.name },
    abilities = abilities.joinToString(",") { it.name },
    contextTokens = contextTokens,
    thinkingConfig = thinking?.let { thinkingJson.encodeToString(ThinkingConfig.serializer(), it) }.orEmpty(),
    capabilityConfig = capabilityConfig,
    enabled = true,
)

internal fun ModelEntity.toDomain(providerName: String) = ModelInfo(
    id = id,
    wireId = wireId.ifBlank { id },   // 防御：v17 迁移已回填，理论上不空；空则退回主键（存量行主键=旧 wire 名）
    name = displayName,
    providerId = providerId,
    providerName = providerName,
    type = runCatching { ModelType.valueOf(type) }.getOrDefault(ModelType.CHAT),
    inputModalities = inputModalities.toModalities(),
    outputModalities = outputModalities.toModalities(),
    abilities = abilities.toAbilities(),
    contextTokens = contextTokens,
    thinking = thinkingConfig.toThinkingConfig(),
    capabilityConfig = capabilityConfig,
)

private fun String.toThinkingConfig(): ThinkingConfig? =
    takeIf { it.isNotBlank() }?.let { raw ->
        runCatching { thinkingJson.decodeFromString(ThinkingConfig.serializer(), raw) }.getOrNull()
    }

private fun String.toModalities(): Set<Modality> =
    if (isBlank()) setOf(Modality.TEXT)
    else split(",").mapNotNull { runCatching { Modality.valueOf(it.trim()) }.getOrNull() }.toSet()

private fun String.toAbilities(): Set<ModelAbility> =
    if (isBlank()) emptySet()
    else split(",").mapNotNull { runCatching { ModelAbility.valueOf(it.trim()) }.getOrNull() }.toSet()