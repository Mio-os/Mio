package com.mine.mio.core.domain.prompt.regex

import com.mine.mio.core.model.RegexScript
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 显示正则导出 writer：归一化 RegexScript → 兼容 ST 显示正则 JSON，保证导出→再导入往返无损。
object StRegexWriter {

    fun toJsonArray(scripts: List<RegexScript>): JsonArray = buildJsonArray {
        scripts.forEach { add(toJson(it)) }
    }

    fun toJson(s: RegexScript): JsonObject = buildJsonObject {
        put("scriptName", s.name)
        put("findRegex", s.findRegex)
        put("replaceString", s.replaceString)
        put("trimStrings", buildJsonArray { s.trimStrings.forEach { add(JsonPrimitive(it)) } })
        put("placement", buildJsonArray { s.placement.forEach { add(JsonPrimitive(it.code)) } })
        put("disabled", s.disabled)
        put("markdownOnly", true)
        put("promptOnly", false)
        put("minDepth", s.minDepth)
        put("maxDepth", s.maxDepth)
    }
}
