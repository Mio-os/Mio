package com.mine.mio.core.editor.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 可见块着色器：核心不变量是「每个样式区间都不跨换行」。
// 跨越 '\n' 的 addStyle 会着色不均或整段丢失（SyntaxMP 文档明确记录），所以这条必须钉死。
class VisibleBlockHighlighterTest {

    @Test
    fun `纯文本语言不着色`() {
        assertTrue(!VisibleBlockHighlighter.supports(null), "null 语言 = 纯文本")
        assertTrue(!VisibleBlockHighlighter.supports(""), "空语言 = 纯文本")
        assertTrue(!VisibleBlockHighlighter.supports("markdown-not-registered"), "未收录语言 = 纯文本")
    }

    @Test
    fun `已收录语言可着色`() {
        assertTrue(VisibleBlockHighlighter.supports("json"))
        assertTrue(VisibleBlockHighlighter.supports("kotlin"))
        assertTrue(VisibleBlockHighlighter.supports("python"))
        assertTrue(VisibleBlockHighlighter.supports("javascript"))
        assertTrue(VisibleBlockHighlighter.supports("xml"))
    }

    // 关键不变量：区间不得跨行（区间内不能含 '\n'）
    private fun assertNoSpanCrossesNewline(text: String, spans: List<VisibleBlockHighlighter.Span>) {
        spans.forEach { span ->
            val slice = text.substring(span.start.coerceIn(0, text.length), span.end.coerceIn(0, text.length))
            assertTrue(!slice.contains('\n'), "样式区间跨越了换行：[${span.start},${span.end}) = ${slice.take(30)}")
        }
    }

    @Test
    fun `多行代码的样式区间不跨行`() {
        val code = "{\n  \"name\": \"Mio\",\n  \"version\": 1\n}"
        val spans = VisibleBlockHighlighter.spans(code, "json", jsonColors())
        assertTrue(spans.isNotEmpty(), "JSON 应当产出样式区间")
        assertNoSpanCrossesNewline(code, spans)
    }

    @Test
    fun `区间落在文本范围内且有序`() {
        val code = "fun main() {\n    println(\"hi\")\n}"
        val spans = VisibleBlockHighlighter.spans(code, "kotlin", jsonColors())
        assertTrue(spans.isNotEmpty())
        spans.forEach {
            assertTrue(it.start >= 0 && it.end <= code.length, "区间越界 [$it]")
            assertTrue(it.end > it.start, "空区间不应产出")
        }
        assertNoSpanCrossesNewline(code, spans)
    }

    @Test
    fun `空文本不产出区间`() {
        assertTrue(VisibleBlockHighlighter.spans("", "json", jsonColors()).isEmpty())
    }

    @Test
    fun `未收录语言退化为空区间`() {
        assertTrue(VisibleBlockHighlighter.spans("hello world", "unknown-lang", jsonColors()).isEmpty())
    }

    @Test
    fun `annotate 不改变文本内容`() {
        val code = "{\n  \"a\": 1\n}"
        val spans = VisibleBlockHighlighter.spans(code, "json", jsonColors())
        val annotated = VisibleBlockHighlighter.annotate(code, spans)
        assertEquals(code, annotated.text, "着色只改外观，绝不能改文本")
    }

    private fun jsonColors() = com.mine.mio.core.color.lightCodeHighlightColors(androidx.compose.ui.graphics.Color.Black)
}
