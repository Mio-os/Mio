package com.mine.mio.core.contentui.document


// AST 尾段局部编译后的坐标平移与代码围栏计数纯函数（从 MarkdownIncrementalPrefix.kt 拆出以守 400 行提醒线）。

internal fun combinePrefixAndTailMap(
    prefixEdits: List<IntervalEdit>,
    prefixS1Len: Int,
    prefixS2Len: Int,
    tailMap: PiecewiseIntervalMap,
): PiecewiseIntervalMap {
    val allEdits = ArrayList<IntervalEdit>(prefixEdits.size + tailMap.edits.size).apply {
        addAll(prefixEdits)
        for (e in tailMap.edits) add(e.shifted(prefixS1Len, prefixS2Len))
    }
    return PiecewiseIntervalMap(allEdits, prefixS1Len + tailMap.fromLength, prefixS2Len + tailMap.toLength)
}

internal fun IntervalEdit.shifted(fromDelta: Int, toDelta: Int): IntervalEdit = IntervalEdit(
    from = SourceSpan(from.start + fromDelta, from.end + fromDelta),
    to = SourceSpan(to.start + toDelta, to.end + toDelta),
    relation = relation,
)

internal fun countCodeFences(blocks: List<DocumentBlock>): Int {
    var count = 0
    for (block in blocks) {
        count += when (block) {
            is DocumentBlock.CodeFence -> 1
            is DocumentBlock.ListBlock -> block.items.sumOf { countCodeFences(it.blocks) }
            is DocumentBlock.Blockquote -> countCodeFences(block.children)
            is DocumentBlock.Details -> countCodeFences(block.children)
            is DocumentBlock.StyledContainer -> countCodeFences(block.children)
            else -> 0
        }
    }
    return count
}

internal fun shiftBlocksSpans(blocks: List<DocumentBlock>, s1Delta: Int, s2Delta: Int): List<DocumentBlock> {
    if (s1Delta == 0 && s2Delta == 0) return blocks
    return blocks.map { shiftBlockSpans(it, s1Delta, s2Delta) }
}

private fun SourceSpan.shift(delta: Int): SourceSpan =
    if (delta == 0 || isEmpty) this else SourceSpan(start + delta, end + delta)

private fun shiftBlockSpans(block: DocumentBlock, s1Delta: Int, s2Delta: Int): DocumentBlock = when (block) {
    is DocumentBlock.Paragraph -> block.copy(
        inlines = shiftInlinesSpans(block.inlines, s2Delta),
        s1Span = block.s1Span.shift(s1Delta),
    )
    is DocumentBlock.Heading -> block.copy(
        inlines = shiftInlinesSpans(block.inlines, s2Delta),
        s1Span = block.s1Span.shift(s1Delta),
    )
    is DocumentBlock.CodeFence -> block.copy(
        s1Span = block.s1Span.shift(s1Delta),
        codeS2Span = block.codeS2Span.shift(s2Delta),
    )
    is DocumentBlock.ListBlock -> block.copy(
        items = block.items.map {
            it.copy(
                blocks = shiftBlocksSpans(it.blocks, s1Delta, s2Delta),
                s1Span = it.s1Span.shift(s1Delta),
            )
        },
        s1Span = block.s1Span.shift(s1Delta),
    )
    is DocumentBlock.Blockquote -> block.copy(
        children = shiftBlocksSpans(block.children, s1Delta, s2Delta),
        s1Span = block.s1Span.shift(s1Delta),
    )
    is DocumentBlock.Table -> block.copy(
        rows = block.rows.map { row ->
            row.copy(cells = row.cells.map { cell -> cell.copy(inlines = shiftInlinesSpans(cell.inlines, s2Delta)) })
        },
        s1Span = block.s1Span.shift(s1Delta),
    )
    is DocumentBlock.ThematicBreak -> block.copy(s1Span = block.s1Span.shift(s1Delta))
    is DocumentBlock.MathBlock -> block.copy(
        s1Span = block.s1Span.shift(s1Delta),
        s2Span = block.s2Span.shift(s2Delta),
    )
    is DocumentBlock.ImageBlock -> block.copy(s1Span = block.s1Span.shift(s1Delta))
    is DocumentBlock.SvgBlock -> block.copy(s1Span = block.s1Span.shift(s1Delta))
    is DocumentBlock.Details -> block.copy(
        summary = shiftInlinesSpans(block.summary, s2Delta),
        children = shiftBlocksSpans(block.children, s1Delta, s2Delta),
        s1Span = block.s1Span.shift(s1Delta),
    )
    is DocumentBlock.StyledContainer -> block.copy(
        children = shiftBlocksSpans(block.children, s1Delta, s2Delta),
        s1Span = block.s1Span.shift(s1Delta),
    )
}

internal fun shiftInlinesSpans(inlines: List<InlineNode>, s2Delta: Int): List<InlineNode> {
    if (s2Delta == 0 || inlines.isEmpty()) return inlines
    return inlines.map { node ->
        when (node) {
            is InlineNode.Text -> node.copy(s2Span = node.s2Span.shift(s2Delta))
            is InlineNode.CodeSpan -> node.copy(s2Span = node.s2Span.shift(s2Delta))
            is InlineNode.InlineMath -> node.copy(s2Span = node.s2Span.shift(s2Delta))
            is InlineNode.Strong -> node.copy(children = shiftInlinesSpans(node.children, s2Delta))
            is InlineNode.Emphasis -> node.copy(children = shiftInlinesSpans(node.children, s2Delta))
            is InlineNode.Strikethrough -> node.copy(children = shiftInlinesSpans(node.children, s2Delta))
            is InlineNode.Link -> node.copy(children = shiftInlinesSpans(node.children, s2Delta))
            is InlineNode.StyledSpan -> node.copy(children = shiftInlinesSpans(node.children, s2Delta))
            is InlineNode.LineBreak, is InlineNode.InlineImage -> node
        }
    }
}
