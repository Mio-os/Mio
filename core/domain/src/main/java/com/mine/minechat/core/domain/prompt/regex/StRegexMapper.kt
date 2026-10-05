package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.util.UUID

/**
 * ST 正则脚本导入 mapper：SillyTavern regex JSON 树 → 归一化 [RegexScript] 列表。
 *
 * 权威语义 = st_pipeline/regex_engine.py norm（L37-49 取值面）：
 *  - name = scriptName ?: name ?: 回落名；find=findRegex、replace=replaceString、
 *    trim=trimStrings、placement（整数数组 → [RegexPlacement.fromCode]，未知值丢弃）；
 *  - disabled/markdownOnly/promptOnly/runOnEdit 布尔直读（缺省 false——runOnEdit
 *    缺省对齐 Python `bool(r.get('runOnEdit'))`，与领域模型默认值 true 不同，属导入语义）；
 *  - substituteRegex 兼容布尔与 0/1 数字（ST 两种存法都出现过）；
 *  - minDepth/maxDepth 可空整数（缺省 null = 不限）。
 *
 * 文件形态二选一（对齐 MR CharacterImportService.importRegexScripts）：
 *  - 根含 `regex_scripts`（或旧键 `regexes`，MR 同款兜底）数组 → 逐条导入（多条）；
 *  - 否则根本身视为单脚本（含 findRegex / scriptName / name 任一键才认）。
 *
 * 预设内置正则另走 [mapPresetBuiltIn]（extensions 下的数组，不做单脚本兜底）。
 *
 * 归属（ownerAssistantId/presetId/scope）不在 JSON 里，由调用方（VM）按落点 copy 覆写；
 * id 导入期一律新发 UUID（文件内旧 id 不带入，避免撞库）。
 */
object StRegexMapper {

    /**
     * @param root 文件根 JSON；
     * @param fallbackName 条目无名时的回落名（调用方保证非空白；多条时追加 -N 序号）。
     */
    fun mapMany(root: JsonElement, fallbackName: String = ""): List<RegexScript> {
        val obj = root.jsonObject
        val arr = (obj["regex_scripts"] ?: obj["regexes"]) as? JsonArray
        if (arr != null) return scriptsOf(arr, fallbackName)
        // 单脚本文件：至少要像脚本（有查找正则或名称键），否则视为非法格式返回空
        val looksLikeScript = obj.containsKey("findRegex") ||
            obj.strOrNull("scriptName") != null || obj.strOrNull("name") != null
        return if (looksLikeScript) listOf(scriptOf(obj, fallbackName)) else emptyList()
    }

    /**
     * 预设内置正则提取：只认 `extensions.regex_scripts`（旧键 `regexes` 兜底，对齐
     * MR PresetDetailVM 双键），**不做单脚本兜底**——预设文件根本身不是脚本，
     * extensions 下其它扩展键（可能恰含 name）不得误判。归属由调用方覆写
     * presetId + scope=PRESET。
     */
    fun mapPresetBuiltIn(root: JsonElement, fallbackName: String = ""): List<RegexScript> {
        val ext = (root as? JsonObject)?.get("extensions") as? JsonObject ?: return emptyList()
        val arr = (ext["regex_scripts"] ?: ext["regexes"]) as? JsonArray ?: return emptyList()
        return scriptsOf(arr, fallbackName)
    }

    private fun scriptsOf(arr: JsonArray, fallbackName: String) =
        arr.mapNotNull { it as? JsonObject }
            .mapIndexed { i, o -> scriptOf(o, "$fallbackName-${i + 1}") }

    private fun scriptOf(o: JsonObject, fallbackName: String) = RegexScript(
        id = UUID.randomUUID().toString(),
        name = o.strOrNull("scriptName")?.ifBlank { null }
            ?: o.strOrNull("name")?.ifBlank { null } ?: fallbackName,
        findRegex = o.strOrNull("findRegex") ?: "",
        replaceString = o.strOrNull("replaceString") ?: "",
        trimStrings = o.strList("trimStrings"),
        placement = (o["placement"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.intOrNull }
            .mapNotNull(RegexPlacement::fromCode),
        disabled = o.boolOrNull("disabled") ?: false,
        markdownOnly = o.boolOrNull("markdownOnly") ?: false,
        promptOnly = o.boolOrNull("promptOnly") ?: false,
        substituteRegex = o.truthy("substituteRegex"),
        runOnEdit = o.boolOrNull("runOnEdit") ?: false,
        minDepth = o.intOrNull("minDepth"),
        maxDepth = o.intOrNull("maxDepth"),
    )

    private fun JsonObject.strOrNull(key: String) =
        (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.boolOrNull(key: String) =
        (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.intOrNull(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.strList(key: String) = (this[key] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    /** 布尔或 0/1 数字统一判真（ST substituteRegex 两种存法兼容）。 */
    private fun JsonObject.truthy(key: String): Boolean {
        val p = this[key] as? JsonPrimitive ?: return false
        return p.booleanOrNull ?: ((p.intOrNull ?: 0) != 0)
    }
}
