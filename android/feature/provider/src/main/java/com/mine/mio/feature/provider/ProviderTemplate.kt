package com.mine.mio.feature.provider

import com.mine.mio.core.model.ProviderCatalogGenerated
import com.mine.mio.core.model.ProviderTemplateSpec
import com.mine.mio.core.model.ProviderType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// 单源目录驱动的快捷提供商模板（与桌面端 `PROVIDER_TEMPLATES` 100% 对齐 `docs/specs/provider_catalog.json`）。
internal data class ProviderTemplate(
    val id: String,
    val label: String,
    val defaultName: String,
    val type: ProviderType,
    val baseUrl: String,
    val path: String,
    val iconName: String,
    val presetId: String,
) {
    // 非协议默认方言 Preset 时输出最小声明式补丁（如 `deepseek_chat`/`openai_chat_modern`/`claude_2026_10`），
    // 默认 Preset 保持空串以便直接沿用协议默认行为。
    fun initialProtocolConfig(): String {
        val defaultPreset = ProviderCatalogGenerated.protocolMeta(type).defaultPresetId
        return if (presetId.isNotBlank() && presetId != defaultPreset) {
            JsonObject(mapOf("presetId" to JsonPrimitive(presetId))).toString()
        } else {
            ""
        }
    }

    companion object {
        val entries: List<ProviderTemplate> = ProviderCatalogGenerated.providerTemplates.map(::fromSpec)

        private fun fromSpec(spec: ProviderTemplateSpec): ProviderTemplate = ProviderTemplate(
            id = spec.id,
            label = spec.label,
            defaultName = spec.name,
            type = spec.type,
            baseUrl = spec.baseUrl,
            path = spec.path,
            iconName = spec.iconName,
            presetId = spec.presetId,
        )
    }
}
