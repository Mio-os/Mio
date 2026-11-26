// [Mio vendored] JetBrains/markdown @ c9d0b18441b9 (Maven 0.7.18)，Apache 2.0（见 core/renderengine/LICENSE、NOTICE）。
// KMP expect/actual 机械合并：上游 commonMain/CommonDefs.kt（expect 声明）+ jvmMain/CommonDefsImplJvm.kt（JVM actual 实现）
// 并为单文件，JVM 语义与上游逐行一致，仅去除 expect/actual 关键字。
// ⚠ 将来对上游 rebase 时本文件需按上游两份源文件重做合并，不能直接覆盖。
package org.intellij.markdown.html

import java.net.URLEncoder

typealias URI = java.net.URI

fun URI.resolveToStringSafe(str: String): String {
    return try {
        resolve(str).toString()
    }
    catch (e: Throwable) {
        str
    }
}

class BitSet(size: Int) : java.util.BitSet(size) {
    val size: Int = size()
}

inline fun BitSet.clear(index: Int) =
    set(index, false)

private const val PUNCTUATION_MASK: Int = (1 shl Character.DASH_PUNCTUATION.toInt()) or
        (1 shl Character.START_PUNCTUATION.toInt())     or
        (1 shl Character.END_PUNCTUATION.toInt())       or
        (1 shl Character.CONNECTOR_PUNCTUATION.toInt()) or
        (1 shl Character.OTHER_PUNCTUATION.toInt())     or
        (1 shl Character.INITIAL_QUOTE_PUNCTUATION.toInt()) or
        (1 shl Character.FINAL_QUOTE_PUNCTUATION.toInt()) or
        (1 shl Character.MATH_SYMBOL.toInt())

fun isWhitespace(char: Char): Boolean {
    return char == 0.toChar() || Character.isSpaceChar(char) || char.isWhitespace()
}

fun isPunctuation(char: Char): Boolean {
    return isAsciiPunctuationFix(char) || (PUNCTUATION_MASK shr Character.getType(char)) and 1 != 0
}

private fun isAsciiPunctuationFix(char: Char): Boolean {
    // the ones which are not covered by a more general check
    return "$^`".contains(char)
}

fun urlEncode(str: String): String {
    return URLEncoder.encode(str, "UTF-8")
}
