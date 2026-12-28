package com.mine.mio.core.contentui.document.html

import com.mine.mio.core.contentui.document.html.HtmlWhitespace
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.contentui.document.SpanRelation
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// Jsoup 节点携带生成 HTML 的真实位置，再经生成/删串映射回 S2；没有跨节点搜索游标。
internal class HtmlSourceDocument(private val html: String, private val map: HtmlSourceMap, private val scope: SourceSpan) {
    fun appendText(node: TextNode, formulas: List<String>, out: MutableList<InlineNode>) {
        appendSourceInlines(collapseSourceRuns(textRuns(node)), formulas, out)
    }

    fun span(node: Node): SourceSpan {
        val runs = ArrayList<HtmlTextRun>()
        fun visit(n: Node) {
            if (n is TextNode) runs += textRuns(n) else n.childNodes().forEach(::visit)
        }
        visit(node)
        val sp = sourceEnvelope(runs)
        if (!sp.isEmpty) return sp
        val range = node.sourceRange()
        return if (range.isTracked) map.span(SourceSpan(range.startPos(), range.endPos())) else scope
    }

    private fun textRuns(node: TextNode): List<HtmlTextRun> {
        val range = node.sourceRange()
        if (!range.isTracked) return listOf(HtmlTextRun(node.wholeText, scope, SpanRelation.AMBIGUOUS))
        val sp = SourceSpan(range.startPos(), range.endPos())
        val decoded = decodeHtmlRuns(html, sp, map)
        val full = decoded.joinToString("") { it.text }
        val actual = node.wholeText
        if (full == actual) return decoded
        // HtmlWhitespace 的边缘克隆只削白，来源仍属于同一个 TextNode。
        val left = full.length - full.trimStart().length
        val right = full.trimEnd().length
        if (full.substring(left) == actual) return sliceSourceRuns(decoded, left, full.length)
        if (full.substring(0, right) == actual) return sliceSourceRuns(decoded, 0, right)
        if (left <= right && full.substring(left, right) == actual) return sliceSourceRuns(decoded, left, right)
        return listOf(HtmlTextRun(actual, map.span(sp), SpanRelation.AMBIGUOUS))
    }
}
