package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * JS 弱类型强转单点（方案 §10.5①/R-13）边缘单测：样例值出自 ECMAScript 规格
 * （StringToNumber / Number::toString / truthiness / ===），数值→字符串样例即
 * MacroCoercion KDoc 的核verified 清单（1e21→"1e+21" 等）。NBSP/BOM 以 toChar 构造
 * （源码不落 \uXXXX 字面量）。
 */
class MacroCoercionTest {

    private val nbsp = 160.toChar() // JS WhiteSpace：NBSP
    private val bom = 0xFEFF.toChar() // JS WhiteSpace：BOM/ZWNBSP

    @Test
    fun jsToNumberDecimalAndWhitespace() {
        assertEquals(5.0, MacroCoercion.jsToNumber("5"))
        assertEquals(5.0, MacroCoercion.jsToNumber("  5  "))
        assertEquals(5.0, MacroCoercion.jsToNumber("${nbsp}5${bom}")) // JS Number() 允许 NBSP/BOM 空白
        assertEquals(5.5, MacroCoercion.jsToNumber("5.5"))
        assertEquals(0.5, MacroCoercion.jsToNumber(".5"))
        assertEquals(5.0, MacroCoercion.jsToNumber("5."))
        assertEquals(1000.0, MacroCoercion.jsToNumber("1e3"))
        assertEquals(-7.0, MacroCoercion.jsToNumber("-7"))
        assertEquals(7.0, MacroCoercion.jsToNumber("+7"))
        assertEquals(0.0, MacroCoercion.jsToNumber("")) // 空串 → 0（非 NaN）
        assertEquals(0.0, MacroCoercion.jsToNumber("   "))
    }

    @Test
    fun jsToNumberRadixAndInfinity() {
        assertEquals(26.0, MacroCoercion.jsToNumber("0x1A"))
        assertEquals(5.0, MacroCoercion.jsToNumber("0b101"))
        assertEquals(15.0, MacroCoercion.jsToNumber("0o17"))
        assertTrue(MacroCoercion.jsToNumber("0x").isNaN())
        assertTrue(MacroCoercion.jsToNumber("0xZ").isNaN())
        assertEquals(Double.POSITIVE_INFINITY, MacroCoercion.jsToNumber("Infinity"))
        assertEquals(Double.NEGATIVE_INFINITY, MacroCoercion.jsToNumber("-Infinity"))
        assertEquals(Double.POSITIVE_INFINITY, MacroCoercion.jsToNumber("+Infinity"))
        assertTrue(MacroCoercion.jsToNumber("infinity").isNaN()) // 仅精确 "Infinity"（大小写敏感）
    }

    @Test
    fun jsToNumberRejectsKotlinLenientForms() {
        assertTrue(MacroCoercion.jsToNumber("abc").isNaN())
        assertTrue(MacroCoercion.jsToNumber("1d").isNaN()) // Kotlin toDouble 收 "1d"，JS 拒
        assertTrue(MacroCoercion.jsToNumber("1f").isNaN())
        assertTrue(MacroCoercion.jsToNumber("0x1p3").isNaN()) // 十六进制浮点：JS 拒
        assertTrue(MacroCoercion.jsToNumber("1e").isNaN())
        assertTrue(MacroCoercion.jsToNumber("1_000").isNaN())
        assertTrue(MacroCoercion.jsToNumber("1 2").isNaN()) // 内部空格
    }

    @Test
    fun jsToNumberOfCoercesValueDomain() {
        assertEquals(0.0, MacroCoercion.jsToNumberOf(null))
        assertEquals(1.0, MacroCoercion.jsToNumberOf(true))
        assertEquals(0.0, MacroCoercion.jsToNumberOf(false))
        assertEquals(3.5, MacroCoercion.jsToNumberOf(3.5))
        assertEquals(7.0, MacroCoercion.jsToNumberOf("7"))
        assertTrue(MacroCoercion.jsToNumberOf("abc").isNaN())
    }

    @Test
    fun jsToStringFollowsEcmascriptNumberToString() {
        // KDoc 核verified 清单
        assertEquals("5", MacroCoercion.jsToString(5.0))
        assertEquals("100", MacroCoercion.jsToString(100.0))
        assertEquals("12340000", MacroCoercion.jsToString(1.234e7))
        assertEquals("0.001", MacroCoercion.jsToString(0.001))
        assertEquals("0.000001", MacroCoercion.jsToString(1e-6))
        assertEquals("1e-7", MacroCoercion.jsToString(1e-7))
        assertEquals("1e+21", MacroCoercion.jsToString(1e21))
        assertEquals("4.9e-324", MacroCoercion.jsToString(4.9e-324))
        // 补充边缘
        assertEquals("0", MacroCoercion.jsToString(0.0))
        assertEquals("0", MacroCoercion.jsToString(-0.0)) // JS：-0 → "0"
        assertEquals("NaN", MacroCoercion.jsToString(Double.NaN))
        assertEquals("Infinity", MacroCoercion.jsToString(Double.POSITIVE_INFINITY))
        assertEquals("-Infinity", MacroCoercion.jsToString(Double.NEGATIVE_INFINITY))
        assertEquals("-3.25", MacroCoercion.jsToString(-3.25))
        assertEquals("100000000000000000000", MacroCoercion.jsToString(1e20)) // n=21 边界内
        assertEquals("9007199254740992", MacroCoercion.jsToString(9007199254740992.0)) // 2^53
    }

