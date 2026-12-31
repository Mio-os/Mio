package com.mine.mio.core.domain.prompt.regex

import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.util.UUID

// 显示正则脚本导入 mapper：兼容 ST regex JSON 树 → 归一化纯显示 RegexScript 列表；自动忽略纯 promptOnly 发包正则。
object StRegexMapper {

    fun mapMany(root: JsonElement, fallbackName: String = ""): List<RegexScript> {
        val obj = root.jsonObject
        val arr = (obj["regex_scripts"] ?: obj["regexes"]) as? JsonArray
        if (arr != null) return scriptsOf(arr, fallbackName)
        val looksLikeScript = obj.containsKey("findRegex") ||
            obj.strOrNull("scriptName") != null || obj.strOrNull("name") != null
        if (!looksLikeScript) return emptyList()
        return listOfNotNull(scriptOfOrNull(obj, fallbackName))
    }

    private fun scriptsOf(arr: JsonArray, fallbackName: String) =
        arr.mapNotNull { it as? JsonObject }
            .mapIndexedNotNull { i, o -> scriptOfOrNull(o, "$fallbackName-${i + 1}") }

    private fun scriptOfOrNull(o: JsonObject, fallbackName: String): RegexScript? {
        val promptOnly = o.boolOrNull("promptOnly") ?: false
        val markdownOnly = o.boolOrNull("markdownOnly") ?: false
        if (promptOnly && !markdownOnly) return null
        return RegexScript(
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
            minDepth = o.intOrNull("minDepth"),
            maxDepth = o.intOrNull("maxDepth"),
        )
    }

    private fun JsonObject.strOrNull(key: String) =
        (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.boolOrNull(key: String) =
        (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.intOrNull(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.strList(key: String) = (this[key] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
}
