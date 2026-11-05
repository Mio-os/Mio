package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexScript
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// ST 正则脚本导出 writer：归一化 RegexScript → SillyTavern regex JSON，StRegexMapper 的反方向，保证导出→再导入往返无损。
object StRegexWriter {

    // 批量 → regex_scripts 数组树。
    fun toJsonArray(scripts: List<RegexScript>): JsonArray = buildJsonArray {
        scripts.forEach { add(toJson(it)) }
    }

    // 单脚本 → ST JSON 树。
    fun toJson(s: RegexScript): JsonObject = buildJsonObject {
        put("scriptName", s.name)
        put("findRegex", s.findRegex)
        put("replaceString", s.replaceString)
        put("trimStrings", buildJsonArray { s.trimStrings.forEach { add(JsonPrimitive(it)) } })
        put("placement", buildJsonArray { s.placement.forEach { add(JsonPrimitive(it.code)) } })
        put("disabled", s.disabled)
        put("markdownOnly", s.markdownOnly)
        put("promptOnly", s.promptOnly)
        put("substituteRegex", s.substituteRegex)
        put("runOnEdit", s.runOnEdit)
        put("minDepth", s.minDepth) // null → JsonNull（ST 原生同款显式 null）
        put("maxDepth", s.maxDepth)
    }
}
