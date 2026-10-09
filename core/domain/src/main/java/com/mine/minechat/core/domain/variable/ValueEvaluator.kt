package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * 命令值求值（MVU `parseCommandValue`，`update_variables.ts:226-325` 的**有意收窄版**）。
 *
 * ## 级联顺序（逐条对齐 MVU，只有第 4 级被换掉）
 * | 级 | MVU | 本端 |
 * |---|---|---|
 * | 1 | `true`/`false`/`null`/`undefined` 字面量（`:231-234`） | 同（`undefined` → `null`，JSON 里没有 undefined） |
 * | 2 | `JSON.parse`（`:238`） | kotlinx 严格 `Json` |
 * | 3 | `{…}`/`[…]` 走 **JSON5**（`:241-254`） | [LenientJson]（JSON5 常用子集） |
 * | 4 | 单引号走 **YAML**（`:258-264`） | 取单引号标量语义：剥引号 + `''`→`'`（反斜杠保持字面） |
 * | 5 | **mathjs** 表达式求值（`:269-297`） | [Arithmetic] 四则；**超出四则的表达式 ⇒ [Result.Unsupported] 拒绝** |
 * | 6 | `YAML.parse`（`:316-321`） | 并入第 7 级的字符串兜底（对非括号文本，YAML 净效果就是原串） |
 * | 7 | `trimQuotesAndBackslashes`（`:324`） | 同（正则逐字符照搬） |
 *
 * ## 唯一的语义分歧 = 第 5 级（方案 D10，必须知情）
 * MVU 能把 `sqrt(16)` 算成 `4`。本端不算 ⇒ **拒绝并给出可读原因**，而不是顺着级联掉成字符串
 * `"sqrt(16)"`（那会让数值位静默变字符串、后续增量全建在错的底上）。判据刻意收窄成
 * 「**看起来就是一次函数调用**」（见 [looksLikeCallExpression]）：含非 ASCII 的
 * `攻击力(临时)` 之类照样按字符串处理，不会被误拒。
 */
internal object ValueEvaluator {

    sealed interface Result {
        /** 求值成功；[value] 已是可直接写进变量文档的 JSON 值。 */
        data class Ok(val value: JsonElement) : Result

        /** 命中「本端不支持」的表达式（目前只有 mathjs 那一类）；调用方须落 `ParseError` + 本原因。 */
        data class Unsupported(val reason: String) : Result
    }

    /** MVU `trimQuotesAndBackslashes`（`:164`）逐字符照搬。 */
    private val STRIP_QUOTES_AND_BACKSLASHES = Regex("""^[\\"'` ]*(.*?)[\\"'` ]*$""")

    /** 函数调用形状：`sqrt(` / `Math.floor(` / `number(`。 */
    private val CALL_SHAPE = Regex("""^[A-Za-z_$][\w.$]*\s*\(""")

    /** 「全是数学字母表」—— 含任何非 ASCII（中文键/中文文本）即不成立，故不会被 [looksLikeCallExpression] 误伤。 */
    private val MATHISH_ALPHABET = Regex("""^[A-Za-z0-9_ .+\-*/%^(),'"\[\]]+$""")

    /** JSON 数字文法（`JSON.parse` 接受的那一种）：`-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?`。 */
    private val NUMBER_LITERAL = Regex("""^-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?$""")

