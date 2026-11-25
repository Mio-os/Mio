package com.mine.mio.feature.chat.message.document

private sealed interface ImageSegment {
    class Text(val nodes: List<InlineNode>) : ImageSegment
    class Image(val node: InlineNode.InlineImage) : ImageSegment
}

// Both Markdown and authorized HTML contexts turn mixed images into real image
// blocks. Text keeps its inline styles, exact source spans and original order.
internal fun splitInlineImageBlocks(blocks: List<DocumentBlock>, sourceMap: PiecewiseIntervalMap): List<DocumentBlock> =
    blocks.flatMap { block ->
        val inlines = when (block) {
            is DocumentBlock.Paragraph -> block.inlines
            is DocumentBlock.Heading -> block.inlines
            else -> null
        }
        if (inlines != null) splitImageParagraph(block, inlines, sourceMap) else listOf(when (block) {
            is DocumentBlock.ListBlock -> block.copy(items = block.items.map { it.copy(blocks = splitInlineImageBlocks(it.blocks, sourceMap)) })
            is DocumentBlock.Blockquote -> block.copy(children = splitInlineImageBlocks(block.children, sourceMap))
            is DocumentBlock.StyledContainer -> block.copy(children = splitInlineImageBlocks(block.children, sourceMap))
            is DocumentBlock.Details -> block.copy(children = splitInlineImageBlocks(block.children, sourceMap))
            else -> block
        })
    }

private fun splitImageParagraph(block: DocumentBlock, inlines: List<InlineNode>, sourceMap: PiecewiseIntervalMap): List<DocumentBlock> {
    val segments = mutableListOf<ImageSegment>()
    var run = mutableListOf<InlineNode>()
    fun flush() { if (run.isNotEmpty()) { segments += ImageSegment.Text(run); run = mutableListOf() } }
    fun visit(nodes: List<InlineNode>, wrap: (InlineNode) -> InlineNode) {
        for (node in nodes) when (node) {
            is InlineNode.InlineImage -> if (node.src.isNotBlank()) { flush(); segments += ImageSegment.Image(node) } else run += wrap(node)
            is InlineNode.Strong -> visit(node.children) { wrap(InlineNode.Strong(listOf(it))) }
            is InlineNode.Emphasis -> visit(node.children) { wrap(InlineNode.Emphasis(listOf(it))) }
            is InlineNode.Strikethrough -> visit(node.children) { wrap(InlineNode.Strikethrough(listOf(it))) }
            is InlineNode.Link -> visit(node.children) { wrap(InlineNode.Link(node.href, listOf(it))) }
            is InlineNode.StyledSpan -> visit(node.children) { wrap(InlineNode.StyledSpan(node.style, listOf(it))) }
            else -> run += wrap(node)
        }
    }
    visit(inlines) { it }; flush()
    if (segments.none { it is ImageSegment.Image }) return listOf(block)
    return segments.mapIndexedNotNull { index, segment ->
        val id = if (index == 0) block.blockId else "${block.blockId}:image-segment:$index"
        when (segment) {
            is ImageSegment.Image -> {
                val source = segment.node.s2Span.takeUnless { it.isEmpty }?.let { sourceMap.mapBackward(it).span } ?: block.s1Span
                DocumentBlock.ImageBlock(id, segment.node.src, segment.node.alt, source, block.blockDependencyRevision)
            }
            is ImageSegment.Text -> if (inlinesSelectionText(segment.nodes).isBlank()) null else when (block) {
                is DocumentBlock.Paragraph -> block.copy(blockId = id, inlines = segment.nodes, s1Span = imageTextSource(segment.nodes, sourceMap) ?: block.s1Span)
                is DocumentBlock.Heading -> block.copy(blockId = id, inlines = segment.nodes, s1Span = imageTextSource(segment.nodes, sourceMap) ?: block.s1Span)
                else -> error("Only inline blocks reach image splitting")
            }
        }
    }
}

private fun imageTextSource(nodes: List<InlineNode>, sourceMap: PiecewiseIntervalMap): SourceSpan? {
    val spans = mutableListOf<SourceSpan>()
    fun visit(values: List<InlineNode>) {
        for (node in values) when (node) {
            is InlineNode.Text -> spans += node.s2Span
            is InlineNode.CodeSpan -> spans += node.s2Span
            is InlineNode.InlineMath -> spans += node.s2Span
            is InlineNode.Strong -> visit(node.children)
            is InlineNode.Emphasis -> visit(node.children)
            is InlineNode.Strikethrough -> visit(node.children)
            is InlineNode.Link -> visit(node.children)
            is InlineNode.StyledSpan -> visit(node.children)
            else -> Unit
        }
    }
    visit(nodes)
    return spans.filterNot { it.isEmpty }.takeIf { it.isNotEmpty() }
        ?.let { sourceMap.mapBackward(SourceSpan(it.minOf { span -> span.start }, it.maxOf { span -> span.end })).span }
}
