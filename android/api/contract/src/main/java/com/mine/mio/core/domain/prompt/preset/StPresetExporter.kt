package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 预设导出：TavernPreset → 兼容 ST preset JSON，与 StPresetMapper 对称；不再夹带正则脚本。
object StPresetExporter {

    private val prettyJson = Json { prettyPrint = true }

    fun toPrettyJson(preset: TavernPreset): String =
        prettyJson.encodeToString(JsonObject.serializer(), toJson(preset))

    fun toJson(preset: TavernPreset): JsonObject = buildJsonObject {
        put("name", preset.name)
        put("squash_system_messages", preset.squashSystemMessages)
        put("prompts", promptsOf(preset.entries))
        put("prompt_order", promptOrderOf(preset.entries))
    }

    private fun promptsOf(entries: List<PresetEntry>) = buildJsonArray {
        entries.sortedBy { it.entryIndex }.forEach { e ->
            add(
                buildJsonObject {
                    put("identifier", e.identifier)
                    put("name", e.name)
                    put("enabled", e.enabled)
                    put("role", e.role)
                    put("content", e.content)
                    e.injectionPosition?.let { put("injection_position", it) }
                    e.injectionDepth?.let { put("injection_depth", it) }
                    e.injectionOrder?.let { put("injection_order", it) }
                    put("system_prompt", e.systemPrompt)
                    put("marker", e.marker)
                    put("forbid_overrides", e.forbidOverrides)
                },
            )
        }
    }

    private fun promptOrderOf(entries: List<PresetEntry>) = buildJsonArray {
        add(
            buildJsonObject {
                put("character_id", StPresetMapper.DEFAULT_GROUP_ID)
                put(
                    "order",
                    buildJsonArray {
                        entries.filter { it.mounted }.sortedBy { it.entryIndex }.forEach { e ->
                            add(
                                buildJsonObject {
                                    put("identifier", e.identifier)
                                    put("enabled", e.enabled)
                                },
                            )
                        }
                    },
                )
            },
        )
    }
}