    @Test
    fun jsTruthyFollowsJsSemantics() {
        assertFalse(MacroCoercion.jsTruthy(null))
        assertFalse(MacroCoercion.jsTruthy(""))
        assertFalse(MacroCoercion.jsTruthy(0.0))
        assertFalse(MacroCoercion.jsTruthy(-0.0))
        assertFalse(MacroCoercion.jsTruthy(Double.NaN))
        assertFalse(MacroCoercion.jsTruthy(false))
        assertTrue(MacroCoercion.jsTruthy("0")) // 非空字符串恒真（含 "0"/"false"）
        assertTrue(MacroCoercion.jsTruthy(-1.0))
        assertTrue(MacroCoercion.jsTruthy(true))
        assertTrue(MacroCoercion.jsTruthy(emptyList<Any>())) // 对象恒真
    }

    @Test
    fun jsStrictEqualsSameTypeOnly() {
        assertTrue(MacroCoercion.jsStrictEquals(1.0, 1.0))
        assertTrue(MacroCoercion.jsStrictEquals(0.0, -0.0)) // JS：0 === -0
        assertFalse(MacroCoercion.jsStrictEquals(Double.NaN, Double.NaN)) // NaN !== NaN
        assertTrue(MacroCoercion.jsStrictEquals("a", "a"))
        assertTrue(MacroCoercion.jsStrictEquals(true, true))
        assertTrue(MacroCoercion.jsStrictEquals(null, null))
        assertFalse(MacroCoercion.jsStrictEquals(1.0, "1")) // 异型恒 false
        assertFalse(MacroCoercion.jsStrictEquals(null, ""))
        assertFalse(MacroCoercion.jsStrictEquals(true, 1.0))
    }

    @Test
    fun booleanStringSets() {
        assertTrue(MacroCoercion.isTrueBoolean("on"))
        assertTrue(MacroCoercion.isTrueBoolean(" TRUE ")) // trim + lowercase
        assertTrue(MacroCoercion.isTrueBoolean("1"))
        assertFalse(MacroCoercion.isTrueBoolean("yes"))
        assertTrue(MacroCoercion.isFalseBoolean("off"))
        assertTrue(MacroCoercion.isFalseBoolean("False"))
        assertTrue(MacroCoercion.isFalseBoolean("0"))
        assertFalse(MacroCoercion.isFalseBoolean("no"))
    }

    @Test
    fun jsTrimCoversNbspAndBom() {
        assertEquals("x", MacroCoercion.jsTrim("$nbsp${bom}x$nbsp"))
        assertEquals("x", MacroCoercion.jsTrim("\nx\t "))
        assertEquals("x$bom", MacroCoercion.jsTrimStart("$nbsp x$bom")) // 只去前导
        assertEquals("x", MacroCoercion.jsTrim("x")) // 无空白原样
    }

    @Test
    fun jsStringOfTemplateInterpolation() {
        assertEquals("null", MacroCoercion.jsStringOf(null)) // JS 模板插值 null → "null"（非 ""）
        assertEquals("5", MacroCoercion.jsStringOf(5.0))
        assertEquals("true", MacroCoercion.jsStringOf(true))
        assertEquals("s", MacroCoercion.jsStringOf("s"))
        assertEquals("a,1", MacroCoercion.jsStringOf(listOf("a", 1.0))) // Array.prototype.toString
        assertEquals("", MacroCoercion.jsStringOf(emptyList<Any>()))
    }

    @Test
    fun jsonStringifyCompact() {
        assertEquals("null", MacroCoercion.jsonStringify(null))
        assertEquals("\"a\\\"b\"", MacroCoercion.jsonStringify("a\"b")) // 引号转义同 JSON.stringify
        assertEquals("5", MacroCoercion.jsonStringify(5.0))
        assertEquals("true", MacroCoercion.jsonStringify(true))
        assertEquals("[\"a\",1,true,null]", MacroCoercion.jsonStringify(listOf("a", 1.0, true, null)))
        assertEquals("{\"k\":[1]}", MacroCoercion.jsonStringify(mapOf("k" to listOf(1.0))))
        assertEquals("[]", MacroCoercion.jsonStringify(emptyList<Any>()))
        assertEquals("{}", MacroCoercion.jsonStringify(emptyMap<String, Any>()))
    }

    @Test
    fun identifierPatternMatchesSt() {
        assertTrue(MacroCoercion.IDENTIFIER_REGEX.matches("a"))
        assertTrue(MacroCoercion.IDENTIFIER_REGEX.matches("Z9_-x"))
        assertFalse(MacroCoercion.IDENTIFIER_REGEX.matches("_x")) // 必须字母开头
        assertFalse(MacroCoercion.IDENTIFIER_REGEX.matches("a b"))
        assertFalse(MacroCoercion.IDENTIFIER_REGEX.matches(""))
    }
}
