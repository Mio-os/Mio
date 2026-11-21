package com.mine.minechat.core.domain.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 会话检索纯函数面单测（#72 M3）：LIKE 通配转义 + 命中片段窗口。
class SessionQueryTest {

    @Test
    fun `LIKE 通配符转字面量`() {
        assertEquals("abc", escapeLikePattern("abc"), "普通文本原样")
        assertEquals("50\\%", escapeLikePattern("50%"), "% 转义")
        assertEquals("a\\_b", escapeLikePattern("a_b"), "_ 转义")
        assertEquals("a\\\\b", escapeLikePattern("a\\b"), "\\ 转义")
        assertEquals("\\%\\_\\\\", escapeLikePattern("%_\\"), "混合转义")
    }

    @Test
    fun `片段围绕首次命中取窗口`() {
        val text = "前奏".repeat(30) + "目标在这里" + "尾声".repeat(30)
        val snippet = buildSnippet(text, "目标", window = 10)
        assertTrue("目标在这里" in snippet, "命中词在片段内")
        assertTrue(snippet.startsWith("…"), "前截断加省略头")
        assertTrue(snippet.endsWith("…"), "后截断加省略尾")
        assertFalse("\n" in snippet, "换行压平")
    }

    @Test
    fun `短文与未命中`() {
        assertEquals("短文本", buildSnippet("短文本", "短文本"))
        assertEquals("短文本", buildSnippet("短文本", "不存在"), "未命中取开头窗口")
        val multi = "第一行\n第二行目标\n第三行"
        assertTrue("第一行 第二行" in buildSnippet(multi, "目标", window = 10), "换行压成空格")
    }
}