    fun evaluate(raw: String): Result {
        val trimmed = raw.trim()

        when (trimmed) {
            "true" -> return Result.Ok(JsonPrimitive(true))
            "false" -> return Result.Ok(JsonPrimitive(false))
            "null", "undefined" -> return Result.Ok(JsonNull)
        }

        strictJson(trimmed)?.let { return Result.Ok(it) }

        val bracketed = (trimmed.startsWith("{") && trimmed.endsWith("}")) ||
            (trimmed.startsWith("[") && trimmed.endsWith("]"))
        if (bracketed) {
            LenientJson.parseOrNull(trimmed)?.let { return Result.Ok(it) }
        }

        if (trimmed.length >= 2 && trimmed.startsWith("'") && trimmed.endsWith("'")) {
            return Result.Ok(JsonPrimitive(trimmed.substring(1, trimmed.length - 1).replace("''", "'")))
        }

        if (isArithmeticCandidate(trimmed)) {
            Arithmetic.evaluateOrNull(trimmed)?.let { return Result.Ok(jsonNumber(it)) }
        }

        if (looksLikeCallExpression(trimmed)) {
            return Result.Unsupported("疑似数学表达式，本端不支持 mathjs 函数求值：$trimmed")
        }

        return Result.Ok(JsonPrimitive(stripQuotesAndBackslashes(raw)))
    }

    /**
     * 严格 JSON（对齐 JS `JSON.parse`）。
     *
     * ⚠ **必须先自证「这看起来是个 JSON 值」，不能只靠 `parseToJsonElement` 抛异常**：
     * kotlinx 的 `parseToJsonElement` 在**根位置**会把裸 token 当字符串收下 ——
     * `Json.parseToJsonElement("'7'")` 返回 `JsonPrimitive(content="'7'", isString=false)`、
     * `Json.parseToJsonElement("sqrt(16)")` 同样成功。而 JS 的 `JSON.parse` 对两者都**抛错**。
     * 若照抄 kotlinx 的宽容，本级的返回值会让后面每一级都变成死代码：单引号分支收不到 `'7'`、
     * 四则分支收不到 `2 + 3`、mathjs 拒绝分支收不到 `sqrt(16)` —— 结果是**数值位静默变字符串**
     * （`{"hp":"sqrt(16)"}`），正是 D10 要防的那种失败。所以这里用「字面量形状」先筛一道。
     */
    private fun strictJson(text: String): JsonElement? {
        val shaped = text.startsWith("{") || text.startsWith("[") || text.startsWith("\"") ||
            NUMBER_LITERAL.matches(text)
        if (!shaped) return null
        return runCatching { Json.parseToJsonElement(text) }.getOrNull()
    }

    private fun isArithmeticCandidate(text: String): Boolean =
        text.isNotEmpty() &&
            text.all { it.isDigit() || it == '.' || it in "+-*/%^() \t" } &&
            text.any { it.isDigit() } &&
            text.any { it in "+-*/%^" }

    private fun looksLikeCallExpression(text: String): Boolean =
        text.contains('(') && text.contains(')') &&
            MATHISH_ALPHABET.matches(text) &&
            CALL_SHAPE.containsMatchIn(text)

    /**
     * 收敛成 JSON 数字：整数值给 `Long`（`toString` 才与 JS 的 `10` 而不是 `10.0` 一致，逐字节对拍要求）。
     * 上限取 `2^53`（JS 安全整数界），超出保持 `Double`。
     *
     * 执行层写数值增量（`_.add`）时**复用这一处**，别各自造轮子 —— 两处口径一旦漂移，
     * `_.set('hp', 5)` 和 `_.add('hp', 5)` 会写出 `5` 与 `5.0` 两种字面量。
     */
    fun jsonNumber(value: Double): JsonElement {
        val isIntegral = value.isFinite() && value % 1.0 == 0.0
        return if (isIntegral && value >= -MAX_SAFE_INTEGER && value <= MAX_SAFE_INTEGER) {
            JsonPrimitive(value.toLong())
        } else {
            JsonPrimitive(value)
        }
    }

    private const val MAX_SAFE_INTEGER = 9.007199254740991E15

    /**
     * MVU `trimQuotesAndBackslashes`（`:164`）逐字符照搬。
     * **公开**：`pathFixPass` 对路径先做这一步再做 [PathFix]（`update_variables.ts:824-831`），
     * 执行层要用同一个函数，不能各写一份。
     */
    fun stripQuotesAndBackslashes(value: String): String =
        STRIP_QUOTES_AND_BACKSLASHES.find(value)?.groupValues?.get(1) ?: value
}