package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * YAML 子集的**标量层**：注释剥离、映射键切分、三种标量（单引号/双引号/裸）的打字。
 * 从 [YamlSubset] 拆出只为守「单 `.kt` 300 行」硬门。
 *
 * ## 打字口径（YAML 1.2 core 的可读子集，对齐 npm `yaml` 默认 schema）
 * - `true/True/TRUE`、`false/False/FALSE` → 布尔；`null/Null/NULL/~`、空 → null；
 * - 十进制整数 `[-+]?d+`（含正号）→ Long；小数（含 `.5` 形、指数）→ Double；
 * - `.inf/.nan`、`0x/0o` 进制 → **按字符串**（JSON 容不下 inf/nan；进制记方案 §5.9）；
 * - 其余 → 字符串原样（裸标量不发生任何转义）。
 *
 * ## 明确不支持（返回 null ⇒ 解析失败可见，绝不静默吞）
 * - 锚点 `&a` / 别名 `*a` / 标签 `!!str`（`YAML {merge:true}` 的 `<<:` 合并键也在此列）；
 * - 双引号里未识别的转义序列；引号后还有残余字符。
 */
internal object YamlScalars {

    private val INT = Regex("""[-+]?\d+""")

    /** 有小数点或指数才算浮点（整数先判走 [INT]）。 */
    private val FLOAT = Regex("""[-+]?(\d+\.\d*|\.\d+|\d+)([eE][-+]?\d+)?""")

