package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode

private const val MaxSingleLeafChars = 2_048
private const val MaxSingleLeafInlineNodes = 128
private const val MinStandaloneListItems = 3

private class FlattenedBlockResult(
    val entries: List<FlattenedProseEntry>,
    val totalChars: Int,
    val maxListDepth: Int,
    val maxQuoteDepth: Int,
)

private class QuoteIdGenerator {
    private var nextId = 0
    fun next(): Int = ++nextId
}

/**
 * Groups consecutive clean prose blocks — including deeply nested lists (clamped at [MaxListIndentDepth]),
 * multi-level nested blockquotes, and rich paragraphs/headings/lists/quotes containing clickable links —
 * into bounded, deeply immutable [MarkdownRenderSegment.ProseRun] batches capped at [MaxProseRunBlocks]
 * blocks, [MaxProseRunLeafEntries] flattened leaf entries, and [MaxProseRunChars] characters per run.
 */
fun batchSettledMarkdownBlocks(
    blocks: List<StableMarkdownBlock>,
    htmlEnabled: Boolean,
): List<MarkdownRenderSegment> {
    if (blocks.isEmpty()) return emptyList()
    val result = ArrayList<MarkdownRenderSegment>(blocks.size)
    val runBlocks = ArrayList<StableMarkdownBlock>(MaxProseRunBlocks)
    val runEntries = ArrayList<FlattenedProseEntry>(MaxProseRunLeafEntries)
    val quoteIds = QuoteIdGenerator()
    var runStart = -1
    var runChars = 0
    var runMaxListDepth = 0
    var runMaxQuoteDepth = 0

    fun flushRun() {
        if (runBlocks.isEmpty()) return
        val firstBlock = runBlocks[0].block
        val batchStandalone = runBlocks.size == 1 && (
            runEntries.size >= MinStandaloneListItems ||
                (firstBlock is DocumentBlock.ListBlock && runMaxListDepth >= 1) ||
                (firstBlock is DocumentBlock.Blockquote && (runEntries.size >= 2 || runMaxQuoteDepth >= 2))
            )
        if (runBlocks.size >= 2 || batchStandalone) {
            result.add(
                MarkdownRenderSegment.ProseRun(
                    startIndex = runStart,
                    blocks = runBlocks.toList(),
                    chunkIndex = 0,
                    entries = runEntries.toList(),
                ),
            )
        } else {
            result.add(MarkdownRenderSegment.Single(runStart, runBlocks[0]))
        }
        runBlocks.clear()
        runEntries.clear()
        runStart = -1
        runChars = 0
        runMaxListDepth = 0
        runMaxQuoteDepth = 0
    }

    for (index in blocks.indices) {
        val stable = blocks[index]
        val flattened = flattenProseBlock(stable, index, htmlEnabled, quoteIds)
        if (flattened == null || flattened.entries.isEmpty()) {
            flushRun()
            result.add(MarkdownRenderSegment.Single(index, stable))
            continue
        }

        // Single huge prose container exceeding caps:
        // - Giant Blockquote falls back cleanly to Single so its vertical quote bar never snaps with a 12dp gap;
        // - Giant ListBlock splits cleanly into bounded ProseRun chunks (<= 24 entries, <= 1,600 chars).
        if (flattened.entries.size > MaxProseRunLeafEntries || flattened.totalChars > MaxProseRunChars) {
            flushRun()
            if (stable.block is DocumentBlock.Blockquote) {
                result.add(MarkdownRenderSegment.Single(index, stable))
            } else {
                emitSplitProseChunks(stable, index, flattened.entries, result)
            }
            continue
        }

        val exceedsCap = runBlocks.isNotEmpty() && (
            runBlocks.size >= MaxProseRunBlocks ||
                runEntries.size + flattened.entries.size > MaxProseRunLeafEntries ||
                runChars + flattened.totalChars > MaxProseRunChars
            )
        if (exceedsCap) flushRun()

        if (runBlocks.isEmpty()) {
            runStart = index
            runEntries.addAll(flattened.entries)
        } else {
            val first = flattened.entries[0].copySpacing(nextGapBeforeDp = UseOuterBlockGapDp)
            runEntries.add(first)
            for (i in 1 until flattened.entries.size) runEntries.add(flattened.entries[i])
        }
        runBlocks.add(stable)
        runChars += flattened.totalChars
        if (flattened.maxListDepth > runMaxListDepth) runMaxListDepth = flattened.maxListDepth
        if (flattened.maxQuoteDepth > runMaxQuoteDepth) runMaxQuoteDepth = flattened.maxQuoteDepth
    }
    flushRun()
    return result
}

