package com.mine.minechat.feature.chat.message.parts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 工具 diff 解析单测（工具 diff 预览，design/功能/工具diff预览/方案.md §3 口径直钉）：
 * 四工具形态 / 截断（行数·字符）/ 坏 JSON·缺参·白名单外回退 null / 徽章计数取截断前真值。
 */
class ToolDiffTest {

    @Test
    fun `edit 多行对照红前绿后`() {
        val diff = parseToolDiff(
            "workenv_edit_file",
            """{"path":"a.txt","old_text":"line one\nline two: beta","new_text":"line one\nline two: delta"}""",
        )
        assertNotNull(diff)
        assertEquals(
            listOf(
                DiffLine(DiffLineKind.REMOVED, "line one"),
                DiffLine(DiffLineKind.REMOVED, "line two: beta"),
                DiffLine(DiffLineKind.ADDED, "line one"),
                DiffLine(DiffLineKind.ADDED, "line two: delta"),
            ),
            diff!!.lines,
        )
        assertEquals(2, diff.addedTotal)
        assertEquals(2, diff.removedTotal)
        assertEquals(ToolDiff.Kind.EDIT, diff.kind)
        assertFalse(diff.truncated)
    }

    @Test
    fun `edit 空 new_text 纯删除`() {
        val diff = parseToolDiff(
            "workenv_edit_file",
            """{"path":"a.txt","old_text":"beta","new_text":""}""",
        )
        assertNotNull(diff)
        assertEquals(listOf(DiffLine(DiffLineKind.REMOVED, "beta")), diff!!.lines)
        assertEquals(0, diff.addedTotal, "纯删除：增 0（徽章零值省略）")
        assertEquals(1, diff.removedTotal)
    }

    @Test
    fun `write 全绿且带覆盖标注`() {
        val diff = parseToolDiff(
            "workenv_write_file",
            """{"path":"new.txt","content":"a\nb\nc"}""",
        )
        assertNotNull(diff)
        assertEquals(ToolDiff.Kind.WRITE, diff!!.kind, "write 拿不到旧内容：全绿 + 覆盖标注")
        assertEquals(0, diff.removedTotal)
        assertEquals(3, diff.addedTotal)
        assertTrue(diff.lines.all { it.kind == DiffLineKind.ADDED })
    }

    @Test
    fun `delete 单行红`() {
        val diff = parseToolDiff("workenv_delete_file", """{"path":"dir/sub"}""")
        assertNotNull(diff)
        assertEquals(listOf(DiffLine(DiffLineKind.REMOVED, "dir/sub")), diff!!.lines)
        assertEquals(ToolDiff.Kind.DELETE, diff.kind)
        assertEquals(1, diff.removedTotal)
        assertEquals(0, diff.addedTotal)
    }

    @Test
    fun `move 红一行绿一行`() {
        val diff = parseToolDiff(
            "workenv_move_file",
            """{"source":"a.txt","destination":"b.txt"}""",
        )
        assertNotNull(diff)
        assertEquals(
            listOf(
                DiffLine(DiffLineKind.REMOVED, "a.txt"),
                DiffLine(DiffLineKind.ADDED, "b.txt"),
            ),
            diff!!.lines,
        )
        assertEquals(ToolDiff.Kind.MOVE, diff.kind)
    }

    @Test
    fun `超 50 行截断但徽章计数取真值`() {
        // 120 行经 JSON 转义注入（真实 arguments 形态：串内换行 = \n 转义，非裸换行）
        val old = (1..120).joinToString("\\n") { "old$it" }
        val diff = parseToolDiff(
            "workenv_edit_file",
            """{"path":"a.txt","old_text":"$old","new_text":"new"}""",
        )
        assertNotNull(diff)
        assertTrue(diff!!.truncated)
        assertEquals(120, diff.removedTotal, "徽章 = 截断前真值（诚实计数）")
        assertEquals(50, diff.lines.count { it.kind == DiffLineKind.REMOVED }, "单侧截断阈值 = 方案钉的 50 行")
        assertEquals(1, diff.lines.count { it.kind == DiffLineKind.ADDED })
    }

    @Test
    fun `单行超 500 字截断加省略号`() {
        val long = "x".repeat(600)
        val diff = parseToolDiff(
            "workenv_edit_file",
            """{"path":"a.txt","old_text":"$long","new_text":"new"}""",
        )
        assertNotNull(diff)
        val removed = diff!!.lines.first { it.kind == DiffLineKind.REMOVED }
        assertEquals(500 + 1, removed.text.length, "方案钉的 500 字上限 + 省略号")
        assertTrue(removed.text.endsWith("…"))
    }

    @Test
    fun `CRLF 行尾归一`() {
        val diff = parseToolDiff(
            "workenv_edit_file",
            """{"path":"a.txt","old_text":"a\r\nb","new_text":"c"}""",
        )
        assertNotNull(diff)
        assertEquals(listOf("a", "b"), diff!!.lines.filter { it.kind == DiffLineKind.REMOVED }.map { it.text })
    }

    @Test
    fun `坏 JSON 与空参回退 null`() {
        assertNull(parseToolDiff("workenv_edit_file", ""))
        assertNull(parseToolDiff("workenv_edit_file", "{not json"))
    }

    @Test
    fun `白名单外工具与缺参回退 null`() {
        assertNull(parseToolDiff("search_knowledge", """{"query":"test"}"""))
        assertNull(parseToolDiff("web_search", """{"query":"test"}"""))
        assertNull(parseToolDiff("workenv_edit_file", """{"path":"a.txt"}"""), "缺 old_text/new_text")
        assertNull(parseToolDiff("workenv_move_file", """{"source":"a.txt"}"""), "缺 destination")
        assertNull(parseToolDiff("workenv_write_file", """{"path":"a.txt","content":{"x":1}}"""), "content 非字符串原语")
    }
}
