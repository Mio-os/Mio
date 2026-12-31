package com.mine.mio.core.contentui.document

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.html.entities.Entities
import org.intellij.markdown.parser.LinkMap

// 普通 Markdown 行内 AST 直出 InlineNode（零 HTML 生成、零 Jsoup 往返）。
private val AST_MATH_PLACEHOLDER = Regex("([BI])(\\d+)")
private val MARKDOWN_ESCAPE_OR_ENTITY = Regex(
    """\\([!"#${'$'}%&'()*+,\-./:;<=>?@\[\\\]^_`{|}~])|&(?:([a-zA-Z0-9]+)|#([0-9]{1,7})|#[xX]([a-fA-F0-9]{1,6}));""",
)

internal fun astContainsHtmlTag(node: ASTNode): Boolean {
    if (node.type == MarkdownTokenTypes.HTML_TAG || node.type == MarkdownElementTypes.HTML_BLOCK) return true
    for (child in node.children) {
        if (astContainsHtmlTag(child)) return true
    }
    return false
}

internal fun buildInlineNodesFromAst(
    container: ASTNode,
    s2: String,
    linkMap: LinkMap,
    formulas: List<String>,
    softBreakIsLineBreak: Boolean = true,
): List<InlineNode> {
    val out = ArrayList<InlineNode>(container.children.size.coerceAtLeast(4))
    appendAstInlineChildren(container, s2, linkMap, formulas, softBreakIsLineBreak, out)
    return mergeAdjacentTextInlines(out)
}

private fun appendAstInlineChildren(
    parent: ASTNode,
    s2: String,
    linkMap: LinkMap,
    formulas: List<String>,
    softBreakIsLineBreak: Boolean,
    out: MutableList<InlineNode>,
) {
    for (child in parent.children) {
        appendAstInlineNode(child, s2, linkMap, formulas, softBreakIsLineBreak, out)
    }
}

private fun appendAstInlineNode(
    node: ASTNode,
    s2: String,
    linkMap: LinkMap,
    formulas: List<String>,
    softBreakIsLineBreak: Boolean,
    out: MutableList<InlineNode>,
) {
    when (node.type) {
        MarkdownElementTypes.EMPH -> {
            val inner = ArrayList<InlineNode>()
            val children = node.children
            val from = if (children.firstOrNull()?.type == MarkdownTokenTypes.EMPH) 1 else 0
            val to = if (children.lastOrNull()?.type == MarkdownTokenTypes.EMPH && children.size > 1) children.size - 1 else children.size
            for (i in from until to) appendAstInlineNode(children[i], s2, linkMap, formulas, softBreakIsLineBreak, inner)
            out += InlineNode.Emphasis(mergeAdjacentTextInlines(inner))
        }
        MarkdownElementTypes.STRONG -> {
            val inner = ArrayList<InlineNode>()
            val children = node.children
            var from = 0
            var to = children.size
            repeat(2) {
                if (from < to && children[from].type == MarkdownTokenTypes.EMPH) from++
                if (to > from && children[to - 1].type == MarkdownTokenTypes.EMPH) to--
            }
            for (i in from until to) appendAstInlineNode(children[i], s2, linkMap, formulas, softBreakIsLineBreak, inner)
            out += InlineNode.Strong(mergeAdjacentTextInlines(inner))
        }
        GFMElementTypes.STRIKETHROUGH -> {
            val inner = ArrayList<InlineNode>()
            for (grand in node.children) {
                if (grand.type != GFMTokenTypes.TILDE) {
                    appendAstInlineNode(grand, s2, linkMap, formulas, softBreakIsLineBreak, inner)
                }
            }
            out += InlineNode.Strikethrough(mergeAdjacentTextInlines(inner))
        }
        MarkdownElementTypes.CODE_SPAN -> {
            val (code, span) = extractCodeSpanWithSpan(node, s2)
            out += InlineNode.CodeSpan(code, span)
        }
        MarkdownElementTypes.INLINE_LINK -> {
            val destNode = node.findChildOfType(MarkdownElementTypes.LINK_DESTINATION)
            val href = destNode?.let { LinkMap.normalizeDestination(it.getTextInNode(s2), true).toString() }.orEmpty()
            val labelNode = node.findChildOfType(MarkdownElementTypes.LINK_TEXT)
            val children = buildLinkLabelChildren(labelNode, s2, linkMap, formulas, softBreakIsLineBreak)
            out += if (href.isNotEmpty()) InlineNode.Link(href, children) else InlineNode.Text(node.getTextInNode(s2).toString())
        }
        MarkdownElementTypes.FULL_REFERENCE_LINK,
        MarkdownElementTypes.SHORT_REFERENCE_LINK,
        -> {
            val labelNode = node.findChildOfType(MarkdownElementTypes.LINK_LABEL)
            val info = labelNode?.let { linkMap.getLinkInfo(it.getTextInNode(s2)) }
            if (info != null) {
                val textNode = node.findChildOfType(MarkdownElementTypes.LINK_TEXT) ?: labelNode
                val children = buildLinkLabelChildren(textNode, s2, linkMap, formulas, softBreakIsLineBreak)
                out += InlineNode.Link(info.destination.toString(), children)
            } else {
                appendUnescapedWithMath(node.getTextInNode(s2).toString(), node.startOffset, formulas, out)
            }
        }
        MarkdownElementTypes.IMAGE -> {
            val (src, alt) = extractImageSpec(node, s2, linkMap)
            if (src.isNotEmpty()) {
                out += InlineNode.InlineImage(src, alt)
            } else {
                appendUnescapedWithMath(node.getTextInNode(s2).toString(), node.startOffset, formulas, out)
            }
        }
        MarkdownElementTypes.AUTOLINK -> {
            val raw = node.getTextInNode(s2).toString().removePrefix("<").removeSuffix(">")
            val href = if (node.findChildOfType(MarkdownTokenTypes.EMAIL_AUTOLINK) != null) "mailto:$raw" else raw
            out += InlineNode.Link(href, listOf(InlineNode.Text(raw, SourceSpan(node.startOffset, node.endOffset))))
        }
        GFMTokenTypes.GFM_AUTOLINK -> {
            val raw = node.getTextInNode(s2).toString()
            val href = if (raw.startsWith("www.", ignoreCase = true)) "https://$raw" else raw
            out += InlineNode.Link(href, listOf(InlineNode.Text(raw, SourceSpan(node.startOffset, node.endOffset))))
        }
        MarkdownTokenTypes.HARD_LINE_BREAK -> out += InlineNode.LineBreak(hard = true)
        MarkdownTokenTypes.EOL -> {
            if (softBreakIsLineBreak) out += InlineNode.LineBreak(hard = false)
            else out += InlineNode.Text(" ", SourceSpan(node.startOffset, node.endOffset))
        }
        MarkdownTokenTypes.BLOCK_QUOTE,
        MarkdownTokenTypes.ATX_HEADER,
        -> Unit
        else -> {
            if (node.children.isEmpty()) {
                val raw = node.getTextInNode(s2).toString()
                appendUnescapedWithMath(raw, node.startOffset, formulas, out)
            } else {
                appendAstInlineChildren(node, s2, linkMap, formulas, softBreakIsLineBreak, out)
            }
        }
    }
}

