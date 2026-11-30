package com.mine.mio.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// EditPatcher 测试：唯一替换、三路可读拒绝、replace_all、不重叠计数。
class EditPatcherTest {

    @Test
    fun `唯一匹配替换成功`() {
        val result = EditPatcher.apply("hello world", "world", "kotlin", replaceAll = false)
        assertEquals("hello kotlin", result)
    }

    @Test
    fun `old_text 为空拒绝并指引 write_file`() {
        val error = assertThrows(WorkEnvFileException::class.java) {
            EditPatcher.apply("abc", "", "x", replaceAll = false)
        }
        assertTrue(error.message!!.contains("write_file"))
    }

    @Test
    fun `零匹配拒绝并提示逐字一致`() {
        val error = assertThrows(WorkEnvFileException::class.java) {
            EditPatcher.apply("abc", "xyz", "q", replaceAll = false)
        }
        assertTrue(error.message!!.contains("没有匹配"))
    }

    @Test
    fun `多匹配未开 replaceAll 拒绝并报数`() {
        val error = assertThrows(WorkEnvFileException::class.java) {
            EditPatcher.apply("a-a-a", "a", "b", replaceAll = false)
        }
        assertTrue(error.message!!.contains("3"))
    }

    @Test
    fun `replaceAll 全部替换（含多匹配与唯一匹配）`() {
        assertEquals("b-b-b", EditPatcher.apply("a-a-a", "a", "b", replaceAll = true))
        assertEquals("x-y", EditPatcher.apply("x-y", "y", "y", replaceAll = true))
    }

    @Test
    fun `计数不重叠（aa 在 aaa 里只算一次）`() {
        assertEquals(1, EditPatcher.countMatches("aaa", "aa"))
        assertEquals(3, EditPatcher.countMatches("ababab", "ab"))
        assertEquals(0, EditPatcher.countMatches("abc", ""))
    }

    @Test
    fun `CRLF 容错匹配并保留原文件换行风格`() {
        val src = "line1\r\nval a = 1\r\nline3\r\n"
        val res = EditPatcher.applyDetailed(src, "val a = 1\nline3", "val a = 2\nline3", replaceAll = false)
        assertEquals(EditPatcher.MatchKind.CRLF_NORMALIZED, res.matchKind)
        assertEquals("line1\r\nval a = 2\r\nline3\r\n", res.newText)
        assertEquals(2, res.firstChangedLine)
        assertTrue(res.diffPreview.contains("@@ L2 @@"))
        assertTrue(res.diffPreview.contains("- val a = 1"))
        assertTrue(res.diffPreview.contains("+ val a = 2"))
    }

    @Test
    fun `行尾空白容错匹配且多处命中仍严格拒绝`() {
        val src = "fun foo() {  \n    val x = 1\t\n}\n"
        val res = EditPatcher.applyDetailed(
            text = src,
            oldText = "fun foo() {\n    val x = 1",
            newText = "fun foo() {\n    val x = 2",
            replaceAll = false,
        )
        assertEquals(EditPatcher.MatchKind.TRAILING_WHITESPACE, res.matchKind)
        assertEquals("fun foo() {\n    val x = 2\n}\n", res.newText)
        assertEquals(1, res.replacements)
        assertEquals(1, res.firstChangedLine)

        val dup = "alpha  \nbeta\nalpha\t\n"
        val err = assertThrows(WorkEnvFileException::class.java) {
            EditPatcher.applyDetailed(dup, "alpha", "gamma", replaceAll = false)
        }
        assertTrue(err.message!!.contains("2"))
    }

    @Test
    fun `行尾空白容错支持带尾随换行的整行删除与 replaceAll`() {
        val src = "keep\ndrop  \nkeep\ndrop\t\nend\n"
        val res = EditPatcher.applyDetailed(src, "drop\n", "", replaceAll = true)
        assertEquals(EditPatcher.MatchKind.TRAILING_WHITESPACE, res.matchKind)
        assertEquals(2, res.replacements)
        assertEquals("keep\nkeep\nend\n", res.newText)
    }
}
