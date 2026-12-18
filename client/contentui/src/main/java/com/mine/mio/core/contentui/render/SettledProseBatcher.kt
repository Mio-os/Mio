package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode

private const val MaxProseRunBlocks = SettledProseChunkSize
private const val MaxProseRunChars = 1_600
private const val MaxSingleProseChars = 2_048
private const val MaxSingleProseInlineNodes = 128
private const val MinStandaloneListItems = 3

/**
 * Partition output for settled Markdown block rendering:
 * - [Single]: complex/interactive block (CodeFence, Table, Math, Image, Link paragraph, etc.) rendered by its native composable.
 * - [ProseRun]: consecutive pure-prose blocks batched into a single [Layout] node backed by [ParagraphLayoutCache].
 */
sealed interface MarkdownRenderSegment {
    data class Single(val index: Int, val block: StableMarkdownBlock) : MarkdownRenderSegment
    data class ProseRun(val startIndex: Int, val blocks: List<StableMarkdownBlock>) : MarkdownRenderSegment
}

/**
 * Groups consecutive clean prose blocks (Paragraph, Heading, ThematicBreak, simple flat ListBlock/Blockquote)
 * into bounded [MarkdownRenderSegment.ProseRun] batches so settled long replies avoid creating dozens of
 * nested Box/Row/Column/DisposableEffect nodes while preserving 100% exact heights and zero subcomposition.
 */
fun batchSettledMarkdownBlocks(
    blocks: List<StableMarkdownBlock>,
    htmlEnabled: Boolean,
): List<MarkdownRenderSegment> {
    if (blocks.isEmpty()) return emptyList()
    val result = ArrayList<MarkdownRenderSegment>(blocks.size)
    val run = ArrayList<StableMarkdownBlock>(MaxProseRunBlocks)
    var runStart = -1
    var runChars = 0

    fun flushRun() {
        if (run.isEmpty()) return
        val standaloneList = run.size == 1 &&
            ((run[0].block as? DocumentBlock.ListBlock)?.items?.size ?: 0) >= MinStandaloneListItems
        if (run.size >= 2 || standaloneList) {
            result.add(MarkdownRenderSegment.ProseRun(runStart, run.toList()))
        } else {
            result.add(MarkdownRenderSegment.Single(runStart, run[0]))
        }
        run.clear()
        runStart = -1
        runChars = 0
    }

    for (index in blocks.indices) {
        val stable = blocks[index]
        val chars = eligibleProseCharCount(stable.block, htmlEnabled)
        if (chars == null) {
            flushRun()
            result.add(MarkdownRenderSegment.Single(index, stable))
            continue
        }
        if (run.isNotEmpty() && (run.size >= MaxProseRunBlocks || runChars + chars > MaxProseRunChars)) {
            flushRun()
        }
        if (run.isEmpty()) runStart = index
        run.add(stable)
        runChars += chars
    }
    flushRun()
    return result
}

internal fun eligibleProseCharCount(block: DocumentBlock, htmlEnabled: Boolean): Int? = when (block) {
    is DocumentBlock.ThematicBreak -> 0
    is DocumentBlock.Paragraph -> eligibleParagraphChars(block, htmlEnabled)
    is DocumentBlock.Heading -> eligibleHeadingChars(block, htmlEnabled)
    is DocumentBlock.Blockquote -> {
        if (block.children.isEmpty()) return null
        var sum = 0
        for (child in block.children) {
            val p = child as? DocumentBlock.Paragraph ?: return null
            val c = eligibleParagraphChars(p, htmlEnabled) ?: return null
            sum += c
            if (sum > MaxSingleProseChars) return null
        }
        sum
    }
    is DocumentBlock.ListBlock -> {
        if (block.items.isEmpty()) return null
        var sum = 0
        for (item in block.items) {
            if (item.blocks.size != 1) return null
            val p = item.blocks[0] as? DocumentBlock.Paragraph ?: return null
            val c = eligibleParagraphChars(p, htmlEnabled) ?: return null
            sum += c
            if (sum > MaxSingleProseChars) return null
        }
        sum
    }
    else -> null
}

private fun eligibleParagraphChars(block: DocumentBlock.Paragraph, htmlEnabled: Boolean): Int? {
    if (block.inlines.isEmpty()) return null
    if (htmlEnabled && (block.style != null || block.textAlign != null)) return null
    return cleanInlineCharCount(block.inlines)
}

private fun eligibleHeadingChars(block: DocumentBlock.Heading, htmlEnabled: Boolean): Int? {
    if (block.inlines.isEmpty()) return null
    if (htmlEnabled && (block.style != null || block.textAlign != null)) return null
    return cleanInlineCharCount(block.inlines)
}

private fun cleanInlineCharCount(nodes: List<InlineNode>): Int? {
    var count = 0
    var chars = 0
    fun walk(list: List<InlineNode>): Boolean {
        for (node in list) {
            count++
            if (count > MaxSingleProseInlineNodes) return false
            when (node) {
                is InlineNode.Text -> chars += node.value.length
                is InlineNode.CodeSpan -> chars += node.code.length
                is InlineNode.LineBreak -> chars += 1
                is InlineNode.Strong -> if (!walk(node.children)) return false
                is InlineNode.Emphasis -> if (!walk(node.children)) return false
                is InlineNode.Strikethrough -> if (!walk(node.children)) return false
                is InlineNode.StyledSpan -> if (!walk(node.children)) return false
                is InlineNode.InlineImage, is InlineNode.InlineMath, is InlineNode.Link -> return false
            }
            if (chars > MaxSingleProseChars) return false
        }
        return true
    }
    if (!walk(nodes) || chars == 0) return null
    return chars
}
