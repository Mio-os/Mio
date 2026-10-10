package com.mine.minechat.core.domain.variable

import com.mine.minechat.core.model.MessageVariable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * MVU 变量宏的**纯文本语义**（`macro/MvuVariableMacros.kt` 的求值芯；JS-Slash-Runner
 * `src/function/macro_like.ts` 的可测拆层）：
 *
 * 1. **`$` 前缀键深度剔除**（`omitDeepBy`，`macro_like.ts:25-27`）——`$meta`/`$internal`
 *    是 MVU 的私账，不进 prompt；
 * 2. **get_ 文本** = `typeof value === 'string' ? value : JSON.stringify(value)`（`:96-109`）
 *    —— 数字按 JS 打印口径（整数值 Double 不带 `.0`）；
 * 3. **format_ 文本** = 字符串原样；非字符串 `YAML.stringify(value, {blockQuote:'literal'})`
 *    的 **M1 近似**（嵌套映射/序列/标量/多行块字面量；`format_quoted` 再把字符串值统一双引号
 *    〔`defaultStringType:'QUOTE_DOUBLE'`〕）。与 npm `yaml` 的逐字节一致是 M2 目标，偏差记 §5.9；
 * 4. **包装对象** = 路径根不是 `stat_data` 而是**整份 message variables**
 *    （`{stat_data, display_data, delta_data, schema, initialized_lorebooks}`，`:96-109`
 *    `get_variables_without_clone` 的形状）⇒ 卡片写 `{{get_message_variable::stat_data.a.b}}`。
 *    M1 无 `delta_data`/`schema`（D12/D8），键缺席 = 路径解析为 null，与「卡里引用了但没实现」
 *    的可见性一致。
 */
internal object VariableMacroFormat {

    /** 深度剔除 `$` 开头的键（含数组元素里的对象）。 */
    fun omitDollarPrefixed(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> {
            val kept = element.entries
                .filterNot { it.key.startsWith("$") }
                .associateTo(LinkedHashMap()) { it.key to omitDollarPrefixed(it.value) }
            JsonObject(kept)
        }

        is JsonArray -> JsonArray(element.map { omitDollarPrefixed(it) })
        else -> element
    }

    /** `JSON.stringify` 文本（紧凑、无空格；数字按 JS 打印口径；字符串带引号——顶层字符串的「原样返回」由调用方处理）。 */
    fun jsonStringify(element: JsonElement): String = when (element) {
        is JsonPrimitive -> when {
            element.isString -> element.toString()
            element === JsonNull -> "null"
            else -> jsNumberText(element)
        }

        else -> renderCompact(element, quotedStrings = true)
    }

    /** format_ / format_quoted_ 的文本：字符串原样；非字符串走 YAML 块风格近似。 */
    fun yamlFormat(element: JsonElement, quotedStrings: Boolean): String {
        if (element is JsonPrimitive && element.isString) return element.content
        return renderYaml(element, indent = 0, quotedStrings)
    }

    /**
     * 包装对象（路径根）：`stat_data` / `display_data` / `initialized_lorebooks` 尽其所有、
     * 其余键缺席。解析失败的字段按 null 落位（JS 侧那三个键永远存在，本端缺数据时的
     * 宽容落位，路径解析结果 = null，同「键缺席」）。
     */
    fun wrapVariables(variable: MessageVariable): JsonObject {
        val fields = LinkedHashMap<String, JsonElement>()
        fields["stat_data"] = parseOrJsonNull(variable.statData)
        variable.displayData?.let { fields["display_data"] = JsonPrimitive(it) }
        fields["initialized_lorebooks"] = parseOrJsonNull(variable.initializedLorebooks)
        return JsonObject(fields)
    }

    private fun parseOrJsonNull(text: String): JsonElement =
        StructuredData.parseStringOrNull(text) ?: JsonNull

    // ===== JSON.stringify =====

    /** 紧凑渲染（容器递归；字符串引号与转义 = kotlinx JsonPrimitive.toString 同口径）。 */
    private fun renderCompact(element: JsonElement, quotedStrings: Boolean): String = when (element) {
        is JsonObject -> element.entries.joinToString(",", "{", "}") {
            "\"${jsonEscape(it.key)}\":${renderCompact(it.value, quotedStrings)}"
        }

        is JsonArray -> element.joinToString(",", "[", "]") { renderCompact(it, quotedStrings) }
        is JsonPrimitive -> when {
            element.isString -> if (quotedStrings) element.toString() else element.content
            element === JsonNull -> "null"
            else -> jsNumberText(element)
        }

        else -> "null"
    }

    private fun jsonEscape(text: String): String =
        JsonPrimitive(text).toString().removePrefix("\"").removeSuffix("\"")

    /** JS 数字打印口径：整数 Double / Long 不带小数点（`JSON.stringify(2.0)` = `2`）。 */
    private fun jsNumberText(primitive: JsonPrimitive): String {
        val text = primitive.content
        val asDouble = primitive.doubleOrNull ?: return text
        if (asDouble.isNaN() || asDouble.isInfinite()) return text // JSON 容不下 ⇒ 原样（不可达防御）
        return if (asDouble == Math.floor(asDouble) && kotlin.math.abs(asDouble) < 1e15) {
            val asLong = asDouble.toLong()
            asLong.toString()
        } else {
            asDouble.toString()
        }
    }

