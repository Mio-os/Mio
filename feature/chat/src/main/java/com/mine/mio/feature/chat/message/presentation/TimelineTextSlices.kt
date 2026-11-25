package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.InlineNode
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.document.SpanRelation

internal const val TimelineTextUnit = 2048

/** Bounds text through noninteractive wrappers; source atoms and Details owners stay intact. */
internal fun boundedTimelineRows(row: ChatRow): List<ChatRow> {
    val payload = row.payload
    val pieces = when (payload) {
        is RowPayload.PlainTextPayload -> splitPlain(row, payload)
        is RowPayload.DocumentBlockPayload -> TimelineBlockSlices(payload).split(payload.block).map { slice ->
            row.copy(key = row.key.copy(subSlotId = row.key.subSlotId + slice.suffix), s1Span = slice.block.s1Span,
                payload = payload.copy(block = slice.block))
        }
        else -> listOf(row)
    }
    return pieces.mapIndexed { index, piece -> piece.copy(decoration = piece.decoration.copy(
        isFirstInSurface = row.decoration.isFirstInSurface && index == 0,
        isLastInSurface = row.decoration.isLastInSurface && index == pieces.lastIndex,
    )) }
}

private data class BlockSlice(val block: DocumentBlock, val suffix: String = "")

private class TimelineBlockSlices(private val payload: RowPayload.DocumentBlockPayload) {
    fun split(block: DocumentBlock): List<BlockSlice> = when (block) {
        is DocumentBlock.Paragraph -> paragraph(block)
        is DocumentBlock.ListBlock -> block.items.flatMapIndexed { index, item ->
            val fragments = children(item.blocks)
            if (fragments.isEmpty()) listOf(BlockSlice(block.copy(items = listOf(item)), "/item:${item.blockId}"))
            else fragments.mapIndexed { part, slice ->
                val ordinal = item.ordinal ?: block.startNumber + index
                val piece = item.copy(blocks = listOf(slice.block), s1Span = slice.block.s1Span,
                    isContinuation = item.isContinuation || part > 0)
                BlockSlice(block.copy(items = listOf(piece), startNumber = ordinal, s1Span = piece.s1Span),
                    "/item:${item.blockId}" + slice.suffix)
            }
        }
        is DocumentBlock.Blockquote -> children(block.children).map { slice ->
            BlockSlice(block.copy(children = listOf(slice.block), s1Span = slice.block.s1Span), slice.suffix)
        }.ifEmpty { listOf(BlockSlice(block)) }
        is DocumentBlock.StyledContainer -> children(block.children).map { slice ->
            BlockSlice(block.copy(children = listOf(slice.block), s1Span = slice.block.s1Span), slice.suffix)
        }.ifEmpty { listOf(BlockSlice(block)) }
        // Interactive Details must retain one expansion owner. Tables/code own bounded renderers.
        else -> listOf(BlockSlice(block))
    }

    private fun children(blocks: List<DocumentBlock>): List<BlockSlice> = blocks.flatMapIndexed { index, child ->
        split(child).map { slice ->
            val path = if (index == 0) "" else "/block:${child.blockId}"
            slice.copy(suffix = path + slice.suffix)
        }
    }

    private fun paragraph(block: DocumentBlock.Paragraph): List<BlockSlice> {
        val slices = InlineSlices().split(block.inlines)
        if (slices.size <= 1) return listOf(BlockSlice(block))
        return slices.mapIndexed { index, nodes ->
            val spans = inlineSourceSpans(nodes)
            val s2 = spans.takeIf { it.isNotEmpty() }?.let {
                SourceSpan(it.minOf { span -> span.start }, it.maxOf { span -> span.end })
            }
            val s1 = if (s2 != null && payload.document != null) payload.document.sourceMap.s2ToS1(s2).span else block.s1Span
            BlockSlice(block.copy(inlines = nodes, s1Span = s1),
                if (index == 0) "" else "/continuation:text:${s2?.start ?: index}")
        }
    }
}

private fun splitPlain(row: ChatRow, payload: RowPayload.PlainTextPayload): List<ChatRow> {
    if (payload.text.length <= TimelineTextUnit) return listOf(row)
    check(row.s1Span.length == payload.text.length)
    val out = ArrayList<ChatRow>()
    var start = 0
    while (start < payload.text.length) {
        val end = naturalEnd(payload.text, start, TimelineTextUnit)
        out += row.copy(key = row.key.copy(subSlotId = if (start == 0) row.key.subSlotId else "${row.key.subSlotId}/continuation:text:$start"),
            s1Span = SourceSpan(row.s1Span.start + start, row.s1Span.start + end),
            payload = RowPayload.PlainTextPayload(payload.text.substring(start, end)))
        start = end
    }
    return out
}

