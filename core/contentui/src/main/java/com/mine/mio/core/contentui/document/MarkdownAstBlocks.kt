package com.mine.mio.core.contentui.document

import com.mine.mio.core.contentui.render.singleBlockImageSrc
import com.mine.mio.core.contentui.document.html.adaptHtmlScopeToBlocks
import com.mine.mio.core.contentui.document.blockMathLatex
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.parser.LinkMap

// 普通 Markdown 块级 AST 直出 DocumentBlock（零 HTML 生成、零 Jsoup 往返）；
// 仅当遇到 HTML_BLOCK 或含 HTML_TAG 的段落时，把共同 HTML 作用域（携带文档级 LinkMap）交给唯一 HtmlContextAdapter。
internal fun buildBlocksFromAst(
    parent: ASTNode,
    s2: String,
    linkMap: LinkMap,
    formulas: List<String>,
    options: DisplayOptions,
    sourceMap: PiecewiseIntervalMap,
    slotPrefix: String,
    depRevision: Long,
    startSlotOrdinal: Int = 0,
): List<DocumentBlock> {
    val children = parent.children
    val out = ArrayList<DocumentBlock>(children.size)
    var i = 0
    var slotOrdinal = startSlotOrdinal
    while (i < children.size) {
        val node = children[i]
        when (node.type) {
            MarkdownTokenTypes.EOL,
            MarkdownTokenTypes.WHITE_SPACE,
            MarkdownElementTypes.LINK_DEFINITION,
            MarkdownTokenTypes.BLOCK_QUOTE,
            -> {
                i++
            }
            MarkdownElementTypes.HTML_BLOCK -> {
                val groupEnd = findHtmlGroupEnd(children, i, s2)
                val s1Span = sourceMap.mapBackward(SourceSpan(node.startOffset, children[groupEnd].endOffset)).span
                out += adaptHtmlScopeToBlocks(s2, children.subList(i, groupEnd + 1), linkMap, formulas, options.htmlEnabled, s1Span, "$slotPrefix:h${slotOrdinal++}", depRevision)
                i = groupEnd + 1
            }
            else -> {
                val blockId = "$slotPrefix:b${slotOrdinal++}"
                val s1Span = sourceMap.mapBackward(SourceSpan(node.startOffset, node.endOffset)).span
                out += convertSingleBlockNode(node, s2, linkMap, formulas, options, sourceMap, blockId, s1Span, depRevision)
                i++
            }
        }
    }
    return out
}

// 查找共同 HTML 容器闭合范围：若 HTML_BLOCK 存在未配平的块容器开标签（div/details/section 等），
// 向后吸收同级节点直到标签配平，确保跨段 HTML 容器不被拆碎。
internal fun findHtmlGroupEnd(children: List<ASTNode>, start: Int, s2: String): Int {
    var depth = htmlContainerDelta(children[start].getTextInNode(s2).toString())
    if (depth <= 0) return start
    var end = start
    while (end + 1 < children.size && depth > 0) {
        end++
        val next = children[end]
        if (next.type == MarkdownElementTypes.HTML_BLOCK || astContainsHtmlTag(next)) {
            depth += htmlContainerDelta(next.getTextInNode(s2).toString())
        }
    }
    return end
}

private val HTML_OPEN_OR_CLOSE = Regex("<(/?)(div|details|section|article|main|aside|header|footer|figure|figcaption|center|table|blockquote|svg)\\b[^>]*>", RegexOption.IGNORE_CASE)

internal fun htmlContainerDelta(text: String): Int {
    var delta = 0
    for (m in HTML_OPEN_OR_CLOSE.findAll(text)) {
        if (m.value.endsWith("/>")) continue
        delta += if (m.groupValues[1] == "/") -1 else 1
    }
    return delta
}

private fun headingLevelOf(type: org.intellij.markdown.IElementType): Int? = when (type) {
    MarkdownElementTypes.ATX_1, MarkdownElementTypes.SETEXT_1 -> 1
    MarkdownElementTypes.ATX_2, MarkdownElementTypes.SETEXT_2 -> 2
    MarkdownElementTypes.ATX_3 -> 3
    MarkdownElementTypes.ATX_4 -> 4
    MarkdownElementTypes.ATX_5 -> 5
    MarkdownElementTypes.ATX_6 -> 6
    else -> null
}