private fun emitSplitProseChunks(
    stable: StableMarkdownBlock,
    blockIndex: Int,
    entries: List<FlattenedProseEntry>,
    out: MutableList<MarkdownRenderSegment>,
) {
    val chunk = ArrayList<FlattenedProseEntry>(MaxProseRunLeafEntries)
    var chunkChars = 0
    var chunkIdx = 0

    fun flushChunk() {
        if (chunk.isEmpty()) return
        out.add(
            MarkdownRenderSegment.ProseRun(
                startIndex = blockIndex,
                blocks = listOf(stable),
                chunkIndex = chunkIdx++,
                entries = chunk.toList(),
            ),
        )
        chunk.clear()
        chunkChars = 0
    }

    for (entry in entries) {
        val wouldOverflow = chunk.isNotEmpty() &&
            (chunk.size >= MaxProseRunLeafEntries || chunkChars + entry.charCount > MaxProseRunChars)
        if (wouldOverflow) flushChunk()
        val normalized = if (chunk.isEmpty()) entry.copySpacing(nextGapBeforeDp = 0f) else entry
        chunk.add(normalized)
        chunkChars += entry.charCount
    }
    flushChunk()
}

internal fun flattenProseBlocks(
    blocks: List<StableMarkdownBlock>,
    htmlEnabled: Boolean,
): List<FlattenedProseEntry> {
    if (blocks.isEmpty()) return emptyList()
    val out = ArrayList<FlattenedProseEntry>(blocks.size * 2)
    val quoteIds = QuoteIdGenerator()
    for (i in blocks.indices) {
        val flattened = flattenProseBlock(blocks[i], i, htmlEnabled, quoteIds) ?: continue
        if (flattened.entries.isEmpty()) continue
        if (out.isEmpty()) {
            out.addAll(flattened.entries)
        } else {
            out.add(flattened.entries[0].copySpacing(nextGapBeforeDp = UseOuterBlockGapDp))
            for (j in 1 until flattened.entries.size) out.add(flattened.entries[j])
        }
    }
    return out
}

internal fun eligibleProseCharCount(block: DocumentBlock, htmlEnabled: Boolean): Int? {
    val stub = StableMarkdownBlock(signature = block.blockId, block = block, stableKey = block.blockId)
    return flattenProseBlock(stub, 0, htmlEnabled, QuoteIdGenerator())?.totalChars
}

