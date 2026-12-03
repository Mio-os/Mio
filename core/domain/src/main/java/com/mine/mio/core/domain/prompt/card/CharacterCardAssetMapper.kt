package com.mine.mio.core.domain.prompt.card

import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// 卡内嵌资产归一：data.extensions.regex_scripts → SCOPED 显示正则（过滤纯 promptOnly 发包正则）。
object CharacterCardAssetMapper {

    fun scriptsOf(data: JsonObject): List<RegexScript> {
        val ext = data["extensions"] as? JsonObject ?: return emptyList()
        val arr = ext["regex_scripts"] as? JsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { i, el ->
            val obj = el as? JsonObject ?: JsonObject(emptyMap())
            val promptOnly = truthy(obj["promptOnly"])
            val markdownOnly = truthy(obj["markdownOnly"])
            if (promptOnly && !markdownOnly) null else normScript(obj, i)
        }
    }

    private fun normScript(r: JsonObject, index: Int) = RegexScript(
        id = r["id"]?.primitiveContent?.takeIf { it.isNotBlank() } ?: "rx-$index",
        name = truthyString(r["scriptName"]).ifBlank { truthyString(r["name"]) },
        scope = RegexScope.SCOPED,
        findRegex = truthyString(r["findRegex"]),
        replaceString = truthyString(r["replaceString"]),
        trimStrings = strList(r["trimStrings"]),
        placement = (r["placement"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonPrimitive)?.content?.toIntOrNull()?.let(RegexPlacement::fromCode)
        },
        disabled = truthy(r["disabled"]),
        minDepth = r.intOrNullSafe("minDepth"),
        maxDepth = r.intOrNullSafe("maxDepth"),
    )

    internal fun truthy(el: JsonElement?): Boolean = when (el) {
        null, is JsonNull -> false
        is JsonPrimitive -> when {
            el.isString -> el.content.isNotEmpty()
            el.content == "true" -> true
            el.content == "false" -> false
            else -> (el.content.toDoubleOrNull() ?: 1.0) != 0.0
        }
        is JsonArray -> el.isNotEmpty()
        is JsonObject -> el.isNotEmpty()
    }

    internal fun truthyString(el: JsonElement?): String =
        if (truthy(el)) (el as? JsonPrimitive)?.content.orEmpty() else ""

    private fun strList(el: JsonElement?): List<String> =
        (el as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }
            ?: emptyList()

    private fun JsonObject.intOrNullSafe(key: String): Int? {
        val p = this[key] as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.content.toIntOrNull() ?: p.content.toDoubleOrNull()?.toInt()
    }

    private val JsonElement?.primitiveContent: String?
        get() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
}
