package com.mine.mio.core.contentui.document.html

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.ListItemModel
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.contentui.document.TextAlignKind
import com.mine.mio.core.contentui.document.mergeAdjacentTextInlines
import com.mine.mio.core.contentui.render.HtmlContainerTags
import com.mine.mio.core.contentui.document.html.HtmlDisplaySanitizer
import com.mine.mio.core.contentui.render.HtmlStyleExtractor
import com.mine.mio.core.contentui.document.html.HtmlWhitespace
import com.mine.mio.core.contentui.document.blockMathLatex
import com.mine.mio.core.contentui.document.html.detailsParts
import com.mine.mio.core.contentui.document.flavour
import com.mine.mio.core.contentui.render.hasBlockChildren
import com.mine.mio.core.contentui.render.extractHtmlPreCode
import com.mine.mio.core.contentui.render.singleBlockImageSrc
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.CompositeASTNode
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.LinkMap
import org.jsoup.parser.Parser
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// 唯一 HTML 上下文适配层（Step 3-A）：
// 仅在 AST 遇到 HTML_BLOCK 或含 HTML_TAG 的共同范围时调用；使用完整文档级 LinkMap 生成局部 HTML，
// 经既有 HtmlStyleExtractor + Jsoup + HtmlDisplaySanitizer 清洗后直接转为不可变 DocumentBlock / InlineNode，
// 绝不向外部渲染层泄漏任何 Jsoup DOM 节点。
internal fun adaptHtmlScopeToBlocks(
    s2: String,
    scopeNodes: List<ASTNode>,
    linkMap: LinkMap,
    formulas: List<String>,
    htmlEnabled: Boolean,
    s1Span: SourceSpan,
    slotPrefix: String,
    depRevision: Long,
): List<DocumentBlock> {
    if (scopeNodes.isEmpty()) return emptyList()
    val syntheticRoot = CompositeASTNode(MarkdownElementTypes.MARKDOWN_FILE, scopeNodes)
    val providers = flavour.createHtmlGeneratingProviders(linkMap, null)
    val originMap = HtmlSourceMap(s2)
    val generatedHtml = HtmlGenerator(s2, syntheticRoot, providers).generateHtml(originMap)
    val scopeStart = scopeNodes.first().startOffset
    val scopeEnd = scopeNodes.last().endOffset
    val rawScope = s2.substring(scopeStart, scopeEnd)
    val stage = HtmlStyleExtractor.extract(generatedHtml)
    stage.removals.forEach(originMap::remove)
    val rawDoc = Parser.htmlParser().setTrackPosition(true).parseInput(stage.html, "")
    val sanitized = runCatching { HtmlDisplaySanitizer.sanitize(rawDoc, rawScope, stage) }.getOrNull()
    if (sanitized == null || sanitized.fallback) {
        val text = HtmlDisplaySanitizer.plainText(rawScope)
        return if (text.isBlank()) emptyList() else listOf(
            DocumentBlock.Paragraph(
                blockId = "$slotPrefix:fb",
                inlines = listOf(InlineNode.Text(text, SourceSpan(scopeStart, scopeEnd))),
                s1Span = s1Span,
                blockDependencyRevision = depRevision,
            ),
        )
    }
    val origin = HtmlSourceDocument(stage.html, originMap, SourceSpan(scopeStart, scopeEnd))
    return domNodesToBlocks(rawDoc.body().childNodes(), formulas, htmlEnabled, s1Span, slotPrefix, depRevision, origin)
}

private fun domNodesToBlocks(
    nodes: List<Node>,
    formulas: List<String>,
    htmlEnabled: Boolean,
    s1Span: SourceSpan,
    slotPrefix: String,
    depRevision: Long,
    origin: HtmlSourceDocument,
): List<DocumentBlock> {
    val out = ArrayList<DocumentBlock>()
    val inlineRun = ArrayList<Node>()
    var ordinal = 0

    fun flushInline() {
        if (inlineRun.isEmpty()) return
        val trimmed = HtmlWhitespace.runNodes(inlineRun)
        inlineRun.clear()
        if (trimmed.isEmpty()) return
        val inlines = domNodesToInlines(trimmed, formulas, htmlEnabled, origin)
        if (inlines.isNotEmpty()) {
            out += DocumentBlock.Paragraph("$slotPrefix:p${ordinal++}", inlines, s1Span = s1Span, blockDependencyRevision = depRevision)
        }
    }

    for (node in nodes) {
        if (node is Element) {
            val tag = node.tagName().lowercase()
            if (tag in BlockElementNames || (htmlEnabled && node.hasBlockChildren())) {
                flushInline()
                out += domElementToBlocks(node, formulas, htmlEnabled, s1Span, "$slotPrefix:e${ordinal++}", depRevision, origin)
                continue
            }
        }
        inlineRun += node
    }
    flushInline()
    return out
}

