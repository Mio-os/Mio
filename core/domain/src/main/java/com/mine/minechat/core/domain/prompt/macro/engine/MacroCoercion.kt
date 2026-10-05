package com.mine.minechat.core.domain.prompt.macro.engine

import java.math.BigInteger

/**
 * JS 弱类型强转单点收敛 —— 方案 §10.5①/R-13：jsToNumber/jsToString/jsTruthy/jsStrictEquals/
 * 布尔字面量判定全部在此，definitions 与 Walker 禁止散落自判。
 * 语义参照 ECMAScript（ST 宿主即浏览器 JS），逐规格移植并经样例核verified：
 * 5.0→"5"、100.0→"100"、1.234e7→"12340000"、0.001→"0.001"、1e-6→"0.000001"、
 * 1e-7→"1e-7"、1e21→"1e+21"、4.9e-324→"4.9e-324"。
 */
internal object MacroCoercion {

    /** JS `Number(str)`（StringToNumber 规格）。非字符串输入用 [jsToNumberOf]。 */
    fun jsToNumber(value: String): Double {
        // JS 允许首尾空白（WhiteSpace + LineTerminator；Java isWhitespace 不含 NBSP/BOM，补上）
        val s = value.trim { it.isWhitespace() || it == '\u00A0' || it == '\uFEFF' }
        if (s.isEmpty()) return 0.0
        var body = s
        var sign = 1.0
        when {
            body.startsWith("+") -> body = body.substring(1)
            body.startsWith("-") -> { sign = -1.0; body = body.substring(1) }
        }
        if (body == "Infinity") return sign * Double.POSITIVE_INFINITY
        // 进制字面量（JS：0x/0b/0o， digits 非法 → NaN）
        val radix = when {
            body.startsWith("0x", true) -> 16
            body.startsWith("0b", true) -> 2
            body.startsWith("0o", true) -> 8
            else -> null
        }
        if (radix != null) {
            val digits = body.substring(2)
            if (digits.isEmpty()) return Double.NaN
            return try {
                sign * BigInteger(digits, radix).toDouble()
            } catch (_: NumberFormatException) {
                Double.NaN
            }
        }
        // 十进制（StrDecimalLiteral；不能用裸 toDoubleOrNull —— Kotlin 收 "1d"/"1f"/十六进制浮点 "0x1p3"，JS 拒）
        if (!DECIMAL_REGEX.matches(body)) return Double.NaN
        return sign * (body.toDoubleOrNull() ?: return Double.NaN)
    }

    /** JS `Number(any)`：本引擎值域 = String | Double | Boolean | null（List 走 String 化后再转）。 */
    fun jsToNumberOf(value: Any?): Double = when (value) {
        null -> 0.0
        is Double -> value
        is Boolean -> if (value) 1.0 else 0.0
        is String -> jsToNumber(value)
        else -> jsToNumber(jsStringOf(value))
    }

    private val DECIMAL_REGEX = Regex("""^((\d+\.?\d*|\.\d+)([eE][+-]?\d+)?)$""")

    /**
     * JS `String(num)`（Number::toString(x, 10) 规格）。
     * Java Double.toString 与 JS 同为最短往返十进制，数位序列一致；差异仅在呈现格式，
     * 故取其数位后按 ECMAScript 的 s/k/n 规则重排。
     */
    fun jsToString(value: Double): String {
        if (value.isNaN()) return "NaN"
        if (value == Double.POSITIVE_INFINITY) return "Infinity"
        if (value == Double.NEGATIVE_INFINITY) return "-Infinity"
        if (value == 0.0) return "0" // 含 -0（JS：-0 → "0"）
        val abs = kotlin.math.abs(value)
        val java = abs.toString() // 形如 "5.0" / "1.234E7" / "0.001"
        val eIdx = java.indexOf('E')
        val mantissa = if (eIdx >= 0) java.substring(0, eIdx) else java
        val exp10 = if (eIdx >= 0) java.substring(eIdx + 1).toInt() else 0
        val dotIdx = mantissa.indexOf('.')
        val intPart = if (dotIdx >= 0) mantissa.substring(0, dotIdx) else mantissa
        val fracPart = if (dotIdx >= 0) mantissa.substring(dotIdx + 1) else ""
        val allDigits = intPart + fracPart
        val leadingZeros = allDigits.indexOfFirst { it != '0' } // 值非零 → 必有非零位
        // ECMAScript Number::toString：n = 十进制点位置（intPart 位数 + exp10，扣除前导零）
        val n = exp10 + intPart.length - leadingZeros
        val digits = allDigits.substring(leadingZeros).trimEnd('0').ifEmpty { "0" }
        val k = digits.length
        val body = when {
            k <= n && n <= 21 -> digits + "0".repeat(n - k)
            0 < n && n <= 21 -> digits.substring(0, n) + "." + digits.substring(n)
            -6 < n && n <= 0 -> "0." + "0".repeat(-n) + digits
            k == 1 -> digits + "e" + expSuffix(n - 1)
            else -> digits[0] + "." + digits.substring(1) + "e" + expSuffix(n - 1)
        }
        return if (value < 0) "-$body" else body
    }

