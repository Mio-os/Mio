package com.mine.minechat.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** [EditPatcher] 6 例：唯一替换 / 三路可读拒绝 / replace_all / 不重叠计数。 */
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
}