private fun flattenProseBlock(
    stable: StableMarkdownBlock,
    sourceBlockIndex: Int,
    htmlEnabled: Boolean,
    quoteIds: QuoteIdGenerator,
): FlattenedBlockResult? {
    val entries = ArrayList<FlattenedProseEntry>(4)
    val signatures = stable.inlineSignatures
    var totalChars = 0
    var maxListDepth = 0
    var maxQuoteDepth = 0

    fun walkBlock(
        block: DocumentBlock,
        quoteDepth: Int,
        listLevel: Int,
        quoteBars: FloatArray,
        quoteBarIds: IntArray,
        quoteBarListDepths: IntArray,
        startDp: Float,
        ancestorBullets: List<String>,
        gapBeforeDp: Float,
        pendingBullet: String?,
        inContainer: Boolean,
    ): Boolean {
        when (block) {
            is DocumentBlock.ThematicBreak -> {
                if (pendingBullet != null) return false
                entries.add(
                    FlattenedProseEntry.Divider(
                        gapBeforeDp = gapBeforeDp,
                        quoteDepth = quoteDepth,
                        listDepth = listLevel.coerceAtMost(MaxListIndentDepth),
                        quoteBarLevelsDp = quoteBars,
                        quoteBarIds = quoteBarIds,
                        quoteBarListDepths = quoteBarListDepths,
                        contentStartDp = startDp,
                        ancestorBullets = ancestorBullets,
                        sourceBlockIndex = sourceBlockIndex,
                    ),
                )
                return true
            }
            is DocumentBlock.Paragraph -> {
                val stats = eligibleInlineStats(block.inlines, block.style != null || block.textAlign != null, htmlEnabled)
                    ?: return false
                entries.add(
                    FlattenedProseEntry.Text(
                        inlines = block.inlines,
                        bullet = pendingBullet,
                        charCount = stats.chars,
                        gapBeforeDp = gapBeforeDp,
                        quoteDepth = quoteDepth,
                        listDepth = listLevel.coerceAtMost(MaxListIndentDepth),
                        quoteBarLevelsDp = quoteBars,
                        quoteBarIds = quoteBarIds,
                        quoteBarListDepths = quoteBarListDepths,
                        contentStartDp = startDp,
                        ancestorBullets = ancestorBullets,
                        hasLinks = stats.hasLinks,
                        inlineSignatures = signatures,
                        fullWidthBlock = inContainer,
                        sourceBlockIndex = sourceBlockIndex,
                    ),
                )
                totalChars += stats.chars
                return true
            }
            is DocumentBlock.Heading -> {
                val stats = eligibleInlineStats(block.inlines, block.style != null || block.textAlign != null, htmlEnabled)
                    ?: return false
                entries.add(
                    FlattenedProseEntry.Heading(
                        level = block.level,
                        inlines = block.inlines,
                        bullet = pendingBullet,
                        charCount = stats.chars,
                        gapBeforeDp = gapBeforeDp,
                        quoteDepth = quoteDepth,
                        listDepth = listLevel.coerceAtMost(MaxListIndentDepth),
                        quoteBarLevelsDp = quoteBars,
                        quoteBarIds = quoteBarIds,
                        quoteBarListDepths = quoteBarListDepths,
                        contentStartDp = startDp,
                        ancestorBullets = ancestorBullets,
                        hasLinks = stats.hasLinks,
                        inlineSignatures = signatures,
                        fullWidthBlock = inContainer,
                        sourceBlockIndex = sourceBlockIndex,
                    ),
                )
                totalChars += stats.chars
                return true
            }
            is DocumentBlock.Blockquote -> {
                if (block.children.isEmpty() || pendingBullet != null) return false
                val nextQuoteDepth = (quoteDepth + 1).coerceAtMost(MaxQuoteIndentDepth)
                if (nextQuoteDepth > maxQuoteDepth) maxQuoteDepth = nextQuoteDepth
                val addIndent = quoteDepth < MaxQuoteIndentDepth
                val nextBars = if (addIndent) quoteBars + startDp else quoteBars
                val nextBarIds = if (addIndent) quoteBarIds + quoteIds.next() else quoteBarIds
                val nextBarListDepths = if (addIndent) quoteBarListDepths + ancestorBullets.size else quoteBarListDepths
                val nextStart = if (addIndent) startDp + ProseQuoteContentInsetDp else startDp
                for (cIdx in block.children.indices) {
                    val childGap = if (cIdx == 0) gapBeforeDp else ProseBlockGapDp
                    if (!walkBlock(block.children[cIdx], nextQuoteDepth, listLevel, nextBars, nextBarIds, nextBarListDepths, nextStart, ancestorBullets, childGap, null, true)) {
                        return false
                    }
                }
                return true
            }
            is DocumentBlock.ListBlock -> {
                if (block.items.isEmpty() || pendingBullet != null) return false
                val clampedDepth = listLevel.coerceAtMost(MaxListIndentDepth)
                if (clampedDepth > maxListDepth) maxListDepth = clampedDepth
                val itemGap = if (block.tight) ProseTightListGapDp else ProseBlockGapDp
                val listStartEntryIdx = entries.size
                for (itemIdx in block.items.indices) {
                    val item = block.items[itemIdx]
                    if (item.blocks.isEmpty()) return false
                    // Non-text first child in a list item (e.g. `- - nested`, `1. ---`, `1. > quoted`)
                    // falls back cleanly to native MarkdownListBlock so bullets never drop or collide.
                    val firstChild = item.blocks[0]
                    if (firstChild !is DocumentBlock.Paragraph && firstChild !is DocumentBlock.Heading) {
                        return false
                    }
                    val bullet = if (block.ordered) "${item.ordinal ?: (block.startNumber + itemIdx)}. " else "• "
                    val itemStartEntryIdx = entries.size
                    val nextAncestorBullets = if (listLevel < MaxListIndentDepth) ancestorBullets + bullet else ancestorBullets
                    for (bIdx in item.blocks.indices) {
                        val child = item.blocks[bIdx]
                        val isFirstInItem = bIdx == 0
                        val childGap = if (itemIdx == 0 && isFirstInItem) gapBeforeDp else itemGap
                        val ok = when (child) {
                            is DocumentBlock.ListBlock -> walkBlock(
                                child, quoteDepth, listLevel + 1, quoteBars, quoteBarIds, quoteBarListDepths, startDp, nextAncestorBullets, childGap, null, true,
                            )
                            else -> walkBlock(
                                child, quoteDepth, listLevel, quoteBars, quoteBarIds, quoteBarListDepths,
                                startDp,
                                if (isFirstInItem) ancestorBullets else nextAncestorBullets,
                                childGap,
                                if (isFirstInItem) bullet else null,
                                true,
                            )
                        }
                        if (!ok) return false
                    }
                    if (entries.size > itemStartEntryIdx) {
                        val firstItem = entries[itemStartEntryIdx]
                        entries[itemStartEntryIdx] = firstItem.copySpacing(nextExtraTopPadDp = firstItem.extraTopPadDp + ProseListItemVerticalPadDp)
                        val lastIdx = entries.lastIndex
                        val lastItem = entries[lastIdx]
                        entries[lastIdx] = lastItem.copySpacing(nextExtraBottomPadDp = lastItem.extraBottomPadDp + ProseListItemVerticalPadDp)
                    }
                }
                if (entries.size > listStartEntryIdx) {
                    val firstList = entries[listStartEntryIdx]
                    entries[listStartEntryIdx] = firstList.copySpacing(nextExtraTopPadDp = firstList.extraTopPadDp + ProseListVerticalPadDp)
                    val lastIdx = entries.lastIndex
                    val lastList = entries[lastIdx]
                    entries[lastIdx] = lastList.copySpacing(nextExtraBottomPadDp = lastList.extraBottomPadDp + ProseListVerticalPadDp)
                }
                return true
            }
            // Non-prose blocks always fall back cleanly to MarkdownRenderSegment.Single.
            is DocumentBlock.CodeFence,
            is DocumentBlock.Table,
            is DocumentBlock.MathBlock,
            is DocumentBlock.ImageBlock,
            is DocumentBlock.SvgBlock,
            is DocumentBlock.Details,
            is DocumentBlock.StyledContainer,
            -> return false
        }
    }

    val ok = walkBlock(stable.block, 0, 0, EmptyFloatArray, EmptyIntArray, EmptyIntArray, 0f, emptyList(), 0f, null, false)
    if (!ok || entries.isEmpty()) return null
    return FlattenedBlockResult(entries, totalChars, maxListDepth, maxQuoteDepth)
}

