package com.mine.minechat.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** [GlobMatcher] 6 例：两种匹配口径 / 星号语义 / 花括号与空模式的可读拒绝 / 字面转义。 */
class GlobMatcherTest {

    @Test
    fun `无斜杠模式匹配 basename 任意深度`() {
        val regex = GlobMatcher.toRegex("*.kt")
        assertTrue(GlobMatcher.matchesBasename("*.kt"))
        assertTrue(regex.matches(GlobMatcher.targetFor("*.kt", "a/b/c/Tool.kt")))
        assertFalse(regex.matches(GlobMatcher.targetFor("*.kt", "a/b/c/Tool.java")))
    }

    @Test
    fun `含斜杠模式匹配完整相对路径`() {
        val regex = GlobMatcher.toRegex("src/**")
        assertFalse(GlobMatcher.matchesBasename("src/**"))
        assertTrue(regex.matches(GlobMatcher.targetFor("src/**", "src/a/b.txt")))
        assertFalse(regex.matches(GlobMatcher.targetFor("src/**", "lib/a/b.txt")))
    }

    @Test
    fun `双星杠可匹配零层（src 直下也中）`() {
        val regex = GlobMatcher.toRegex("src/**/x.txt")
        assertTrue(regex.matches("src/x.txt"))
        assertTrue(regex.matches("src/deep/deeper/x.txt"))
        assertFalse(regex.matches("src/deep/y.txt"))
    }

    @Test
    fun `单星不跨段、问号恰一字符`() {
        val star = GlobMatcher.toRegex("a/*")
        assertTrue(star.matches("a/b"))
        assertFalse(star.matches("a/b/c"))
        val question = GlobMatcher.toRegex("?.txt")
        assertTrue(question.matches("x.txt"))
        assertFalse(question.matches("xy.txt"))
    }

    @Test
    fun `花括号展开可读拒绝`() {
        val error = assertThrows(WorkEnvFileException::class.java) { GlobMatcher.toRegex("*.{kt,java}") }
        assertTrue(error.message!!.contains("花括号"))
    }

    @Test
    fun `空模式可读拒绝、正则元字符按字面转义`() {
        assertThrows(WorkEnvFileException::class.java) { GlobMatcher.toRegex("  ") }
        // "a+b.txt" 里的 + 与 . 都必须是字面量，不得泄漏正则语义
        val regex = GlobMatcher.toRegex("a+b.txt")
        assertTrue(regex.matches("a+b.txt"))
        assertFalse(regex.matches("a+bXtxt"))
        assertFalse(regex.matches("aa+b.txt"))
    }
}
