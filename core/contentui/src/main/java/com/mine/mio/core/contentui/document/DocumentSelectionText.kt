package com.mine.mio.core.contentui.document


// 基于纯语义文档 ChatDocument 的完整选择复制文本投影（取代 DOM 版 wholeMarkdownSelectionText）：
// 完整保留代码块全文（绝不取 50 行预览）、表格单元格文本、列表前缀与原始公式源码（$/$$）。
internal fun documentSelectionText(doc: ChatDocument): String {
    if (!doc.options.markdownEnabled) return doc.s1Source
    val lines = ArrayList<String>(doc.blocks.size * 2)
    appendSelectionBlocks(doc.blocks, lines)
    return lines.joinToString("\n")
}

private fun appendSelectionBlocks(blocks: List<DocumentBlock>, out: MutableList<String>) {
    for (block in blocks) {
        when (block) {
            is DocumentBlock.Paragraph -> {
                inlinesSelectionText(block.inlines).takeIf { it.isNotBlank() }?.let(out::add)
            }
            is DocumentBlock.Heading -> {
                inlinesSelectionText(block.inlines).takeIf { it.isNotBlank() }?.let(out::add)
            }
            is DocumentBlock.CodeFence -> out += block.code
            is DocumentBlock.MathBlock -> out += "\$\$${block.latex}\$\$"
            is DocumentBlock.Table -> {
                for (row in block.rows) {
                    for (cell in row.cells) {
                        inlinesSelectionText(cell.inlines).takeIf { it.isNotBlank() }?.let(out::add)
                    }
                }
            }
            is DocumentBlock.ListBlock -> {
                block.items.forEachIndexed { idx, item ->
                    out += if (block.ordered) "${item.ordinal ?: (block.startNumber + idx)}. " else "• "
                    appendSelectionBlocks(item.blocks, out)
                }
            }
            is DocumentBlock.Blockquote -> appendSelectionBlocks(block.children, out)
            is DocumentBlock.Details -> {
                inlinesSelectionText(block.summary).takeIf { it.isNotBlank() }?.let(out::add)
                appendSelectionBlocks(block.children, out)
            }
            is DocumentBlock.StyledContainer -> appendSelectionBlocks(block.children, out)
            is DocumentBlock.ImageBlock,
            is DocumentBlock.SvgBlock,
            is DocumentBlock.ThematicBreak,
            -> Unit
        }
    }
}

fun inlinesSelectionText(inlines: List<InlineNode>): String = buildString {
    fun appendAll(list: List<InlineNode>) {
        for (node in list) when (node) {
            is InlineNode.Text -> append(node.value)
            is InlineNode.LineBreak -> append('\n')
            is InlineNode.CodeSpan -> append(node.code)
            is InlineNode.InlineMath -> append('$').append(node.latex).append('$')
            is InlineNode.InlineImage -> Unit
            is InlineNode.Strong -> appendAll(node.children)
            is InlineNode.Emphasis -> appendAll(node.children)
            is InlineNode.Strikethrough -> appendAll(node.children)
            is InlineNode.Link -> appendAll(node.children)
            is InlineNode.StyledSpan -> appendAll(node.children)
        }
    }
    appendAll(inlines)
}

// 为整篇文档的全部 CodeFence（含列表/引用/折叠卡/样式容器内嵌套块）分配唯一递增 codeOrdinal，消除嵌套 Mermaid 键碰撞。
internal fun assignDocumentCodeOrdinals(
    blocks: List<DocumentBlock>,
    startOrdinal: Int = 0,
): List<DocumentBlock> {
    var nextOrdinal = startOrdinal
    fun rewrite(list: List<DocumentBlock>): List<DocumentBlock> {
        val result = list.map { block -> when (block) {
            is DocumentBlock.CodeFence -> {
                val ord = nextOrdinal++
                if (block.codeOrdinal == ord) block else block.copy(codeOrdinal = ord)
            }
            is DocumentBlock.ListBlock -> {
                val items = block.items.map { item ->
                    val children = rewrite(item.blocks)
                    if (children === item.blocks) item else item.copy(blocks = children)
                }
                if (items.indices.all { items[it] === block.items[it] }) block else block.copy(items = items)
            }
            is DocumentBlock.Blockquote -> rewrite(block.children).let { if (it === block.children) block else block.copy(children = it) }
            is DocumentBlock.Details -> rewrite(block.children).let { if (it === block.children) block else block.copy(children = it) }
            is DocumentBlock.StyledContainer -> rewrite(block.children).let { if (it === block.children) block else block.copy(children = it) }
            else -> block
        } }
        return if (result.indices.all { result[it] === list[it] }) list else result
    }
    return rewrite(blocks)
}

