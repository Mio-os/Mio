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

// ST 正则脚本导入 mapper：SillyTavern regex JSON 树 → 归一化 RegexScript 列表（语义对照 st_pipeline/regex_engine.py）。
// 归属字段由调用方覆写；id 导入期一律新发 UUID。
object StRegexMapper {

    // 导入入口：根含 regex_scripts/regexes 数组则逐条导入，否则根本身视为单脚本；fallbackName 为无名条目回落名。
    fun mapMany(root: JsonElement, fallbackName: String = ""): List<RegexScript> {
        val obj = root.jsonObject
        val arr = (obj["regex_scripts"] ?: obj["regexes"]) as? JsonArray
        if (arr != null) return scriptsOf(arr, fallbackName)
        // 单脚本文件：至少要像脚本（有查找正则或名称键），否则视为非法格式返回空
        val looksLikeScript = obj.containsKey("findRegex") ||
            obj.strOrNull("scriptName") != null || obj.strOrNull("name") != null
        return if (looksLikeScript) listOf(scriptOf(obj, fallbackName)) else emptyList()
    }

    // 预设内置正则提取：只认 extensions.regex_scripts（regexes 兜底），不做单脚本兜底；归属由调用方覆写。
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

    // 布尔或 0/1 数字统一判真（substituteRegex 兼容 ST 两种存法）。
    private fun JsonObject.truthy(key: String): Boolean {
        val p = this[key] as? JsonPrimitive ?: return false
        return p.booleanOrNull ?: ((p.intOrNull ?: 0) != 0)
    }
}
