package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.domain.prompt.regex.StRegexWriter
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// ST 预设导出：TavernPreset → SillyTavern preset JSON，与 StPresetMapper 对称。
// 往返面 = 条目 + 采样 + squash；格式模板/实用提示词 12 键已裁（B 方案）：导出不回写、导入即弃。
// 身份面只写 identifier（ST 按 prompt.identifier 索引），条目内部 id 不进文件。
object StPresetExporter {

    private val prettyJson = Json { prettyPrint = true }

    // 参数包序列化：可空字段为 null 时不落键
    private val paramsJson = Json { explicitNulls = false }

    // 完整 ST preset JSON 文本（prettyPrint 导出形态）
    fun toPrettyJson(preset: TavernPreset, builtInRegex: List<RegexScript> = emptyList()): String =
        prettyJson.encodeToString(JsonObject.serializer(), toJson(preset, builtInRegex))

    // 领域聚合 → ST preset JSON 树
    fun toJson(preset: TavernPreset, builtInRegex: List<RegexScript> = emptyList()): JsonObject = buildJsonObject {
        put("name", preset.name)
        val params = paramsJson.encodeToJsonElement(PresetModelParams.serializer(), preset.modelParams)
        (params as? JsonObject)?.forEach { (key, value) -> put(key, value) }
        put("prompts", promptsOf(preset.entries))
        put("prompt_order", promptOrderOf(preset.entries))
        if (builtInRegex.isNotEmpty()) {
            put(
                "extensions",
                buildJsonObject { put("regex_scripts", StRegexWriter.toJsonArray(builtInRegex)) },
            )
        }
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
                    put(
                        "injection_trigger",
                        buildJsonArray { e.injectionTrigger.forEach { add(JsonPrimitive(it)) } },
                    )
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