private fun buildLinkLabelChildren(
    labelNode: ASTNode?,
    s2: String,
    linkMap: LinkMap,
    formulas: List<String>,
    softBreakIsLineBreak: Boolean,
): List<InlineNode> {
    if (labelNode == null) return emptyList()
    val out = ArrayList<InlineNode>()
    val children = labelNode.children
    val from = if (children.firstOrNull()?.type == MarkdownTokenTypes.LBRACKET) 1 else 0
    val to = if (children.lastOrNull()?.type == MarkdownTokenTypes.RBRACKET && children.size > 1) children.size - 1 else children.size
    for (i in from until to) {
        appendAstInlineNode(children[i], s2, linkMap, formulas, softBreakIsLineBreak, out)
    }
    return mergeAdjacentTextInlines(out)
}

internal fun extractImageSpec(node: ASTNode, s2: String, linkMap: LinkMap): Pair<String, String> {
    val link = node.findChildOfType(MarkdownElementTypes.INLINE_LINK)
        ?: node.findChildOfType(MarkdownElementTypes.FULL_REFERENCE_LINK)
        ?: node.findChildOfType(MarkdownElementTypes.SHORT_REFERENCE_LINK)
        ?: return "" to ""
    val src = when (link.type) {
        MarkdownElementTypes.INLINE_LINK -> link.findChildOfType(MarkdownElementTypes.LINK_DESTINATION)
            ?.let { LinkMap.normalizeDestination(it.getTextInNode(s2), true).toString() }.orEmpty()
        else -> link.findChildOfType(MarkdownElementTypes.LINK_LABEL)
            ?.let { linkMap.getLinkInfo(it.getTextInNode(s2))?.destination?.toString() }.orEmpty()
    }
    val altNode = link.findChildOfType(MarkdownElementTypes.LINK_TEXT)
    val alt = altNode?.getTextInNode(s2)?.toString()?.removePrefix("[")?.removeSuffix("]")?.trim().orEmpty()
    return src to alt
}

private fun extractCodeSpanWithSpan(node: ASTNode, s2: String): Pair<String, SourceSpan> {
    val raw = node.getTextInNode(s2).toString()
    val ticks = raw.takeWhile { it == '`' }.length
    if (ticks <= 0 || raw.length < ticks * 2) return raw to SourceSpan(node.startOffset, node.endOffset)
    val rawInner = raw.substring(ticks, raw.length - ticks)
    val normalized = rawInner.replace('\n', ' ')
    val stripped = normalized.length >= 2 && normalized.startsWith(' ') && normalized.endsWith(' ') && normalized.any { it != ' ' }
    val code = if (stripped) normalized.substring(1, normalized.length - 1) else normalized
    val pad = ticks + if (stripped) 1 else 0
    val start = (node.startOffset + pad).coerceIn(node.startOffset, node.endOffset)
    val end = (node.endOffset - pad).coerceIn(start, node.endOffset)
    return code to SourceSpan(start, end)
}

