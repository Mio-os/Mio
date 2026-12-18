package com.mine.mio.core.contentui.render

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import kotlin.math.ceil
import kotlin.math.roundToInt

const val VirtualizeMinComplexityWeight = 40
const val VirtualizeMinViewportHeightRatio = 1.5f
internal const val DefaultFallbackViewportPx = 1600f

/**
 * Post-batching complexity weight for virtualization threshold evaluation.
 * Heavy leaves (tables, code fences, math, media, unbatched containers) carry higher weights than
 * flattened [MarkdownRenderSegment.ProseRun] or plain prose singles.
 */
fun segmentComplexityWeight(segment: MarkdownRenderSegment): Int = when (segment) {
    is MarkdownRenderSegment.ProseRun -> 1
    is MarkdownRenderSegment.Single -> blockComplexityWeight(segment.block.block)
}

internal fun blockComplexityWeight(block: DocumentBlock): Int = when (block) {
    is DocumentBlock.Table -> 8
    is DocumentBlock.CodeFence -> 5
    is DocumentBlock.MathBlock -> 4
    is DocumentBlock.ImageBlock, is DocumentBlock.SvgBlock -> 4
    is DocumentBlock.Details, is DocumentBlock.StyledContainer -> 3
    is DocumentBlock.ListBlock, is DocumentBlock.Blockquote -> 4
    is DocumentBlock.Paragraph, is DocumentBlock.Heading, is DocumentBlock.ThematicBreak -> 1
}

data class VirtualizationMetrics(
    val totalWeight: Int,
    val estimatedTotalHeightPx: Int,
)

fun evaluateSegmentsMetrics(
    segments: List<MarkdownRenderSegment>,
    widthPx: Int,
    gapPx: Int,
    density: Density,
): VirtualizationMetrics {
    if (segments.isEmpty()) return VirtualizationMetrics(0, 0)
    var totalWeight = 0
    var totalHeight = 0
    for (i in segments.indices) {
        val seg = segments[i]
        totalWeight += segmentComplexityWeight(seg)
        totalHeight += estimateSegmentHeightPx(seg, widthPx, gapPx, density)
        if (i > 0) totalHeight += gapPx
    }
    return VirtualizationMetrics(totalWeight, totalHeight)
}

/**
 * Engages [VirtualizedMarkdownSegmentsColumn] cleanly without mid-stream mode-flip thrash or
 * paying [androidx.compose.ui.layout.SubcomposeLayout] tax on short multi-table messages:
 * - Never virtualizes when [hasViewport] is false or inline [selecting] is active.
 * - Once monotonically [previouslyLatched] for the session/message, stays virtualized.
 * - During [bodyStreaming] (or completion of a live-started reply below 48 blocks), only engages
 *   when [blockCount] >= [VirtualizeMinBlocks] (48), so streaming never mid-stream mode-flips.
 * - For settled cold-mounted messages, engages if [blockCount] >= 48 OR
 *   `totalWeight >= 40 && estimatedTotalHeightPx > viewportHeightPx * 1.5f`.
 */
fun shouldEngageVirtualization(
    blockCount: Int,
    totalWeight: Int,
    estimatedTotalHeightPx: Int,
    viewportHeightPx: Float,
    hasViewport: Boolean,
    selecting: Boolean,
    bodyStreaming: Boolean,
    previouslyLatched: Boolean = false,
    startedWhileStreaming: Boolean = false,
): Boolean {
    if (!hasViewport || selecting) return false
    if (previouslyLatched) return true
    if (blockCount >= VirtualizeMinBlocks) return true
    if (bodyStreaming || startedWhileStreaming) return false
    val vpH = if (viewportHeightPx.isFinite() && viewportHeightPx > 0f) viewportHeightPx else DefaultFallbackViewportPx
    return totalWeight >= VirtualizeMinComplexityWeight &&
        estimatedTotalHeightPx > vpH * VirtualizeMinViewportHeightRatio
}

/**
 * Fast O(1) deterministic height estimate for unmeasured Markdown blocks, with content-aware
 * wrapped [DocumentBlock.Table] and multi-line/matrix [DocumentBlock.MathBlock] estimates.
 */
internal fun estimateMarkdownBlockHeightPx(
    block: StableMarkdownBlock,
    widthPx: Int,
    density: Density,
): Int = estimateDocumentBlockHeightPx(
    block = block.block,
    codeSource = block.codeSource,
    widthPx = widthPx,
    density = density,
)