    // ===== YAML 块风格（M1 近似）=====

    private fun renderYaml(element: JsonElement, indent: Int, quotedStrings: Boolean): String = when (element) {
        is JsonObject -> {
            if (element.isEmpty()) return "{}"
            val pad = "  ".repeat(indent)
            element.entries.joinToString("\n") { (key, value) ->
                when {
                    value is JsonObject && value.isNotEmpty() ->
                        "$pad${yamlKey(key)}:\n${renderYaml(value, indent + 1, quotedStrings)}"
                    value is JsonArray && value.isNotEmpty() ->
                        "$pad${yamlKey(key)}:\n${renderYaml(value, indent, quotedStrings)}"
                    // 块字面量仅明文风格（blockQuote:'literal'）；quoted 风格走转义双引号
                    isMultilineString(value) && !quotedStrings ->
                        "$pad${yamlKey(key)}: |-\n${literalBlock(value as JsonPrimitive, pad + "  ")}"
                    else -> "$pad${yamlKey(key)}: ${yamlScalar(value, quotedStrings)}"
                }
            }
        }

        is JsonArray -> {
            if (element.isEmpty()) return "[]"
            val pad = "  ".repeat(indent)
            element.joinToString("\n") { item ->
                when {
                    // npm yaml 紧凑形：容器项首键与短横线同行（`- c: 3`），后续行 indent+1
                    item is JsonObject && item.isNotEmpty() -> compactDash(pad, indent, renderYaml(item, indent + 1, quotedStrings))
                    item is JsonArray && item.isNotEmpty() -> compactDash(pad, indent, renderYaml(item, indent + 1, quotedStrings))
                    isMultilineString(item) && !quotedStrings ->
                        "$pad- |-\n${literalBlock(item as JsonPrimitive, pad + "  ")}"
                    else -> "$pad- ${yamlScalar(item, quotedStrings)}"
                }
            }
        }

        else -> yamlScalar(element, quotedStrings)
    }

    /** 键恒 PLAIN（`defaultKeyType:'PLAIN'`）；安全字符直接写，不安全双引号。 */
    private fun yamlKey(key: String): String = if (isPlainSafe(key)) key else "\"${jsonEscape(key)}\""

    private fun yamlScalar(element: JsonElement, quotedStrings: Boolean): String = when {
        element is JsonPrimitive && element.isString -> {
            val text = element.content
            if (quotedStrings) "\"${jsonEscape(text)}\""
            else if (isPlainSafe(text)) text
            else "\"${jsonEscape(text)}\""
        }

        element is JsonPrimitive && element === JsonNull -> "null"
        element is JsonPrimitive -> jsNumberText(element) // 布尔/数字原样
        element is JsonObject -> renderYaml(element, 0, quotedStrings) // 空容器走上文 "{}"
        element is JsonArray -> renderYaml(element, 0, quotedStrings)
        else -> "null"
    }

    private fun isMultilineString(element: JsonElement): Boolean =
        element is JsonPrimitive && element.isString && element.content.contains('\n')

    /** 容器序列项紧凑化：体（indent+1 起头）首行上提到短横线后（`- c: 3` / `- - 1`）。 */
    private fun compactDash(pad: String, indent: Int, body: String): String {
        val firstPad = "  ".repeat(indent + 1)
        return "$pad- ${body.removePrefix(firstPad)}"
    }

    private fun literalBlock(value: JsonPrimitive, pad: String): String =
        value.content.split('\n').joinToString("\n") { line ->
            if (line.isBlank()) "" else "$pad$line"
        }

    /**
     * PLAIN 风格安全判定（yaml 2.9.1 实测口径）：指示符/冒号空格/井号注释/首尾空白/
     * **数值样/布尔·null 字面量**（重读会变类型 ⇒ 宿主强制引号：`"0123"`、`"true"`、`"null"`）
     * ⇒ 必须引号。
     */
    private fun isPlainSafe(text: String): Boolean {
        if (text.isEmpty()) return false
        if (text != text.trim()) return false
        if (text.contains(": ") || text.endsWith(":")) return false
        if (text.contains(" #")) return false
        if (text.contains('\n') || text.contains('\t')) return false
        if (text == "~") return false
        when (text.lowercase()) {
            "true", "false", "null", ".inf", "-.inf", ".nan", "infinity", "-infinity", "nan" -> return false
        }
        if (text.toDoubleOrNull() != null) return false
        if (HEX_LIKE.matches(text) || OCTAL_LIKE.matches(text)) return false
        val first = text.first()
        if (first in "-?:,[]{}#&*!|>'\"%@`") {
            // `- `/`? `/`: ` 这类「指示符 + 空白」才危险；紧贴字母的连字符（如 `-5`）安全
            if (text.length == 1 || text[1] == ' ') return false
        }
        return true
    }

    private val HEX_LIKE = Regex("0[xX][0-9a-fA-F]+")
    private val OCTAL_LIKE = Regex("0[oO][0-7]+")
}