internal fun appendUnescapedWithMath(
    raw: String,
    baseOffset: Int,
    formulas: List<String>,
    out: MutableList<InlineNode>,
    decodeEntities: Boolean = true,
    fallbackSpan: SourceSpan = SourceSpan.EMPTY,
) {
    if (raw.isEmpty()) return
    val decoded = if (decodeEntities) decodeMarkdownPlainText(raw) else raw
    val wholeSpan = if (baseOffset >= 0) SourceSpan(baseOffset, baseOffset + raw.length) else fallbackSpan
    val exactOffsets = baseOffset >= 0 && decoded.length == raw.length
    if ('' !in decoded) {
        out += InlineNode.Text(decoded, wholeSpan)
        return
    }
    var cursor = 0
    for (m in AST_MATH_PLACEHOLDER.findAll(decoded)) {
        if (m.range.first > cursor) {
            val sp = if (exactOffsets) SourceSpan(baseOffset + cursor, baseOffset + m.range.first) else wholeSpan
            out += InlineNode.Text(decoded.substring(cursor, m.range.first), sp)
        }
        val idx = m.groupValues[2].toIntOrNull()
        val latex = idx?.let(formulas::getOrNull)
        val mathSpan = if (exactOffsets) SourceSpan(baseOffset + m.range.first, baseOffset + m.range.last + 1) else wholeSpan
        if (latex != null) {
            out += InlineNode.InlineMath(latex, idx, mathSpan)
        } else {
            out += InlineNode.Text(m.value, mathSpan)
        }
        cursor = m.range.last + 1
    }
    if (cursor < decoded.length) {
        val sp = if (exactOffsets) SourceSpan(baseOffset + cursor, baseOffset + decoded.length) else wholeSpan
        out += InlineNode.Text(decoded.substring(cursor), sp)
    }
}

// 普通 Markdown 直出显示文本解码：仅解 CommonMark 反斜杠转义与 HTML 字符实体，
// 绝不走面向 HTML 输出的 EntityConverter.replaceEntities（否则 < > & " 会被二次转义为 &lt;/&amp;/&quot;）。
private fun decodeMarkdownPlainText(raw: String): String {
    if ('\\' !in raw && '&' !in raw) return raw
    return MARKDOWN_ESCAPE_OR_ENTITY.replace(raw) { match ->
        val g = match.groups
        when {
            g[1] != null -> g[1]!!.value
            g[2] != null -> Entities.map[match.value]?.let(::codePointString) ?: match.value
            g[3] != null -> decodeNumericCodePoint(g[3]!!.value.toIntOrNull(10)) ?: match.value
            g[4] != null -> decodeNumericCodePoint(g[4]!!.value.toIntOrNull(16)) ?: match.value
            else -> match.value
        }
    }
}

private fun decodeNumericCodePoint(codePoint: Int?): String? {
    if (codePoint == null) return null
    if (codePoint == 0 || codePoint > Character.MAX_CODE_POINT || codePoint in 0xD800..0xDFFF) return "\uFFFD"
    return codePointString(codePoint)
}

private fun codePointString(codePoint: Int): String = String(Character.toChars(codePoint))

internal fun mergeAdjacentTextInlines(inlines: List<InlineNode>): List<InlineNode> {
    if (inlines.size <= 1) return inlines
    val merged = ArrayList<InlineNode>(inlines.size)
    for (node in inlines) {
        val prev = merged.lastOrNull()
        if (prev is InlineNode.Text && node is InlineNode.Text) {
            val contiguous = (prev.s2Span.isEmpty && node.s2Span.isEmpty) ||
                (!prev.s2Span.isEmpty && !node.s2Span.isEmpty && prev.s2Span.end == node.s2Span.start)
            val exact = prev.sourceRelation == SpanRelation.IDENTITY && node.sourceRelation == SpanRelation.IDENTITY &&
                prev.s2Span.length == prev.value.length && node.s2Span.length == node.value.length
            if (contiguous && exact) {
                val span = if (prev.s2Span.isEmpty) SourceSpan.EMPTY else SourceSpan(prev.s2Span.start, node.s2Span.end)
                merged[merged.lastIndex] = InlineNode.Text(prev.value + node.value, span)
            } else {
                merged += node
            }
        } else {
            merged += node
        }
    }
    return merged
}

internal fun trimInlineEdgeSpaces(inlines: List<InlineNode>): List<InlineNode> {
    if (inlines.isEmpty()) return inlines
    val out = inlines.toMutableList()
    while (out.isNotEmpty()) {
        val first = out.first() as? InlineNode.Text ?: break
        val trimmed = first.value.trimStart()
        if (trimmed.isEmpty()) out.removeAt(0) else { out[0] = first.copy(value = trimmed); break }
    }
    while (out.isNotEmpty()) {
        val last = out.last() as? InlineNode.Text ?: break
        val trimmed = last.value.trimEnd()
        if (trimmed.isEmpty()) out.removeAt(out.lastIndex) else { out[out.lastIndex] = last.copy(value = trimmed); break }
    }
    return out
}