internal fun estimateSegmentHeightPx(
    segment: MarkdownRenderSegment,
    widthPx: Int,
    gapPx: Int,
    density: Density,
): Int = when (segment) {
    is MarkdownRenderSegment.Single -> estimateMarkdownBlockHeightPx(segment.block, widthPx, density)
    is MarkdownRenderSegment.ProseRun -> {
        if (segment.entries.isNotEmpty()) {
            estimateFlattenedEntriesHeightPx(segment.entries, widthPx, gapPx, density)
        } else {
            var sum = 0
            for (i in segment.blocks.indices) {
                if (i > 0) sum += gapPx
                sum += estimateMarkdownBlockHeightPx(segment.blocks[i], widthPx, density)
            }
            sum
        }
    }
}

private fun estimateFlattenedEntriesHeightPx(
    entries: List<FlattenedProseEntry>,
    widthPx: Int,
    outerGapPx: Int,
    density: Density,
): Int = with(density) {
    val safeWidthDp = if (widthPx > 0) (widthPx / this.density).coerceAtLeast(120f) else 320f
    var sum = 0
    for (i in entries.indices) {
        val entry = entries[i]
        if (i > 0) {
            sum += if (entry.gapBeforeDp == UseOuterBlockGapDp) outerGapPx else entry.gapBeforeDp.dp.roundToPx()
        }
        sum += entry.extraTopPadDp.dp.roundToPx() + entry.extraBottomPadDp.dp.roundToPx()
        val availDp = (safeWidthDp - entry.contentStartDp).coerceAtLeast(80f)
        val charsPerLine = (availDp / 9f).coerceAtLeast(12f)
        sum += when (entry) {
            is FlattenedProseEntry.Divider -> 1.dp.roundToPx().coerceAtLeast(1)
            is FlattenedProseEntry.Text -> {
                val bulletPenalty = if (entry.bullet != null) 3 else 0
                val lines = ceil((entry.charCount + bulletPenalty) / charsPerLine).toInt().coerceAtLeast(1)
                (lines * 22.sp.toPx()).roundToInt()
            }
            is FlattenedProseEntry.Heading -> {
                val scale = when (entry.level) {
                    1 -> 1.45f
                    2 -> 1.3f
                    3 -> 1.15f
                    else -> 1.05f
                }
                val effChars = (charsPerLine / scale).coerceAtLeast(10f)
                val lines = ceil(entry.charCount / effChars).toInt().coerceAtLeast(1)
                val vPad = when (entry.level) {
                    1 -> 24.dp.toPx()
                    2 -> 20.dp.toPx()
                    3 -> 16.dp.toPx()
                    else -> 12.dp.toPx()
                }
                (lines * 24.sp.toPx() * scale + vPad).roundToInt()
            }
        }
    }
    sum.coerceAtLeast(16.dp.roundToPx())
}