    /** 剥行内注释：`#` 须在行首或前面是空白，且不在引号内（YAML 规则）。 */
    fun stripComment(line: String): String {
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inSingle -> if (c == '\'') {
                    if (line.getOrNull(i + 1) == '\'') i++ else inSingle = false
                }

                inDouble -> if (c == '\\') i++ else if (c == '"') inDouble = false

                c == '\'' -> inSingle = true
                c == '"' -> inDouble = true
                c == '#' && (i == 0 || line[i - 1] == ' ' || line[i - 1] == '\t') -> return line.substring(0, i)
            }
            i++
        }
        return line
    }

    /**
     * 是不是映射行：返回（键原文, 冒号后的剩余），不是映射行返回 null。
     * 切分点 = **第一个不在引号/花括号里的、后跟空白或行尾的冒号**——`http://x` 这种键内冒号
     * 不后随空白，天然不切；`{a: 1}` 流式整行因深度 > 0 不切（交给标量层走 JSON5）。
     */
    fun splitKey(line: String): Pair<String, String>? {
        val text = stripComment(line).trimEnd()
        if (text.isEmpty()) return null
        var quote: Char? = null
        var depth = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (quote != null) {
                when {
                    c == '\\' && quote == '"' -> i++
                    c == quote -> quote = null
                }
            } else {
                when (c) {
                    '\'', '"' -> quote = c
                    '[', '{' -> depth++
                    ']', '}' -> depth--
                    ':' -> if (depth == 0 && (i + 1 == text.length || text[i + 1] == ' ' || text[i + 1] == '\t')) {
                        val rest = if (i + 1 == text.length) "" else text.substring(i + 1).trim()
                        return text.substring(0, i).trim() to rest
                    }
                }
            }
            i++
        }
        return null
    }

    /** 键解码：带引号去引号、裸键原样；空键 / 残缺引号 ⇒ null（失败可见）。 */
    fun decodeKey(raw: String): String? = when {
        raw.length >= 2 && raw.first() == '\'' && raw.last() == '\'' -> singleBody(raw)
        raw.length >= 2 && raw.first() == '"' && raw.last() == '"' -> doubleBody(raw)
        raw.isEmpty() -> null
        raw.first() == '\'' || raw.first() == '"' -> null
        else -> raw
    }

    /** 值打字入口（[text] 已 trim）：流式 `{`/`[` 先走 [LenientJson]，失败再**裸词补引号**重试。 */
    fun scalarOrNull(text: String): JsonElement? = when {
        text.isEmpty() -> JsonNull
        text.first() == '\'' -> singleBody(text)?.let(::JsonPrimitive)
        text.first() == '"' -> doubleBody(text)?.let(::JsonPrimitive)
        text.first() == '{' || text.first() == '[' ->
            LenientJson.parseOrNull(text) ?: LenientJson.parseOrNull(quoteFlowBareWords(text))
        text.first() == '&' || text.first() == '*' || text.first() == '!' -> null
        else -> plainScalar(text)
    }

    private fun plainScalar(text: String): JsonElement = when {
        text == "~" || text.equals("null", ignoreCase = true) -> JsonNull
        text.equals("true", ignoreCase = true) -> JsonPrimitive(true)
        text.equals("false", ignoreCase = true) -> JsonPrimitive(false)
        INT.matches(text) -> text.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(text)
        FLOAT.matches(text) && (text.contains('.') || text.contains('e') || text.contains('E')) ->
            text.toDoubleOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(text)

        else -> JsonPrimitive(text)
    }

    /**
     * 流式容器的裸词补引号：YAML 允许 `[a, b]` / `{k: v}` 的裸值，JSON5 不允许（只放裸键）。
     * 夹在分隔符（`,``:``[``]``{``}`）之间、又不是数字/true/false/null 的裸词一律补双引号；
     * 已带引号的部分原样透传。产物只喂 [LenientJson]，仍失败 ⇒ null（失败可见）。
     */
    private fun quoteFlowBareWords(text: String): String {
        val out = StringBuilder()
        val bare = StringBuilder()
        var quote: Char? = null

        fun flush() {
            val token = bare.toString().trim()
            bare.setLength(0)
            if (token.isEmpty()) return
            val literal = token.equals("true", true) || token.equals("false", true) ||
                token.toLongOrNull() != null || token.toDoubleOrNull() != null
            out.append(
                when {
                    literal -> token
                    token == "~" -> "null"
                    else -> "\"$token\""
                },
            )
        }

        for (c in text) {
            if (quote != null) {
                out.append(c)
                if (c == quote) quote = null
                continue
            }
            when (c) {
                '\'', '"' -> {
                    flush()
                    quote = c
                    out.append(c)
                }

                '[', '{' -> {
                    flush()
                    out.append(c)
                }

                ']', '}', ',', ':' -> {
                    flush()
                    out.append(c)
                }

                else -> bare.append(c)
            }
        }
        flush()
        return out.toString()
    }

    /** 单引号（整串消费；`''` 转义成 `'`；未闭合/闭后有残余 ⇒ null）。 */
    private fun singleBody(text: String): String? {
        val body = StringBuilder()
        var i = 1
        while (i < text.length) {
            val c = text[i]
            if (c == '\'') {
                if (text.getOrNull(i + 1) == '\'') {
                    body.append('\'')
                    i += 2
                    continue
                }
                return if (i + 1 == text.length) body.toString() else null
            }
            body.append(c)
            i++
        }
        return null
    }

    /** 双引号（整串消费；JSON 系转义；未知转义 ⇒ null）。 */
    private fun doubleBody(text: String): String? {
        val body = StringBuilder()
        var i = 1
        while (i < text.length) {
            val c = text[i]
            if (c == '\\') {
                val next = text.getOrNull(i + 1) ?: return null
                when (next) {
                    '"' -> body.append('"')
                    '\\' -> body.append('\\')
                    '/' -> body.append('/')
                    'n' -> body.append('\n')
                    't' -> body.append('\t')
                    'r' -> body.append('\r')
                    'b' -> body.append('\b')
                    'f' -> body.append(12.toChar()) // FF：源码里写裸控制字符易被工具链破坏
                    'u' -> {
                        val hex = text.substring(minOf(i + 2, text.length), minOf(i + 6, text.length))
                        val code = hex.takeIf { it.length == 4 }?.toIntOrNull(16) ?: return null
                        body.append(code.toChar())
                        i += 6
                        continue
                    }

                    else -> return null
                }
                i += 2
                continue
            }
            if (c == '"') return if (i + 1 == text.length) body.toString() else null
            body.append(c)
            i++
        }
        return null
    }
}