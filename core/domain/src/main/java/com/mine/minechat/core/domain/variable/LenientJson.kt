package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 宽松 JSON 解析（**JSON5 常用子集**，为 [ValueEvaluator] 第 3 级服务）。
 *
 * ## 为什么必须自建
 * MVU 在这一级用的是 **JSON5**（`update_variables.ts:247`），而本项目全仓只用 kotlinx 的**严格** `Json`
 * （`isLenient` / JSON5 全项目无先例，见各 `Json.parseToJsonElement` 调用点）⇒ 卡片里常见的
 * `{'hp': 3}` / `{hp: 3}` / `[1,2,]` 若照严格解析全部失败，会**静默退化成一个字符串**
 * （变量槽里躺着一整串 `{'hp': 3}`）—— 那是最坏的失败形态，故本级不能省。
 *
 * ## 覆盖面（刻意等于 JSON5 的常用子集，不是完整 JSON5）
 * 单/双引号字符串、**无引号键**、**尾逗号**、`+` 前缀数字、`//` 与 `/* */` 注释、四种字面量。
 * **不支持**：`Infinity` / `NaN` / `0x` 十六进制 / 多行字符串续行 —— 遇到就整体返回 null
 * （交给后面几级，最终落到字符串或按 [ValueEvaluator] 的口径拒绝）。
 */
internal object LenientJson {

    /** 解析失败一律 `null`，绝不抛 —— 调用方靠枚举候选、见 [ValueEvaluator]。 */
    fun parseOrNull(text: String): JsonElement? = try {
        val parser = Parser(text)
        val value = parser.parseValue()
        parser.skipTrivia()
        if (parser.eof) value else null
    } catch (_: MalformedJson) {
        null
    }

    private class MalformedJson : RuntimeException()

    private class Parser(private val src: String) {
        private var pos = 0

        val eof: Boolean get() = pos >= src.length

        fun skipTrivia() {
            while (pos < src.length) {
                val c = src[pos]
                when {
                    c.isWhitespace() -> pos++
                    c == '/' && pos + 1 < src.length && src[pos + 1] == '/' -> {
                        while (pos < src.length && src[pos] != '\n') pos++
                    }

                    c == '/' && pos + 1 < src.length && src[pos + 1] == '*' -> {
                        pos += 2
                        while (pos + 1 < src.length && !(src[pos] == '*' && src[pos + 1] == '/')) pos++
                        pos = minOf(pos + 2, src.length)
                    }

                    else -> return
                }
            }
        }

        fun parseValue(): JsonElement {
            skipTrivia()
            if (eof) throw MalformedJson()
            return when (val c = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"', '\'' -> JsonPrimitive(parseQuoted(c))
                else -> parseBare()
            }
        }

        private fun parseObject(): JsonObject {
            expect('{')
            val map = LinkedHashMap<String, JsonElement>()
            skipTrivia()
            if (peek() == '}') {
                pos++
                return JsonObject(map)
            }
            while (true) {
                skipTrivia()
                val key = if (peek() == '"' || peek() == '\'') parseQuoted(src[pos]) else parseBareKey()
                skipTrivia()
                expect(':')
                map[key] = parseValue()
                skipTrivia()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonObject(map)
                    }

                    else -> throw MalformedJson()
                }
                skipTrivia()
                // 尾逗号：`,` 之后直接是 `}`
                if (peek() == '}') {
                    pos++
                    return JsonObject(map)
                }
            }
        }

        private fun parseArray(): JsonArray {
            expect('[')
            val items = mutableListOf<JsonElement>()
            skipTrivia()
            if (peek() == ']') {
                pos++
                return JsonArray(items)
            }
            while (true) {
                items += parseValue()
                skipTrivia()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonArray(items)
                    }

                    else -> throw MalformedJson()
                }
                skipTrivia()
                if (peek() == ']') {
                    pos++
                    return JsonArray(items)
                }
            }
        }

        private fun parseBare(): JsonElement {
            val start = pos
            while (pos < src.length && !isDelimiter(src[pos])) pos++
            val token = src.substring(start, pos)
            if (token.isEmpty()) throw MalformedJson()
            return when (token) {
                "true" -> JsonPrimitive(true)
                "false" -> JsonPrimitive(false)
                "null" -> JsonNull
                else -> numberToken(token) ?: throw MalformedJson()
            }
        }

        private fun parseBareKey(): String {
            skipTrivia()
            val start = pos
            while (pos < src.length && !isDelimiter(src[pos]) && src[pos] != ':') pos++
            if (pos == start) throw MalformedJson()
            return src.substring(start, pos).trim()
        }

        private fun parseQuoted(quote: Char): String {
            expect(quote)
            val sb = StringBuilder()
            while (true) {
                if (eof) throw MalformedJson()
                val c = src[pos++]
                when {
                    c == quote -> return sb.toString()
                    c == '\\' -> {
                        if (eof) throw MalformedJson()
                        val esc = src[pos++]
                        when (esc) {
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                if (pos + 4 > src.length) throw MalformedJson()
                                val hex = src.substring(pos, pos + 4).toIntOrNull(16) ?: throw MalformedJson()
                                sb.append(hex.toChar())
                                pos += 4
                            }

                            else -> sb.append(esc) // \" \' \\ \/ 以及任何未知转义 = 该字符本身
                        }
                    }

                    else -> sb.append(c)
                }
            }
        }

        private fun expect(c: Char) {
            skipTrivia()
            if (eof || src[pos] != c) throw MalformedJson()
            pos++
        }

        private fun peek(): Char = if (eof) '\u0000' else src[pos]

        private fun isDelimiter(c: Char): Boolean =
            c.isWhitespace() || c == ',' || c == '}' || c == ']' || c == '{' || c == '[' || c == ':'
    }

    /**
     * 数字字面量：**整数给 `Long`、带小数点/指数给 `Double`** —— 不是洁癖，是为了 `toString` 与 JS 一致
     * （JS 里 `JSON.stringify(10)` = `"10"`；若一律 Double 会写出 `10.0`，逐字节对拍立刻偏）。
     */
    private fun numberToken(token: String): JsonPrimitive? {
        val normalized = token.removePrefix("+")
        val isIntegral = normalized.none { it == '.' || it == 'e' || it == 'E' }
        return if (isIntegral) {
            normalized.toLongOrNull()?.let { JsonPrimitive(it) }
                ?: normalized.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { JsonPrimitive(it) }
        } else {
            normalized.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { JsonPrimitive(it) }
        }
    }
}