package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexScript
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * ST 正则脚本导出 writer：归一化 [RegexScript] → SillyTavern regex JSON，
 * [StRegexMapper] 的反方向（键名 = 其正向读取面，保证「导出 → 再导入」往返无损）。
 * 供 StPresetExporter 把预设内置正则回写 `extensions.regex_scripts[]`。
 *
 * 语义对齐 regex_engine.py norm 取值面：placement 回写整数码（未知值导入期已丢弃）；
 * minDepth/maxDepth 恒写键——不限深落**显式 null**（ST 原生实证：sample-regex.json 与
 * 真实卡 TGv3.2 内嵌脚本皆写 null 而非省键；读取面 null ≡ 缺键，往返语义不变）；
 * 布尔全量直写（含 runOnEdit——writer 不做缺省判别，保真优先）。
 * 名称写 `scriptName`（ST 正键，`name` 为导入兼容读取面）。
 */
object StRegexWriter {

    /** 批量 → `regex_scripts` 数组树。 */
    fun toJsonArray(scripts: List<RegexScript>): JsonArray = buildJsonArray {
        scripts.forEach { add(toJson(it)) }
    }

    /** 单脚本 → ST JSON 树。 */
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
