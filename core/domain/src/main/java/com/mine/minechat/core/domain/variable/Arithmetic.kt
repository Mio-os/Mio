package com.mine.minechat.core.domain.variable

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round

/**
 * 四则运算求值器（[ValueEvaluator] 第 4 级的全部算术能力）。
 *
 * ## 为什么只做四则，以及为什么必须**拒绝**而不是退化
 * MVU 这一级用的是 **mathjs**（`update_variables.ts:269-297`），能算 `sqrt(16)`、`Math.floor(3.9)`、
 * `number(unit(180,"deg"),"rad")` 这类表达式。本端**不引 mathjs**（方案 D10）。
 * 关键风险不在「算不了」，而在「**算不了却假装算对了**」：若不拒绝，`sqrt(16)` 会顺着级联掉到
 * 「未加引号的字符串」分支，变量槽里就躺着一个字符串 `"sqrt(16)"` —— 数值位静默变字符串，
 * 后续所有增量都基于错的底。⇒ 拒绝并给出可读原因，是这一级唯一诚实的收尾（见 [ValueEvaluator]）。
 *
 * 支持的文法（递归下降，优先级由低到高）：`+ -` → `* / %` → 右结合 `^` → 一元 `+ -` → 数字 / 括号。
 * 结果是 mathjs 的近似：先按 **12 位有效数字**收敛（对齐 `parseFloat(result.toPrecision(12))`，
 * `update_variables.ts:296`），整数再收敛成 `Long`。
 */
internal object Arithmetic {

    /** 去掉首尾空白后**整串**必须是一个合法算式，否则 null（不接受部分匹配）。 */
    fun evaluateOrNull(text: String): Double? {
        val parser = Parser(text)
        val value = parser.parseExpression() ?: return null
        parser.skipSpaces()
        if (!parser.eof || !value.isFinite()) return null
        return converge(value)
    }

    /**
     * 12 位有效数字收敛（`toPrecision(12)` → `parseFloat` 的等价物）。
     * **公开**：MVU 的 `_.add` 数字支也走 `parseFloat((a+b).toPrecision(12))`（`update_variables.ts:1586-1587`），
     * 执行层直接复用，避免两处各写一份舍入而漂移。
     */
    fun converge(value: Double): Double {
        if (value == 0.0) return 0.0
        val magnitude = floor(log10(abs(value)))
        val factor = 10.0.pow(11 - magnitude)
        if (!factor.isFinite() || factor == 0.0) return value
        val scaled = value * factor
        if (!scaled.isFinite()) return value
        return round(scaled) / factor
    }

    private class Parser(private val src: String) {
        private var pos = 0

        val eof: Boolean get() = pos >= src.length

        fun skipSpaces() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        fun parseExpression(): Double? {
            var left = parseTerm() ?: return null
            while (true) {
                skipSpaces()
                val op = peek()
                if (op != '+' && op != '-') return left
                pos++
                val right = parseTerm() ?: return null
                left = if (op == '+') left + right else left - right
            }
        }

        private fun parseTerm(): Double? {
            var left = parsePower() ?: return null
            while (true) {
                skipSpaces()
                val op = peek()
                if (op != '*' && op != '/' && op != '%') return left
                pos++
                val right = parsePower() ?: return null
                left = when (op) {
                    '*' -> left * right
                    '/' -> if (right == 0.0) return null else left / right
                    else -> if (right == 0.0) return null else left % right
                }
            }
        }

        /** `^` 右结合：`2^3^2` = `2^(3^2)`。 */
        private fun parsePower(): Double? {
            val base = parseUnary() ?: return null
            skipSpaces()
            if (peek() != '^') return base
            pos++
            val exponent = parsePower() ?: return null
            return base.pow(exponent)
        }

        private fun parseUnary(): Double? {
            skipSpaces()
            return when (peek()) {
                '-' -> {
                    pos++
                    parseUnary()?.let { -it }
                }

                '+' -> {
                    pos++
                    parseUnary()
                }

                else -> parsePrimary()
            }
        }

        private fun parsePrimary(): Double? {
            skipSpaces()
            if (peek() == '(') {
                pos++
                val inner = parseExpression() ?: return null
                skipSpaces()
                if (peek() != ')') return null
                pos++
                return inner
            }
            val start = pos
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
            if (pos == start) return null
            return src.substring(start, pos).toDoubleOrNull()
        }

        private fun peek(): Char = if (eof) '\u0000' else src[pos]
    }
}