package com.mine.minechat.core.tools.local.webgrab

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * [WebGrabFilter] 契约测试（工具第 3/4 参语义 + Markdown 排版修正）：
 * 全部为纯 Kotlin，零 Android 依赖——参数拼错必须在**发起抓取之前**就报可读错误。
 */
class WebGrabFilterTest {

    // ════════════════════════════════════════════
    //  第 3 参：截取
    // ════════════════════════════════════════════

    @Test
    fun `省略或空白 = 全文不截取`() {
        assertNull(WebGrabFilter.parseSlice(null))
        assertNull(WebGrabFilter.parseSlice(""))
        assertNull(WebGrabFilter.parseSlice("   "))
        assertEquals("abcdef", WebGrabFilter.slice("abcdef", null).first)
        assertFalse(WebGrabFilter.slice("abcdef", null).second)
    }

    @Test
    fun `纯数字 = 从头取 N 个`() {
        val slice = WebGrabFilter.parseSlice("3")
        assertEquals(WebGrabFilter.Slice(0, 3), slice)
        val (text, sliced) = WebGrabFilter.slice("abcdef", slice)
        assertEquals("abc", text)
        assertTrue(sliced)
    }

    @Test
    fun `区间 = start 到 end`() {
        val slice = WebGrabFilter.parseSlice("2-4")
        assertEquals(WebGrabFilter.Slice(2, 4), slice)
        assertEquals("cd", WebGrabFilter.slice("abcdef", slice).first)
    }

    @Test
    fun `开区间 = start 到末尾`() {
        val slice = WebGrabFilter.parseSlice("4-")
        assertEquals(WebGrabFilter.Slice(4, null), slice)
        assertEquals("ef", WebGrabFilter.slice("abcdef", slice).first)
    }

    @Test
    fun `越界自动夹紧且不抛`() {
        // 起点超长 = 空串
        val (empty, sliced) = WebGrabFilter.slice("abc", WebGrabFilter.parseSlice("5-"))
        assertEquals("", empty)
        assertTrue(sliced)
        // 终点超长 = 夹到末尾（"N" 语义是「取前 N 个」，所以 100 取到 abc 全部）
        assertEquals("abc", WebGrabFilter.slice("abc", WebGrabFilter.parseSlice("100")).first)
        assertEquals("abc", WebGrabFilter.slice("abc", WebGrabFilter.parseSlice("0-100")).first)
    }

    @Test
    fun `非法格式与区间颠倒要报可读错误`() {
        assertThrows<IllegalArgumentException> { WebGrabFilter.parseSlice("abc") }
        assertThrows<IllegalArgumentException> { WebGrabFilter.parseSlice("9-3") }
        assertThrows<IllegalArgumentException> { WebGrabFilter.parseSlice("2000x") }
    }

    // ════════════════════════════════════════════
    //  第 4 参：脚本
    // ════════════════════════════════════════════

    @Test
    fun `省略脚本 = 原样返回`() {
        assertEquals("abc", WebGrabFilter.applyScript("abc", null))
        assertEquals("abc", WebGrabFilter.applyScript("abc", "  "))
    }

    @Test
    fun `行区间按 1 起计闭区间`() {
        val src = "l1\nl2\nl3\nl4"
        assertEquals("l2\nl3", WebGrabFilter.applyScript(src, "line:2-3"))
        assertEquals("l3", WebGrabFilter.applyScript(src, "line:3"))
        assertEquals("l2\nl3\nl4", WebGrabFilter.applyScript(src, "lines:2-99"))
        assertEquals("", WebGrabFilter.applyScript(src, "line:99"))
    }

    @Test
    fun `正则取全部命中并拼接`() {
        val src = "<h2>甲</h2><p>x</p><h2>乙</h2>"
        assertEquals("甲\n乙", WebGrabFilter.applyScript(src, "<h2>(.*?)</h2>"))
    }

    @Test
    fun `正则三种写法等价`() {
        val src = "key=秘钥;"
        val expected = "秘钥"
        assertEquals(expected, WebGrabFilter.applyScript(src, "key=([^;]+);"))
        assertEquals(expected, WebGrabFilter.applyScript(src, "/key=([^;]+);/"))
        assertEquals(expected, WebGrabFilter.applyScript(src, "regex:key=([^;]+);"))
    }

    @Test
    fun `无捕获组时取整段匹配`() {
        assertEquals("ab\nab", WebGrabFilter.applyScript("xxabyyab", "ab"))
    }

    @Test
    fun `正则跨行匹配`() {
        assertEquals("<a>\nx\n</a>", WebGrabFilter.applyScript("<a>\nx\n</a>", "<a>.*?</a>"))
    }

    @Test
    fun `坏正则与坏行号报可读错误`() {
        assertThrows<IllegalArgumentException> { WebGrabFilter.applyScript("abc", "/[unclosed/") }
        assertThrows<IllegalArgumentException> { WebGrabFilter.applyScript("abc", "line:") }
        assertThrows<IllegalArgumentException> { WebGrabFilter.applyScript("abc", "line:5-1") }
    }

    @Test
    fun `先截取后脚本 —— 参数语义顺序`() {
        val src = "l1\nl2\nl3"
        val (sliced, _) = WebGrabFilter.slice(src, WebGrabFilter.parseSlice("7"))
        // 截到 "l1\nl2\nl"：只剩两整行 + 半行，line:2 应拿到 "l2"
        assertEquals("l2", WebGrabFilter.applyScript(sliced, "line:2"))
    }

    // ════════════════════════════════════════════
    //  Markdown 排版修正
    // ════════════════════════════════════════════

    @Test
    fun `折叠连续空行并去行尾空白`() {
        assertEquals("a\n\nb", WebGrabFilter.tidyMarkdown("a   \n\n\n\nb\n"))
    }

    @Test
    fun `全角空格与不换行空格也要去掉`() {
        assertEquals("中文", WebGrabFilter.tidyMarkdown("\u3000中文\u3000\n"))
        assertEquals("x", WebGrabFilter.tidyMarkdown("\u00A0x\u00A0"))
    }

    @Test
    fun `围栏代码块内部逐字保留`() {
        val src = "```kt\n  indented   \n\n\n\nend\n```"
        val out = WebGrabFilter.tidyMarkdown(src)
        assertTrue(out.contains("  indented   "))
        assertTrue(out.contains("\n\n\n\nend"))
    }

    @Test
    fun `列表与引用的行首缩进保留`() {
        val out = WebGrabFilter.tidyMarkdown("  - 子项\n  1. 有序\n  > 引用\n普通段落  缩进")
        assertTrue(out.startsWith("  - 子项"))
        assertTrue(out.contains("\n  1. 有序"))
        assertTrue(out.contains("\n  > 引用"))
        // 普通段落不是列表语义，行首缩进去掉
        assertTrue(out.contains("\n普通段落  缩进"))
    }
}
