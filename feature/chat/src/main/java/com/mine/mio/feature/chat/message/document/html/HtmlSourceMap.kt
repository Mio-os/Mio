package com.mine.mio.feature.chat.message.document.html

import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.document.SpanRelation
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.html.entities.EntityConverter

// 生成 HTML 时记录来源，不从显示文字反搜原文。合成标签没有文本来源；原生 HTML 按原样区间映射。
internal class HtmlSourceMap(private val source: String) : HtmlGenerator.DefaultTagRenderer({ _, _, attrs -> attrs }, false) {
    private data class Piece(val html: SourceSpan, val source: SourceSpan?, val relation: SpanRelation)
    private var pieces = ArrayList<Piece>()
    private var length = 0

    override fun openTag(node: ASTNode, tagName: CharSequence, vararg attributes: CharSequence?, autoClose: Boolean): CharSequence =
        super.openTag(node, tagName, *attributes, autoClose = autoClose).also { append(it, null) }

    override fun closeTag(tagName: CharSequence): CharSequence = super.closeTag(tagName).also { append(it, null) }

    override fun printHtml(html: CharSequence): CharSequence = html.also { append(it, null) }

    override fun printHtml(html: CharSequence, sourceNode: ASTNode?): CharSequence {
        if (html.isEmpty()) return html
        if (sourceNode == null) return printHtml(html)
        var span = SourceSpan(sourceNode.startOffset, sourceNode.endOffset)
        if (sourceNode.type == MarkdownElementTypes.CODE_SPAN) {
            val raw = source.substring(span.start, span.end)
            span = SourceSpan(span.start + raw.length - raw.trimStart().length, span.end - raw.length + raw.trimEnd().length)
        }
        val raw = source.substring(span.start, span.end)
        if (raw == html.toString()) append(html, span)
        else {
            val mode = when (html.toString()) {
                EntityConverter.replaceEntities(raw, true, true) -> true
                EntityConverter.replaceEntities(raw, false, false) -> false
                else -> null
            }
            if (mode != null) appendEncoded(raw, span.start, mode)
            else append(html, span, SpanRelation.REPLACED)
        }
        return html
    }

    private fun append(html: CharSequence, span: SourceSpan?, relation: SpanRelation = SpanRelation.IDENTITY) {
        if (html.isEmpty()) return
        pieces += Piece(SourceSpan(length, length + html.length), span, relation)
        length += html.length
    }

    private fun appendEncoded(raw: String, start: Int, process: Boolean) {
        var pos = 0
        for (m in ENCODED_TOKEN.findAll(raw)) {
            if (m.range.first > pos) append(raw.substring(pos, m.range.first), SourceSpan(start + pos, start + m.range.first))
            val encoded = EntityConverter.replaceEntities(m.value, process, process)
            append(encoded, SourceSpan(start + m.range.first, start + m.range.last + 1),
                if (encoded == m.value) SpanRelation.IDENTITY else SpanRelation.REPLACED)
            pos = m.range.last + 1
        }
        if (pos < raw.length) append(raw.substring(pos), SourceSpan(start + pos, start + raw.length))
    }

    // 摘除 style/script 后，按删串前的坐标切片并平移来源段；不插空格改变正文。
    fun remove(ranges: List<IntRange>) {
        if (ranges.isEmpty()) return
        val kept = ArrayList<SourceSpan>()
        var pos = 0
        for (range in ranges) {
            if (pos < range.first) kept += SourceSpan(pos, range.first)
            pos = range.last + 1
        }
        if (pos < length) kept += SourceSpan(pos, length)
        val result = ArrayList<Piece>()
        var output = 0
        for (keep in kept) {
            for (piece in overlapping(keep)) {
                val lo = maxOf(keep.start, piece.html.start)
                val hi = minOf(keep.end, piece.html.end)
                result += Piece(SourceSpan(output, output + hi - lo), sourceSlice(piece, lo, hi), piece.relation)
                output += hi - lo
            }
        }
        pieces = result
        length = output
    }

    fun rawRuns(html: String, range: SourceSpan): List<HtmlTextRun> = overlapping(range).map { piece ->
        val lo = maxOf(range.start, piece.html.start)
        val hi = minOf(range.end, piece.html.end)
        HtmlTextRun(html.substring(lo, hi), sourceSlice(piece, lo, hi) ?: SourceSpan.EMPTY,
            if (piece.source == null) SpanRelation.VIRTUAL else piece.relation)
    }

    fun span(range: SourceSpan): SourceSpan = sourceEnvelope(rawRunsFor(range))

    private fun rawRunsFor(range: SourceSpan): List<HtmlTextRun> = overlapping(range).mapNotNull { piece ->
        val sp = sourceSlice(piece, maxOf(range.start, piece.html.start), minOf(range.end, piece.html.end)) ?: return@mapNotNull null
        HtmlTextRun("", sp, piece.relation)
    }

    private fun sourceSlice(piece: Piece, lo: Int, hi: Int): SourceSpan? {
        val sp = piece.source ?: return null
        return if (piece.relation == SpanRelation.IDENTITY && sp.length == piece.html.length)
            SourceSpan(sp.start + lo - piece.html.start, sp.start + hi - piece.html.start) else sp
    }

    private fun overlapping(range: SourceSpan): List<Piece> {
        var lo = 0
        var hi = pieces.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (pieces[mid].html.end <= range.start) lo = mid + 1 else hi = mid
        }
        val out = ArrayList<Piece>()
        while (lo < pieces.size && pieces[lo].html.start < range.end) out += pieces[lo++]
        return out
    }

    private companion object {
        // 与 vendored EntityConverter 相同的局部实体/反斜杠转换边界；转换值仍由引擎计算。
        val ENCODED_TOKEN = Regex("""&(?:[a-zA-Z0-9]+|#[0-9]{1,8}|#[xX][a-fA-F0-9]{1,8});|["&<>]|\\[!"#$%&'()*+,\-./:;<=>?@\[\\\]^_`{|}~]""")
    }
}