// 构建真实分段 S2→S3 区间映射：原样文本片段保持 IDENTITY 精确偏移，语法分隔符记为本地跳过编辑，
// 虚拟分隔符（块间换行/列表符号）记为 VIRTUAL，绝不把整篇折成一个粗替换区间。
internal fun buildS2ToS3Map(blocks: List<DocumentBlock>, s2Length: Int, reuse: SelectionMapPreparation? = null): PiecewiseIntervalMap {
    val edits = ArrayList<IntervalEdit>()
    var s2Cursor = 0
    var s3Cursor = 0
    var hasEmittedLine = false
    val prefix = reuse?.reusablePrefix(blocks) ?: 0
    val checkpoints = ArrayList<SelectionMapPreparation.Checkpoint>(blocks.size)
    if (prefix > 0) {
        val checkpoint = reuse!!.checkpoints[prefix - 1]
        s2Cursor = checkpoint.s2; s3Cursor = checkpoint.s3; hasEmittedLine = checkpoint.emitted
        edits.addAll(reuse.edits.subList(0, checkpoint.edits))
        checkpoints.addAll(reuse.checkpoints.subList(0, prefix))
    }

    fun emitVirtual(len: Int) {
        if (len <= 0) return
        edits += IntervalEdit(SourceSpan(s2Cursor, s2Cursor), SourceSpan(s3Cursor, s3Cursor + len), SpanRelation.VIRTUAL)
        s3Cursor += len
    }

    fun emitGapTo(targetS2: Int) {
        val clamped = targetS2.coerceIn(s2Cursor, s2Length)
        if (clamped > s2Cursor) {
            edits += IntervalEdit(SourceSpan(s2Cursor, clamped), SourceSpan(s3Cursor, s3Cursor), SpanRelation.REPLACED)
            s2Cursor = clamped
        }
    }

    fun emitLineSep() {
        if (hasEmittedLine) emitVirtual(1)
        hasEmittedLine = true
    }

    fun emitMappedRange(sp: SourceSpan, outLen: Int, relation: SpanRelation = SpanRelation.IDENTITY) {
        if (outLen <= 0) return
        if (!sp.isEmpty && sp.start >= s2Cursor && sp.end <= s2Length) {
            emitGapTo(sp.start)
            if (sp.length == outLen && relation == SpanRelation.IDENTITY) {
                s2Cursor = sp.end
                s3Cursor += outLen
            } else {
                edits += IntervalEdit(sp, SourceSpan(s3Cursor, s3Cursor + outLen),
                    if (relation == SpanRelation.IDENTITY) SpanRelation.REPLACED else relation)
                s2Cursor = sp.end
                s3Cursor += outLen
            }
        } else {
            emitVirtual(outLen)
        }
    }

    fun walkInlines(inlines: List<InlineNode>) {
        for (node in inlines) when (node) {
            is InlineNode.Text -> emitMappedRange(node.s2Span, node.value.length, node.sourceRelation)
            is InlineNode.LineBreak -> emitVirtual(1)
            is InlineNode.CodeSpan -> emitMappedRange(node.s2Span, node.code.length)
            is InlineNode.InlineMath -> emitMappedRange(node.s2Span, node.latex.length + 2)
            is InlineNode.InlineImage -> Unit
            is InlineNode.Strong -> walkInlines(node.children)
            is InlineNode.Emphasis -> walkInlines(node.children)
            is InlineNode.Strikethrough -> walkInlines(node.children)
            is InlineNode.Link -> walkInlines(node.children)
            is InlineNode.StyledSpan -> walkInlines(node.children)
        }
    }

    fun walkBlocks(list: List<DocumentBlock>) {
        for (block in list) when (block) {
            is DocumentBlock.Paragraph -> if (inlinesSelectionText(block.inlines).isNotBlank()) { emitLineSep(); walkInlines(block.inlines) }
            is DocumentBlock.Heading -> if (inlinesSelectionText(block.inlines).isNotBlank()) { emitLineSep(); walkInlines(block.inlines) }
            is DocumentBlock.CodeFence -> { emitLineSep(); emitMappedRange(block.codeS2Span, block.code.length) }
            is DocumentBlock.MathBlock -> { emitLineSep(); emitMappedRange(block.s2Span, block.latex.length + 4) }
            is DocumentBlock.Table -> block.rows.forEach { r ->
                r.cells.forEach { c ->
                    if (inlinesSelectionText(c.inlines).isNotBlank()) { emitLineSep(); walkInlines(c.inlines) }
                }
            }
            is DocumentBlock.ListBlock -> block.items.forEachIndexed { idx, item ->
                emitLineSep()
                val prefix = if (block.ordered) "${item.ordinal ?: (block.startNumber + idx)}. " else "• "
                emitVirtual(prefix.length)
                walkBlocks(item.blocks)
            }
            is DocumentBlock.Blockquote -> walkBlocks(block.children)
            is DocumentBlock.Details -> {
                if (inlinesSelectionText(block.summary).isNotBlank()) { emitLineSep(); walkInlines(block.summary) }
                walkBlocks(block.children)
            }
            is DocumentBlock.StyledContainer -> walkBlocks(block.children)
            is DocumentBlock.ImageBlock, is DocumentBlock.SvgBlock, is DocumentBlock.ThematicBreak -> Unit
        }
    }

    for (index in prefix until blocks.size) {
        walkBlocks(listOf(blocks[index]))
        checkpoints += SelectionMapPreparation.Checkpoint(s2Cursor, s3Cursor, hasEmittedLine, edits.size)
    }
    reuse?.let { it.blocks = blocks; it.checkpoints = checkpoints; it.edits = edits.toList() }
    if (s2Cursor < s2Length) {
        edits += IntervalEdit(SourceSpan(s2Cursor, s2Length), SourceSpan(s3Cursor, s3Cursor), SpanRelation.REPLACED)
    }
    return PiecewiseIntervalMap(edits, s2Length, s3Cursor)
}