private val BlockElementNames = setOf(
    "p", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "ul", "ol", "blockquote", "hr", "table", "details", "center", "svg",
) + HtmlContainerTags

private fun domElementToBlocks(
    el: Element,
    formulas: List<String>,
    htmlEnabled: Boolean,
    s1Span: SourceSpan,
    blockId: String,
    depRevision: Long,
    origin: HtmlSourceDocument,
): List<DocumentBlock> {
    val singleImg = el.singleBlockImageSrc()
    if (singleImg != null) {
        return listOf(DocumentBlock.ImageBlock(blockId, singleImg, el.selectFirst("img")?.attr("alt").orEmpty(), s1Span, depRevision))
    }
    val style = if (htmlEnabled) extractStyleSpec(el) else null
    val align = if (htmlEnabled) extractTextAlign(el) else null
    val tag = el.tagName().lowercase()
    return when (tag) {
        "h1", "h2", "h3", "h4", "h5", "h6" -> {
            val level = tag.removePrefix("h").toIntOrNull() ?: 1
            val inlines = domNodesToInlines(HtmlWhitespace.trimEdges(el.childNodes()), formulas, htmlEnabled, origin)
            listOf(DocumentBlock.Heading(blockId, level, inlines, align, style, s1Span, depRevision))
        }
        "pre" -> {
            val (language, code, rawCode) = extractHtmlPreCode(el)
            val codeSpan = origin.span(el)
            listOf(DocumentBlock.CodeFence(blockId, language, code, closed = true, s1Span = s1Span, blockDependencyRevision = depRevision, rawCode = rawCode, codeS2Span = codeSpan))
        }
        "hr" -> listOf(DocumentBlock.ThematicBreak(blockId, s1Span, depRevision))
        "blockquote" -> listOf(
            DocumentBlock.Blockquote(blockId, domNodesToBlocks(el.childNodes(), formulas, htmlEnabled, s1Span, blockId, depRevision, origin), s1Span, depRevision),
        )
        "ul", "ol" -> {
            val ordered = tag == "ol"
            val lis = el.children().filter { it.tagName().lowercase() == "li" }
            val tight = lis.none { li -> li.children().any { it.tagName().lowercase() == "p" } }
            val items = lis.mapIndexed { idx, li ->
                ListItemModel("$blockId:li$idx", if (ordered) idx + 1 else null, domNodesToBlocks(li.childNodes(), formulas, htmlEnabled, s1Span, "$blockId:li$idx", depRevision, origin), s1Span)
            }
            listOf(DocumentBlock.ListBlock(blockId, ordered, 1, tight, items, s1Span, depRevision))
        }
        "table" -> listOf(domTableToBlock(el, formulas, htmlEnabled, blockId, s1Span, depRevision, origin))
        "svg" -> domSvgToBlock(el, htmlEnabled, blockId, s1Span, depRevision)
        "details" -> if (htmlEnabled) {
            val parts = el.detailsParts()
            val summary = parts.summary?.let { domNodesToInlines(HtmlWhitespace.trimEdges(it.childNodes()), formulas, true, origin) }.orEmpty()
            val body = domNodesToBlocks(parts.body, formulas, true, s1Span, "$blockId:body", depRevision, origin)
            listOf(DocumentBlock.Details(blockId, summary, body, parts.openByDefault, s1Span, depRevision))
        } else {
            val inlines = domNodesToInlines(HtmlWhitespace.trimEdges(el.childNodes()), formulas, false, origin)
            if (inlines.isEmpty()) emptyList() else listOf(DocumentBlock.Paragraph(blockId, inlines, s1Span = s1Span, blockDependencyRevision = depRevision))
        }
        "center" -> {
            val inlines = domNodesToInlines(HtmlWhitespace.trimEdges(el.childNodes()), formulas, htmlEnabled, origin)
            if (inlines.isEmpty()) emptyList() else listOf(
                DocumentBlock.Paragraph(blockId, inlines, if (htmlEnabled) TextAlignKind.CENTER else null, style, s1Span, depRevision),
            )
        }
        in HtmlContainerTags -> if (htmlEnabled) {
            val children = domNodesToBlocks(el.childNodes(), formulas, true, s1Span, blockId, depRevision, origin)
            listOf(DocumentBlock.StyledContainer(blockId, tag, style, align, children, s1Span, depRevision))
        } else {
            val inlines = domNodesToInlines(HtmlWhitespace.trimEdges(el.childNodes()), formulas, false, origin)
            if (inlines.isEmpty()) emptyList() else listOf(DocumentBlock.Paragraph(blockId, inlines, s1Span = s1Span, blockDependencyRevision = depRevision))
        }
        else -> {
            val math = blockMathLatex(el.wholeText(), formulas)
            if (math != null) {
                listOf(DocumentBlock.MathBlock(blockId, math, formulas.indexOf(math).coerceAtLeast(0), s1Span, depRevision, origin.span(el)))
            } else if (htmlEnabled && el.hasBlockChildren()) {
                val children = domNodesToBlocks(el.childNodes(), formulas, true, s1Span, blockId, depRevision, origin)
                listOf(DocumentBlock.StyledContainer(blockId, tag, style, align, children, s1Span, depRevision))
            } else {
                val inlines = domNodesToInlines(HtmlWhitespace.trimEdges(el.childNodes()), formulas, htmlEnabled, origin)
                if (inlines.isEmpty()) emptyList() else listOf(DocumentBlock.Paragraph(blockId, inlines, align, style, s1Span, depRevision))
            }
        }
    }
}

