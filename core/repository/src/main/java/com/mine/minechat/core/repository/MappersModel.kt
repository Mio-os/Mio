package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Modality
import com.mine.minechat.core.model.ThinkingConfig
import kotlinx.serialization.json.Json

// Model ↔ ModelEntity 映射：枚举存 .name 字符串（解析失败回退默认），时间戳/排序属存储侧
// thinking_config 存整包 JSON（encodeDefaults 保证模板/档位表/选中档都落盘）；坏 JSON = null = 跟随协议默认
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
    temperature = temperature,
    topP = topP,
    thinkingConfig = thinking?.let { thinkingJson.encodeToString(ThinkingConfig.serializer(), it) }.orEmpty(),
    capabilityConfig = capabilityConfig,
    enabled = true,
)

internal fun ModelEntity.toDomain(providerName: String) = ModelInfo(
    id = id,
    wireId = wireId.ifBlank { id },   // 空则退回主键（存量行主键 = 旧 wire 名）
    name = displayName,
    providerId = providerId,
    providerName = providerName,
    type = runCatching { ModelType.valueOf(type) }.getOrDefault(ModelType.CHAT),
    inputModalities = inputModalities.toModalities(),
    outputModalities = outputModalities.toModalities(),
    abilities = abilities.toAbilities(),
    contextTokens = contextTokens,
    temperature = temperature,
    topP = topP,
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