private fun convertSingleBlockNode(
    node: ASTNode,
    s2: String,
    linkMap: LinkMap,
    formulas: List<String>,
    options: DisplayOptions,
    sourceMap: PiecewiseIntervalMap,
    blockId: String,
    s1Span: SourceSpan,
    depRevision: Long,
): List<DocumentBlock> {
    headingLevelOf(node.type)?.let { lvl ->
        return buildHeading(node, lvl, s2, linkMap, formulas, options, blockId, s1Span, depRevision)
    }
    return when (node.type) {
        MarkdownElementTypes.PARAGRAPH -> convertParagraph(node, s2, linkMap, formulas, options, blockId, s1Span, depRevision)
        MarkdownElementTypes.CODE_FENCE -> listOf(buildCodeFence(node, s2, blockId, s1Span, depRevision))
        MarkdownElementTypes.CODE_BLOCK -> listOf(buildIndentedCode(node, s2, blockId, s1Span, depRevision))
        MarkdownElementTypes.UNORDERED_LIST -> listOf(buildListBlock(node, false, s2, linkMap, formulas, options, sourceMap, blockId, s1Span, depRevision))
        MarkdownElementTypes.ORDERED_LIST -> listOf(buildListBlock(node, true, s2, linkMap, formulas, options, sourceMap, blockId, s1Span, depRevision))
        MarkdownElementTypes.BLOCK_QUOTE -> listOf(
            DocumentBlock.Blockquote(blockId, buildBlocksFromAst(node, s2, linkMap, formulas, options, sourceMap, blockId, depRevision), s1Span, depRevision),
        )
        GFMElementTypes.TABLE -> buildTableBlock(node, s2, linkMap, formulas, options, blockId, s1Span, depRevision)
        MarkdownTokenTypes.HORIZONTAL_RULE -> listOf(DocumentBlock.ThematicBreak(blockId, s1Span, depRevision))
        else -> emptyList()
    }
}

private fun convertParagraph(
    node: ASTNode,
    s2: String,
    linkMap: LinkMap,
    formulas: List<String>,
    options: DisplayOptions,
    blockId: String,
    s1Span: SourceSpan,
    depRevision: Long,
): List<DocumentBlock> {
    val raw = node.getTextInNode(s2).toString()
    // 1) 块公式单独成块
    val math = blockMathLatex(raw, formulas)
    if (math != null) {
        val idx = formulas.indexOf(math).coerceAtLeast(0)
        return listOf(DocumentBlock.MathBlock(blockId, math, idx, s1Span, depRevision, SourceSpan(node.startOffset, node.endOffset)))
    }
    if (astContainsHtmlTag(node)) {
        return adaptHtmlScopeToBlocks(s2, listOf(node), linkMap, formulas, options.htmlEnabled, s1Span, blockId, depRevision)
    }
    val inlines = buildInlineNodesFromAst(node, s2, linkMap, formulas, softBreakIsLineBreak = true)
    // 3) 整段仅含一张图 → ImageBlock（与既有 singleBlockImageSrc 同语义）
    val nonBlank = inlines.filterNot { it is InlineNode.Text && it.value.isBlank() }
    if (nonBlank.size == 1 && nonBlank[0] is InlineNode.InlineImage) {
        val img = nonBlank[0] as InlineNode.InlineImage
        return listOf(DocumentBlock.ImageBlock(blockId, img.src, img.alt, s1Span, depRevision))
    }
    if (inlines.isEmpty()) return emptyList()
    return listOf(DocumentBlock.Paragraph(blockId, inlines, s1Span = s1Span, blockDependencyRevision = depRevision))
}

private fun buildHeading(
    node: ASTNode,
    level: Int,
    s2: String,
    linkMap: LinkMap,
    formulas: List<String>,
    options: DisplayOptions,
    blockId: String,
    s1Span: SourceSpan,
    depRevision: Long,
): List<DocumentBlock> {
    if (astContainsHtmlTag(node)) {
        return adaptHtmlScopeToBlocks(s2, listOf(node), linkMap, formulas, options.htmlEnabled, s1Span, blockId, depRevision)
    }
    val contentNode = node.children.firstOrNull {
        it.type == MarkdownTokenTypes.ATX_CONTENT || it.type == MarkdownTokenTypes.SETEXT_CONTENT
    } ?: node
    val inlines = trimInlineEdgeSpaces(buildInlineNodesFromAst(contentNode, s2, linkMap, formulas, softBreakIsLineBreak = true))
    return listOf(DocumentBlock.Heading(blockId, level, inlines, s1Span = s1Span, blockDependencyRevision = depRevision))
}

private fun buildCodeFence(
    node: ASTNode,
    s2: String,
    blockId: String,
    s1Span: SourceSpan,
    depRevision: Long,
): DocumentBlock.CodeFence {
    var lang = ""
    var closed = false
    val lines = StringBuilder()
    var seenContentStart = false
    var contentStart = -1
    var contentEnd = -1
    for (child in node.children) {
        when (child.type) {
            MarkdownTokenTypes.FENCE_LANG -> lang = child.getTextInNode(s2).toString().trim().substringBefore(' ')
            MarkdownTokenTypes.CODE_FENCE_END -> closed = true
            MarkdownTokenTypes.CODE_FENCE_CONTENT -> {
                if (contentStart < 0) contentStart = child.startOffset
                contentEnd = child.endOffset
                seenContentStart = true
                lines.append(child.getTextInNode(s2))
            }
            MarkdownTokenTypes.EOL -> if (seenContentStart) lines.append('\n') else seenContentStart = true
            else -> Unit
        }
    }
    val raw = lines.toString()
    val code = raw.trimEnd('\n')
    val codeSpan = if (contentStart >= 0 && contentEnd >= contentStart) SourceSpan(contentStart, contentEnd) else SourceSpan.EMPTY
    return DocumentBlock.CodeFence(blockId, lang, code, closed, s1Span, depRevision, raw, 0, codeSpan)
}

