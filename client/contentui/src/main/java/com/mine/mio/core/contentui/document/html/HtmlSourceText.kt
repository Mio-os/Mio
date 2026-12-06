package com.mine.mio.core.contentui.document.html

import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.contentui.document.SpanRelation
import com.mine.mio.core.contentui.document.html.HtmlWhitespace
import org.jsoup.parser.Parser

internal data class HtmlTextRun(val text: String, val span: SourceSpan, val relation: SpanRelation = SpanRelation.IDENTITY)

internal fun sourceEnvelope(runs: List<HtmlTextRun>): SourceSpan {
    val real = runs.filter { !it.span.isEmpty }
    return if (real.isEmpty()) SourceSpan.EMPTY else SourceSpan(real.minOf { it.span.start }, real.maxOf { it.span.end })
}

internal fun sliceSourceRuns(runs: List<HtmlTextRun>, start: Int, end: Int): List<HtmlTextRun> {
    val reader = HtmlRunReader(runs)
    reader.takeUntil(start)
    return reader.takeUntil(end)
}

// 按显示顺序消费，实体/空白/公式较多时也不反复从首段扫描。
private class HtmlRunReader(private val runs: List<HtmlTextRun>) {
    private var index = 0
    private var offset = 0
    private var position = 0

    fun takeUntil(end: Int): List<HtmlTextRun> {
        val out = ArrayList<HtmlTextRun>()
        while (position < end && index < runs.size) {
            val run = runs[index]
            val count = minOf(end - position, run.text.length - offset)
            val sp = if (run.relation == SpanRelation.IDENTITY && run.span.length == run.text.length)
                SourceSpan(run.span.start + offset, run.span.start + offset + count) else run.span
            if (count > 0) out += run.copy(text = run.text.substring(offset, offset + count), span = sp)
            offset += count
            position += count
            if (offset == run.text.length) { index++; offset = 0 }
        }
        return out
    }
}

// 只转换当前 TextNode 的原始 HTML 范围；实体解码与折叠不会消费任何相邻节点。
internal fun decodeHtmlRuns(html: String, range: SourceSpan, map: HtmlSourceMap): List<HtmlTextRun> {
    val out = ArrayList<HtmlTextRun>()
    var pos = range.start
    for (m in HTML_TEXT_TOKEN.findAll(html.substring(range.start, range.end))) {
        val start = range.start + m.range.first
        val end = range.start + m.range.last + 1
        if (pos < start) out += map.rawRuns(html, SourceSpan(pos, start))
        val decoded = when (m.value) {
            "\u0000" -> "\uFFFD"
            else -> Parser.unescapeEntities(m.value, false)
        }
        val raw = map.rawRuns(html, SourceSpan(start, end))
        if (decoded == m.value) out += raw
        else out += HtmlTextRun(decoded, sourceEnvelope(raw), SpanRelation.REPLACED)
        pos = end
    }
    if (pos < range.end) out += map.rawRuns(html, SourceSpan(pos, range.end))
    return out
}

internal fun collapseSourceRuns(runs: List<HtmlTextRun>): List<HtmlTextRun> {
    val text = runs.joinToString("") { it.text }
    val out = ArrayList<HtmlTextRun>()
    val reader = HtmlRunReader(runs)
    for (m in HTML_SPACE.findAll(text)) {
        out += reader.takeUntil(m.range.first)
        val pieces = reader.takeUntil(m.range.last + 1)
        val collapsed = HtmlWhitespace.collapseText(m.value)
        if (collapsed == m.value) out += pieces
        else out += HtmlTextRun(collapsed, sourceEnvelope(pieces), SpanRelation.REPLACED)
    }
    out += reader.takeUntil(text.length)
    return out
}

internal fun appendSourceInlines(runs: List<HtmlTextRun>, formulas: List<String>, out: MutableList<InlineNode>) {
    val text = runs.joinToString("") { it.text }
    val reader = HtmlRunReader(runs)
    fun appendText(end: Int) {
        reader.takeUntil(end).forEach { out += InlineNode.Text(it.text, it.span, it.relation) }
    }
    for (m in MATH_TOKEN.findAll(text)) {
        appendText(m.range.first)
        val index = m.groupValues[2].toIntOrNull()
        val latex = index?.let(formulas::getOrNull)
        if (latex == null) appendText(m.range.last + 1)
        else out += InlineNode.InlineMath(latex, index, sourceEnvelope(reader.takeUntil(m.range.last + 1)))
    }
    appendText(text.length)
}

private val HTML_TEXT_TOKEN = Regex("&(?:#[xX][0-9a-fA-F]+;?|#[0-9]+;?|[a-zA-Z][a-zA-Z0-9]*;?)|\u0000")
private val HTML_SPACE = Regex("[ \t\r\n]+")
private val MATH_TOKEN = Regex("\uE000([BI])(\\d+)\uE001")