internal fun estimateDocumentBlockHeightPx(
    block: DocumentBlock,
    codeSource: MarkdownCodeSource?,
    widthPx: Int,
    density: Density,
): Int = with(density) {
    val safeWidthDp = if (widthPx > 0) (widthPx / this.density).coerceAtLeast(120f) else 320f
    val charsPerLine = (safeWidthDp / 9f).coerceAtLeast(16f)
    when (block) {
        is DocumentBlock.CodeFence -> {
            val lines = codeSource?.previewLines?.lineCount
                ?: (block.code.count { it == '\n' } + 1).coerceAtMost(CodePreviewLines)
            val exceeds = codeSource?.exceedsPreview ?: (lines >= CodePreviewLines)
            val linePx = 16.sp.toPx()
            val padPx = 20.dp.toPx()
            val footerPx = if (exceeds) 36.dp.toPx() else 0f
            (lines * linePx + padPx + footerPx).roundToInt().coerceAtLeast(40.dp.toPx().roundToInt())
        }
        is DocumentBlock.Paragraph -> {
            val chars = estimateInlineChars(block.inlines, charsPerLine)
            val lines = ceil(chars / charsPerLine).toInt().coerceAtLeast(1)
            (lines * 22.sp.toPx()).roundToInt()
        }
        is DocumentBlock.Heading -> {
            val scale = when (block.level) {
                1 -> 1.45f
                2 -> 1.3f
                3 -> 1.15f
                else -> 1.05f
            }
            val effectiveCharsPerLine = (charsPerLine / scale).coerceAtLeast(10f)
            val chars = estimateInlineChars(block.inlines, effectiveCharsPerLine)
            val lines = ceil(chars / effectiveCharsPerLine).toInt().coerceAtLeast(1)
            (lines * 24.sp.toPx() * scale + 6.dp.toPx()).roundToInt()
        }
        is DocumentBlock.ListBlock -> {
            val innerWidth = (widthPx - 20.dp.toPx().roundToInt()).coerceAtLeast(120)
            val itemGap = 4.dp.toPx().roundToInt()
            var sum = 0
            for (i in block.items.indices) {
                for (child in block.items[i].blocks) {
                    sum += estimateDocumentBlockHeightPx(child, null, innerWidth, density)
                }
                if (i < block.items.lastIndex) sum += itemGap
            }
            sum.coerceAtLeast(24.dp.toPx().roundToInt())
        }
        is DocumentBlock.Blockquote -> {
            val innerWidth = (widthPx - 16.dp.toPx().roundToInt()).coerceAtLeast(120)
            var sum = 8.dp.toPx().roundToInt()
            for (child in block.children) {
                sum += estimateDocumentBlockHeightPx(child, null, innerWidth, density)
            }
            sum.coerceAtLeast(28.dp.toPx().roundToInt())
        }
        is DocumentBlock.Table -> estimateTableHeightPx(block, widthPx, density)
        is DocumentBlock.ThematicBreak -> 16.dp.toPx().roundToInt()
        is DocumentBlock.MathBlock -> estimateMathBlockHeightPx(block.latex, density)
        is DocumentBlock.ImageBlock -> 180.dp.toPx().roundToInt()
        is DocumentBlock.SvgBlock -> (if (block.heightDp > 0f) block.heightDp else 140f).dp.toPx().roundToInt()
        is DocumentBlock.Details -> {
            val header = 36.dp.toPx().roundToInt()
            if (!block.openByDefault) header
            else header + block.children.sumOf { estimateDocumentBlockHeightPx(it, null, widthPx, density) }
        }
        is DocumentBlock.StyledContainer -> {
            val pad = 8.dp.toPx().roundToInt()
            (pad + block.children.sumOf { estimateDocumentBlockHeightPx(it, null, widthPx, density) })
                .coerceAtLeast(24.dp.toPx().roundToInt())
        }
    }
}

internal fun estimateMathBlockHeightPx(latex: String, density: Density): Int = with(density) {
    if (latex.isBlank()) return 56.dp.toPx().roundToInt()
    var rowBreaks = 0
    var idx = latex.indexOf("\\\\")
    while (idx >= 0) {
        rowBreaks++
        idx = latex.indexOf("\\\\", idx + 2)
    }
    val hasMultilineEnv = latex.contains("\\begin{pmatrix}") ||
        latex.contains("\\begin{bmatrix}") ||
        latex.contains("\\begin{vmatrix}") ||
        latex.contains("\\begin{matrix}") ||
        latex.contains("\\begin{cases}") ||
        latex.contains("\\begin{aligned}") ||
        latex.contains("\\begin{align") ||
        latex.contains("\\begin{gather") ||
        latex.contains("\\begin{array}")
    val hasTallOps = latex.contains("\\frac") ||
        latex.contains("\\dfrac") ||
        latex.contains("\\sum") ||
        latex.contains("\\int") ||
        latex.contains("\\prod")
    val rows = (rowBreaks + 1).coerceAtLeast(if (hasMultilineEnv) 2 else 1)
    if (rows == 1 && !hasTallOps) {
        return 56.dp.toPx().roundToInt()
    }
    val perRowDp = if (hasTallOps) 38f else 30f
    val envMarginDp = if (hasMultilineEnv) 18f else 12f
    val padDp = 16f
    (rows * perRowDp + envMarginDp + padDp).dp.toPx().roundToInt().coerceAtLeast(56.dp.toPx().roundToInt())
}

private fun estimateInlineChars(inlines: List<InlineNode>, charsPerLine: Float): Int {
    var total = 0
    for (node in inlines) {
        total += when (node) {
            is InlineNode.Text -> node.value.length
            is InlineNode.LineBreak -> charsPerLine.roundToInt()
            is InlineNode.CodeSpan -> node.code.length + 2
            is InlineNode.InlineMath -> node.latex.length + 4
            is InlineNode.InlineImage -> 12
            is InlineNode.Strong -> estimateInlineChars(node.children, charsPerLine)
            is InlineNode.Emphasis -> estimateInlineChars(node.children, charsPerLine)
            is InlineNode.Strikethrough -> estimateInlineChars(node.children, charsPerLine)
            is InlineNode.Link -> estimateInlineChars(node.children, charsPerLine)
            is InlineNode.StyledSpan -> estimateInlineChars(node.children, charsPerLine)
        }
    }
    return total
}