private fun domTableToBlock(
    el: Element,
    formulas: List<String>,
    htmlEnabled: Boolean,
    blockId: String,
    s1Span: SourceSpan,
    depRevision: Long,
    origin: HtmlSourceDocument,
): DocumentBlock.Table {
    val trs = el.getElementsByTag("tr")
    val rows = trs.mapIndexed { rIdx, tr ->
        val ths = tr.getElementsByTag("th")
        val tds = if (rIdx == 0 && ths.isNotEmpty()) ths else tr.getElementsByTag("td")
        val isHeader = rIdx == 0 && ths.isNotEmpty()
        val cells = tds.map { cell ->
            val align = when (cell.attr("align").lowercase()) {
                "center" -> TextAlignKind.CENTER
                "right" -> TextAlignKind.END
                else -> TextAlignKind.START
            }
            TableCellModel(domNodesToInlines(HtmlWhitespace.trimEdges(cell.childNodes()), formulas, htmlEnabled, origin), align, isHeader)
        }
        TableRowModel(cells, isHeader)
    }
    val aligns = rows.firstOrNull()?.cells?.map { it.align }.orEmpty()
    return DocumentBlock.Table(blockId, aligns, rows, s1Span, depRevision)
}

private val SVG_CASE_FIXES = listOf(
    "viewbox=" to "viewBox=",
    "preserveaspectratio=" to "preserveAspectRatio=",
    "gradientunits=" to "gradientUnits=",
    "gradienttransform=" to "gradientTransform=",
    "patternunits=" to "patternUnits=",
    "patterncontentunits=" to "patternContentUnits=",
    "patterntransform=" to "patternTransform=",
    "markerwidth=" to "markerWidth=",
    "markerheight=" to "markerHeight=",
    "markerunits=" to "markerUnits=",
    "refx=" to "refX=",
    "refy=" to "refY=",
    "spreadmethod=" to "spreadMethod=",
    "stddeviation=" to "stdDeviation=",
    "textlength=" to "textLength=",
    "lengthadjust=" to "lengthAdjust=",
    "startoffset=" to "startOffset=",
    "basefrequency=" to "baseFrequency=",
    "numoctaves=" to "numOctaves=",
    "clippathunits=" to "clipPathUnits=",
    "<lineargradient" to "<linearGradient",
    "</lineargradient>" to "</linearGradient>",
    "<radialgradient" to "<radialGradient",
    "</radialgradient>" to "</radialGradient>",
    "<clippath" to "<clipPath",
    "</clippath>" to "</clipPath>",
    "<textpath" to "<textPath",
    "</textpath>" to "</textPath>",
    "<fegaussianblur" to "<feGaussianBlur",
    "</fegaussianblur>" to "</feGaussianBlur>",
    "<fedropshadow" to "<feDropShadow",
    "</fedropshadow>" to "</feDropShadow>",
)