private class InlineSlices {
    private val chunks = mutableListOf<List<InlineNode>>()
    private var active = mutableListOf<InlineNode>()
    private var used = 0

    fun split(nodes: List<InlineNode>): List<List<InlineNode>> {
        nodes.forEach { walk(it) { node -> node } }
        flush()
        val result = mutableListOf<List<InlineNode>>()
        for (chunk in chunks) {
            if (result.isNotEmpty() && inlineSourceSpans(chunk).isEmpty()) result[result.lastIndex] = result.last() + chunk
            else result += chunk
        }
        return result
    }

    private fun flush() {
        if (active.isNotEmpty()) chunks += active
        active = mutableListOf()
        used = 0
    }

    private fun atom(node: InlineNode, length: Int, wrap: (InlineNode) -> InlineNode) {
        if (used > 0 && used + length > TimelineTextUnit) flush()
        active += wrap(node)
        used += length
    }

    private fun walk(node: InlineNode, wrap: (InlineNode) -> InlineNode) {
        fun children(nodes: List<InlineNode>, decorate: (InlineNode) -> InlineNode) {
            nodes.forEach { walk(it) { leaf -> wrap(decorate(leaf)) } }
        }
        when (node) {
            is InlineNode.Strong -> children(node.children) { InlineNode.Strong(listOf(it)) }
            is InlineNode.Emphasis -> children(node.children) { InlineNode.Emphasis(listOf(it)) }
            is InlineNode.Strikethrough -> children(node.children) { InlineNode.Strikethrough(listOf(it)) }
            is InlineNode.Link -> children(node.children) { InlineNode.Link(node.href, listOf(it)) }
            is InlineNode.StyledSpan -> children(node.children) { InlineNode.StyledSpan(node.style, listOf(it)) }
            is InlineNode.Text -> {
                if (node.sourceRelation != SpanRelation.IDENTITY || node.s2Span.length != node.value.length) {
                    atom(node, node.value.length, wrap)
                    return
                }
                var start = 0
                while (start < node.value.length) {
                    if (used >= TimelineTextUnit) flush()
                    val end = naturalEnd(node.value, start, TimelineTextUnit - used)
                    atom(node.copy(value = node.value.substring(start, end),
                        s2Span = SourceSpan(node.s2Span.start + start, node.s2Span.start + end)), end - start, wrap)
                    start = end
                }
            }
            is InlineNode.InlineMath -> atom(node, node.latex.length + 2, wrap)
            is InlineNode.CodeSpan -> atom(node, node.code.length, wrap)
            is InlineNode.InlineImage -> atom(node, node.alt.length, wrap)
            is InlineNode.LineBreak -> atom(node, 1, wrap)
        }
    }
}

private fun naturalEnd(text: String, start: Int, budget: Int): Int {
    var end = (start + budget.coerceAtLeast(1)).coerceAtMost(text.length)
    if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
    if (end <= start) return start + Character.charCount(text.codePointAt(start))
    if (end < text.length) {
        val minimum = start + (end - start) / 2
        val boundary = (end - 1 downTo minimum).firstOrNull { text[it].isWhitespace() }
        if (boundary != null) end = boundary + 1
    }
    if (end < text.length && text[end - 1] == '\r' && text[end] == '\n') {
        end = if (end - 1 > start) end - 1 else (start + 2).coerceAtMost(text.length)
    }
    return end
}

private fun inlineSourceSpans(nodes: List<InlineNode>): List<SourceSpan> = buildList {
    fun collect(values: List<InlineNode>) {
        values.forEach { node -> when (node) {
            is InlineNode.Text -> if (!node.s2Span.isEmpty) add(node.s2Span)
            is InlineNode.CodeSpan -> if (!node.s2Span.isEmpty) add(node.s2Span)
            is InlineNode.InlineMath -> if (!node.s2Span.isEmpty) add(node.s2Span)
            is InlineNode.Strong -> collect(node.children)
            is InlineNode.Emphasis -> collect(node.children)
            is InlineNode.Strikethrough -> collect(node.children)
            is InlineNode.Link -> collect(node.children)
            is InlineNode.StyledSpan -> collect(node.children)
            else -> Unit
        } }
    }
    collect(nodes)
}
