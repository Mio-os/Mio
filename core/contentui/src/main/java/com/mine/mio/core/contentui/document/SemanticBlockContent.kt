package com.mine.mio.core.contentui.document

/** Rendering dependencies exclude source coordinates, slot IDs and derived ordinals. */
internal fun sameSemanticContent(a: DocumentBlock, b: DocumentBlock): Boolean {
    if (a === b) return true
    if (a::class != b::class) return false
    return when (a) {
        is DocumentBlock.Paragraph -> (b as DocumentBlock.Paragraph).let {
            a.style == it.style && a.textAlign == it.textAlign && sameInlines(a.inlines, it.inlines) }
        is DocumentBlock.Heading -> (b as DocumentBlock.Heading).let {
            a.level == it.level && a.style == it.style && a.textAlign == it.textAlign && sameInlines(a.inlines, it.inlines) }
        is DocumentBlock.CodeFence -> (b as DocumentBlock.CodeFence).let {
            a.language == it.language && a.code == it.code && a.closed == it.closed && a.rawCode == it.rawCode }
        is DocumentBlock.ListBlock -> (b as DocumentBlock.ListBlock).let {
            a.ordered == it.ordered && a.startNumber == it.startNumber && a.tight == it.tight &&
                sameLists(a.items, it.items) { x, y -> x.ordinal == y.ordinal && sameBlocks(x.blocks, y.blocks) } }
        is DocumentBlock.Table -> (b as DocumentBlock.Table).let {
            a.alignments == it.alignments && sameLists(a.rows, it.rows) { x, y ->
                x.isHeader == y.isHeader && sameLists(x.cells, y.cells) { c, d ->
                    c.isHeader == d.isHeader && c.align == d.align && sameInlines(c.inlines, d.inlines) } } }
        is DocumentBlock.Blockquote -> sameBlocks(a.children, (b as DocumentBlock.Blockquote).children)
        is DocumentBlock.Details -> (b as DocumentBlock.Details).let {
            a.openByDefault == it.openByDefault && sameInlines(a.summary, it.summary) && sameBlocks(a.children, it.children) }
        is DocumentBlock.StyledContainer -> (b as DocumentBlock.StyledContainer).let {
            a.tagName == it.tagName && a.style == it.style && a.textAlign == it.textAlign && sameBlocks(a.children, it.children) }
        is DocumentBlock.MathBlock -> a.latex == (b as DocumentBlock.MathBlock).latex
        is DocumentBlock.ImageBlock -> (b as DocumentBlock.ImageBlock).let { a.src == it.src && a.alt == it.alt }
        is DocumentBlock.SvgBlock -> a.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0) ==
            (b as DocumentBlock.SvgBlock).copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0)
        is DocumentBlock.ThematicBreak -> true
    }
}

private fun sameBlocks(a: List<DocumentBlock>, b: List<DocumentBlock>) = sameLists(a, b, ::sameSemanticContent)
private inline fun <T> sameLists(a: List<T>, b: List<T>, same: (T, T) -> Boolean): Boolean =
    a === b || (a.size == b.size && a.indices.all { a[it] === b[it] || same(a[it], b[it]) })

private fun sameInlines(a: List<InlineNode>, b: List<InlineNode>): Boolean = sameLists(a, b) { x, y ->
    if (x::class != y::class) false else when (x) {
        is InlineNode.Text -> x.value == (y as InlineNode.Text).value && x.sourceRelation == y.sourceRelation
        is InlineNode.LineBreak -> x == y
        is InlineNode.CodeSpan -> x.code == (y as InlineNode.CodeSpan).code
        is InlineNode.InlineMath -> x.latex == (y as InlineNode.InlineMath).latex
        is InlineNode.InlineImage -> x == y
        is InlineNode.Strong -> sameInlines(x.children, (y as InlineNode.Strong).children)
        is InlineNode.Emphasis -> sameInlines(x.children, (y as InlineNode.Emphasis).children)
        is InlineNode.Strikethrough -> sameInlines(x.children, (y as InlineNode.Strikethrough).children)
        is InlineNode.Link -> (y as InlineNode.Link).let { x.href == it.href && sameInlines(x.children, it.children) }
        is InlineNode.StyledSpan -> (y as InlineNode.StyledSpan).let { x.style == it.style && sameInlines(x.children, it.children) }
    }
}