    private fun expSuffix(exp: Int): String = if (exp >= 0) "+$exp" else "$exp"

    /** JS truthiness（值域 String|Double|Boolean|List|null；''、0、NaN、false、null 为假，List 恒真）。 */
    fun jsTruthy(value: Any?): Boolean = when (value) {
        null -> false
        is Boolean -> value
        is String -> value.isNotEmpty()
        is Double -> value != 0.0 && !value.isNaN()
        else -> true
    }

    /** JS `===`（本引擎值域：同型同值；Double NaN !== NaN；异型恒 false）。 */
    fun jsStrictEquals(a: Any?, b: Any?): Boolean = when {
        a is Double && b is Double -> a == b // NaN == NaN 在 Kotlin 为 false，同 JS
        a is String && b is String -> a == b
        a is Boolean && b is Boolean -> a == b
        a == null && b == null -> true
        else -> false
    }

    private val TRUE_BOOLEANS = setOf("on", "true", "1")
    private val FALSE_BOOLEANS = setOf("off", "false", "0")

    /** ST isTrueBoolean（variables.js 语义：trim + lowercase ∈ ['on','true','1']）。 */
    fun isTrueBoolean(value: String): Boolean = value.trim().lowercase() in TRUE_BOOLEANS

    /** ST isFalseBoolean（trim + lowercase ∈ ['off','false','0']）。 */
    fun isFalseBoolean(value: String): Boolean = value.trim().lowercase() in FALSE_BOOLEANS

    /** JS `String.prototype.trim`（WhiteSpace+LineTerminator；Java isWhitespace 缺 NBSP/BOM，补齐）。 */
    fun jsTrim(value: String): String = value.trim { isJsWhitespace(it) }

    /** JS `String.prototype.trimStart`。 */
    fun jsTrimStart(value: String): String = value.trimStart { isJsWhitespace(it) }

    private fun isJsWhitespace(c: Char): Boolean = c.isWhitespace() || c == '\u00A0' || c == '\uFEFF'

    /** ST MACRO_IDENTIFIER_PATTERN `^[a-zA-Z][\w-_]*$`（`//` 注释宏为特例，调用点判）。 */
    val IDENTIFIER_REGEX = Regex("^[a-zA-Z][\\w\\-_]*$")

    /** JS `String(any)`（模板插值 `${}` 语义；值域 String|Double|Boolean|List|Map|null）。 */
    fun jsStringOf(value: Any?): String = when (value) {
        null -> "null"
        is String -> value
        is Double -> jsToString(value)
        is List<*> -> value.joinToString(",") { jsStringOf(it) } // Array.prototype.toString
        else -> value.toString()
    }

    /**
     * JS `JSON.stringify(any)`（紧凑格式；本引擎值域 String|Double|Boolean|List|Map|null）。
     * 数字经 [jsToString]（JSON.stringify 的 Number 序列化 = Number::toString(x,10)）；
     * 字符串转义借 kotlinx JsonPrimitive（与 JSON.stringify 引号/转义规则一致）。
     * NaN/Infinity → "null" 分支不移植：变量仓库存不出 NaN（add 的 isNaN 短路），禁冗余。
     */
    fun jsonStringify(value: Any?): String = when (value) {
        null -> "null"
        is String -> kotlinx.serialization.json.JsonPrimitive(value).toString()
        is Double -> jsToString(value)
        is Boolean -> value.toString()
        is List<*> -> value.joinToString(",", "[", "]") { jsonStringify(it) }
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) ->
            kotlinx.serialization.json.JsonPrimitive(k.toString()).toString() + ":" + jsonStringify(v)
        }
        else -> kotlinx.serialization.json.JsonPrimitive(value.toString()).toString()
    }
}