private data class InlineStats(val chars: Int, val hasLinks: Boolean)

private fun eligibleInlineStats(
    nodes: List<InlineNode>,
    hasHtmlBlockStyle: Boolean,
    htmlEnabled: Boolean,
): InlineStats? {
    if (nodes.isEmpty()) return null
    if (htmlEnabled && hasHtmlBlockStyle) return null
    var count = 0
    var chars = 0
    var hasLinks = false

    fun walk(list: List<InlineNode>): Boolean {
        for (node in list) {
            count++
            if (count > MaxSingleLeafInlineNodes) return false
            when (node) {
                is InlineNode.Text -> chars += node.value.length
                is InlineNode.CodeSpan -> chars += node.code.length
                is InlineNode.LineBreak -> chars += 1
                is InlineNode.Strong -> if (!walk(node.children)) return false
                is InlineNode.Emphasis -> if (!walk(node.children)) return false
                is InlineNode.Strikethrough -> if (!walk(node.children)) return false
                is InlineNode.StyledSpan -> if (!walk(node.children)) return false
                is InlineNode.Link -> {
                    if (node.href.isNotEmpty()) hasLinks = true
                    if (!walk(node.children)) return false
                }
                is InlineNode.InlineImage, is InlineNode.InlineMath -> return false
            }
            if (chars > MaxSingleLeafChars) return false
        }
        return true
    }
    if (!walk(nodes) || chars == 0) return null
    return InlineStats(chars = chars, hasLinks = hasLinks)
}
