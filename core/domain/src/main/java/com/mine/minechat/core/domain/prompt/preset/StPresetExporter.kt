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

/**
 * ST 预设导出：[TavernPreset] → SillyTavern preset JSON，与 [StPresetMapper] 对称，
 * 保证「导出 → 再导入」往返无损（golden 轨迹同源语义）：
 *  - 采样 + 模板/实用提示词 + squash_system_messages 直接序列化 [PresetModelParams]
 *    （@SerialName 即 ST 根键；缺省 null 不落键，对齐「未设即不发」）；
 *  - prompts[] = 全部条目（挂载 + 未挂载）按 entryIndex 升序，未挂载项的 enabled
 *    靠 prompt 自身键回读（[StPresetMapper] 对未挂载取 `p.enabled ?: true`）；
 *  - prompt_order = 挂载项按 entryIndex 升序，组 character_id 用
 *    [StPresetMapper.DEFAULT_GROUP_ID]（导入组选择精确命中，不走回落分支）；
 *  - 预设内置正则（独立表行，调用方经 RegexRepository.getByPreset 取出传入）→
 *    `extensions.regex_scripts[]`，经 [StRegexWriter] 序列化（空则不写 extensions，
 *    与 StRegexMapper.mapPresetBuiltIn 往返对称）。
 *
 * mounted 态经「是否在 order 里」隐式往返；身份面**只写 `identifier`**——ST 全程按 `prompt.identifier`
 * 索引（core/PromptManager.js 的 getPromptById / getPromptOrderEntry / getPromptIndexById），
 * 源码里根本不存在 `prompts[].id` 这个键，故本导出器不发明它（条目内部 id 不进文件；
 * 再导入按 identifier 归一，与 [StPresetMapper.entryOf] 一致——自建条目 identifier 本身即 UUID，
 * 领域侧条目主键本就是 (presetId, entryIndex)）。
 */
object StPresetExporter {

    private val prettyJson = Json { prettyPrint = true }

    /** 参数包序列化专用：explicitNulls=false → 可空字段为 null 时不落键。 */
    private val paramsJson = Json { explicitNulls = false }

    /** 完整 ST preset JSON 文本（prettyPrint，对齐 MR rawJson.toString(4) 的导出形态）。 */
    fun toPrettyJson(preset: TavernPreset, builtInRegex: List<RegexScript> = emptyList()): String =
        prettyJson.encodeToString(JsonObject.serializer(), toJson(preset, builtInRegex))

    /** 领域聚合 → ST preset JSON 树。 */
    fun toJson(preset: TavernPreset, builtInRegex: List<RegexScript> = emptyList()): JsonObject = buildJsonObject {
        put("name", preset.name)
        // 采样/模板根键：PresetModelParams 的 @SerialName 即 ST 键名，非空才编码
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