private fun parseSvgLength(raw: String): Float {
    val s = raw.trim().removeSuffix("px").removeSuffix("dp").trim()
    return s.toFloatOrNull()?.takeIf { it > 0f && it.isFinite() } ?: 0f
}

private fun domSvgToBlock(
    el: Element,
    htmlEnabled: Boolean,
    blockId: String,
    s1Span: SourceSpan,
    depRevision: Long,
): List<DocumentBlock> {
    if (!htmlEnabled) {
        val text = el.text().trim()
        return if (text.isEmpty()) emptyList() else listOf(
            DocumentBlock.Paragraph(blockId, listOf(InlineNode.Text(text)), s1Span = s1Span, blockDependencyRevision = depRevision),
        )
    }
    val clone = el.clone()
    if (!clone.hasAttr("xmlns")) clone.attr("xmlns", "http://www.w3.org/2000/svg")
    var w = parseSvgLength(clone.attr("width"))
    var h = parseSvgLength(clone.attr("height"))
    val vb = clone.attr("viewBox").ifEmpty { clone.attr("viewbox") }.trim()
    if (vb.isNotEmpty()) {
        val nums = vb.split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
        if (nums.size == 4 && nums[2] > 0f && nums[3] > 0f) {
            if (w <= 0f) w = nums[2]
            if (h <= 0f) h = nums[3]
        }
    } else if (w > 0f && h > 0f) {
        clone.attr("viewBox", "0 0 ${w.toInt()} ${h.toInt()}")
    }
    val doc = org.jsoup.nodes.Document("")
    doc.outputSettings()
        .syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml)
        .prettyPrint(false)
    doc.body().appendChild(clone)
    var xml = clone.outerHtml()
    for ((from, to) in SVG_CASE_FIXES) {
        if (from in xml) xml = xml.replace(from, to)
    }
    return listOf(DocumentBlock.SvgBlock(blockId, xml, w, h, s1Span, depRevision))
}

private fun domNodesToInlines(nodes: List<Node>, formulas: List<String>, htmlEnabled: Boolean, origin: HtmlSourceDocument): List<InlineNode> {
    val out = ArrayList<InlineNode>()
    for (node in nodes) {
        when (node) {
            is TextNode -> {
                origin.appendText(node, formulas, out)
            }
            is Element -> {
                val tag = node.tagName().lowercase()
                fun children() = domNodesToInlines(node.childNodes(), formulas, htmlEnabled, origin)
                when (tag) {
                    "b", "strong" -> out += InlineNode.Strong(children())
                    "i", "em" -> out += InlineNode.Emphasis(children())
                    "del", "s", "strike" -> out += InlineNode.Strikethrough(children())
                    "code" -> {
                        val code = node.text()
                        val sp = origin.span(node)
                        out += InlineNode.CodeSpan(code, sp)
                    }
                    "br" -> out += InlineNode.LineBreak(hard = true)
                    "img" -> {
                        val src = node.attr("src").trim()
                        val alt = node.attr("alt")
                        if (src.isNotEmpty()) out += InlineNode.InlineImage(src, alt)
                        else if (alt.isNotBlank()) out += InlineNode.Text(alt, origin.span(node))
                    }
                    "a" -> {
                        val href = node.attr("href")
                        val c = children()
                        if (href.isNotEmpty()) out += InlineNode.Link(href, c) else out += c
                    }
                    else -> {
                        val spec = if (htmlEnabled) inlineHtmlStyleSpec(tag, node) else null
                        val c = children()
                        if (spec != null && !spec.isEmpty) out += InlineNode.StyledSpan(spec, c) else out += c
                    }
                }
            }
        }
    }
    return mergeAdjacentTextInlines(out)
}