private fun buildIndentedCode(
    node: ASTNode,
    s2: String,
    blockId: String,
    s1Span: SourceSpan,
    depRevision: Long,
): DocumentBlock.CodeFence {
    val code = node.children
        .filter { it.type == MarkdownTokenTypes.CODE_LINE || it.type == MarkdownTokenTypes.EOL }
        .joinToString("") {
            val raw = it.getTextInNode(s2).toString()
            if (it.type == MarkdownTokenTypes.CODE_LINE) raw.removePrefix("    ").removePrefix("\t") else raw
        }.trimEnd('\n')
    return DocumentBlock.CodeFence(blockId, language = "", code = code, closed = true, s1Span = s1Span, blockDependencyRevision = depRevision)
}

private fun buildListBlock(
    node: ASTNode,
    ordered: Boolean,
    s2: String,
    linkMap: LinkMap,
    formulas: List<String>,
    options: DisplayOptions,
    sourceMap: PiecewiseIntervalMap,
    blockId: String,
    s1Span: SourceSpan,
    depRevision: Long,
): DocumentBlock.ListBlock {
    val itemNodes = node.children.filter { it.type == MarkdownElementTypes.LIST_ITEM }
    val startNum = if (ordered) {
        itemNodes.firstOrNull()?.children?.firstOrNull { it.type == MarkdownTokenTypes.LIST_NUMBER }
            ?.getTextInNode(s2)?.toString()?.trim()?.dropLast(1)?.toIntOrNull() ?: 1
    } else 1
    // 紧/松判定：任意相邻两项之间或项内块间存在空行（连续 2 个 EOL）即为松散列表
    val tight = !hasBlankLineBetweenItems(node, s2)
    val items = itemNodes.mapIndexed { idx, li ->
        val liId = "$blockId:li$idx"
        val liSpan = sourceMap.mapBackward(SourceSpan(li.startOffset, li.endOffset)).span
        val inner = buildBlocksFromAst(li, s2, linkMap, formulas, options, sourceMap, liId, depRevision)
        ListItemModel(liId, if (ordered) startNum + idx else null, inner, liSpan)
    }
    return DocumentBlock.ListBlock(blockId, ordered, startNum, tight, items, s1Span, depRevision)
}

private fun hasBlankLineBetweenItems(listNode: ASTNode, s2: String): Boolean {
    val raw = listNode.getTextInNode(s2).toString()
    return raw.contains("\n\n") || raw.contains("\r\n\r\n")
}

private fun buildTableBlock(
    node: ASTNode,
    s2: String,
    linkMap: LinkMap,
    formulas: List<String>,
    options: DisplayOptions,
    blockId: String,
    s1Span: SourceSpan,
    depRevision: Long,
): List<DocumentBlock> {
    if (astContainsHtmlTag(node)) {
        return adaptHtmlScopeToBlocks(s2, listOf(node), linkMap, formulas, options.htmlEnabled, s1Span, blockId, depRevision)
    }
    val sepNode = node.children.firstOrNull { it.type == GFMTokenTypes.TABLE_SEPARATOR }
    val alignments = sepNode?.getTextInNode(s2)?.toString()
        ?.trim()?.trim('|')?.split('|')
        ?.map { spec ->
            val t = spec.trim()
            val left = t.startsWith(':')
            val right = t.endsWith(':')
            when {
                left && right -> TextAlignKind.CENTER
                right -> TextAlignKind.END
                else -> TextAlignKind.START
            }
        }.orEmpty()
    val rows = ArrayList<TableRowModel>()
    for (child in node.children) {
        if (child.type != GFMElementTypes.HEADER && child.type != GFMElementTypes.ROW) continue
        val isHeader = child.type == GFMElementTypes.HEADER
        val cellNodes = child.children.filter { it.type == GFMTokenTypes.CELL }
        val cells = cellNodes.mapIndexed { colIdx, cell ->
            val inlines = trimInlineEdgeSpaces(buildInlineNodesFromAst(cell, s2, linkMap, formulas, softBreakIsLineBreak = false))
            TableCellModel(inlines, alignments.getOrNull(colIdx), isHeader)
        }
        rows += TableRowModel(cells, isHeader)
    }
    val aligns = rows.firstOrNull()?.cells?.map { it.align }.orEmpty()
    return listOf(DocumentBlock.Table(blockId, alignments.ifEmpty { aligns }, rows, s1Span, depRevision))
}
