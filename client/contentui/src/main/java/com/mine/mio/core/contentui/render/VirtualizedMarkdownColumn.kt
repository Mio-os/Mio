package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Minimum block count required before engaging SubcomposeLayout viewport virtualization.
 * - Active streaming keeps [VirtualizeMinBlocks] (48) so short/medium replies never switch container mid-stream.
 * - Settled history replies use [VirtualizeMinBlocksSettled] (12) so 2+ screen replies only compose the visible
 *   ~6-8 blocks on entry and unmount offscreen inner blocks to zero inside [LazyLayoutCacheWindow].
 */
const val VirtualizeMinBlocks = 48
const val VirtualizeMinBlocksSettled = 12

private const val HysteresisExtraBlockAllowance = 12
private const val DefaultFallbackViewportPx = 1600f
private const val MinOverscanPx = 160f
private const val MaxOverscanPx = 1200f
private const val OverscanViewportRatio = 0.5f

private data class MeasuredBlockHeight(
    val signature: String,
    val heightPx: Int,
)

private class VirtualizedBlockRegistry {
    var lastWidthPx: Int = -1
    var lastGapPx: Int = -1
    var lastLayoutWidth: Int = 0
    var lastWindow: IntRange = IntRange.EMPTY
    var lastBlocks: List<StableMarkdownBlock> = emptyList()
    var lastCount: Int = 0
    var originY: Float = Float.NaN
    var lastOverscanPx: Float = MinOverscanPx
    var cacheEntry: VirtualizedBlockHeightCache.Entry? = null
    val fenwick = FenwickHeightIndex()
    val measured = HashMap<String, MeasuredBlockHeight>()
}

internal fun computeVirtualizedBlockWindow(
    index: FenwickHeightIndex,
    localTop: Float,
    localBottom: Float,
    overscanPx: Float,
    previous: IntRange,
): IntRange {
    val totalCount = index.size
    if (totalCount <= 0) return IntRange.EMPTY
    val visible = index.intersectingRange(localTop, localBottom)
    val target = index.intersectingRange(localTop - overscanPx, localBottom + overscanPx)
    if (target.isEmpty()) return IntRange.EMPTY
    return applyWindowHysteresis(visible, target, totalCount, previous)
}

/**
 * Pure block-window selector with hysteresis for [VirtualizedMarkdownColumn].
 *
 * Returns the inclusive index range of blocks to keep subcomposed so that:
 * - Every block intersecting `[localTop - overscanPx, localBottom + overscanPx]` is mounted.
 * - Small scrolls reuse [previous] while it still covers the visible viewport, avoiding
 *   composition churn on every frame.
 * - Newly appended tail blocks falling inside the overscan band enter immediately.
 */
internal fun computeVirtualizedBlockWindow(
    tops: IntArray,
    heights: IntArray,
    totalCount: Int,
    localTop: Float,
    localBottom: Float,
    overscanPx: Float,
    previous: IntRange,
): IntRange {
    if (totalCount <= 0) return IntRange.EMPTY
    val visible = intersectingBlockRange(tops, heights, totalCount, localTop, localBottom)
    val target = intersectingBlockRange(
        tops = tops,
        heights = heights,
        totalCount = totalCount,
        startY = localTop - overscanPx,
        endY = localBottom + overscanPx,
    )
    if (target.isEmpty()) return IntRange.EMPTY
    return applyWindowHysteresis(visible, target, totalCount, previous)
}

private fun applyWindowHysteresis(
    visible: IntRange,
    target: IntRange,
    totalCount: Int,
    previous: IntRange,
): IntRange {
    if (!previous.isEmpty() && previous.first >= 0 && previous.last < totalCount) {
        val coversVisible = visible.isEmpty() ||
            (previous.first <= visible.first && previous.last >= visible.last)
        val tailInsideTarget = target.last == totalCount - 1
        val missesTail = tailInsideTarget && previous.last < totalCount - 1
        val notBloated = previous.count() <= target.count() + HysteresisExtraBlockAllowance
        if (coversVisible && !missesTail && notBloated) {
            return previous
        }
    }
    return target
}

private fun intersectingBlockRange(
    tops: IntArray,
    heights: IntArray,
    totalCount: Int,
    startY: Float,
    endY: Float,
): IntRange {
    if (totalCount <= 0 || endY < startY) return IntRange.EMPTY
    var lo = 0
    var hi = totalCount - 1
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (tops[mid] + heights[mid] < startY) lo = mid + 1 else hi = mid
    }
    val first = lo
    if (tops[first] + heights[first] < startY || tops[first] > endY) return IntRange.EMPTY

    lo = first
    hi = totalCount - 1
    while (lo < hi) {
        val mid = (lo + hi + 1) ushr 1
        if (tops[mid] <= endY) lo = mid else hi = mid - 1
    }
    return first..lo
}

/**
 * Fast O(1) deterministic height estimate for unmeasured Markdown blocks.
 * Code fences match [MarkdownCodeBlock] metrics closely using `previewLines.lineCount`.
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

private fun estimateDocumentBlockHeightPx(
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
        is DocumentBlock.Table -> {
            val rows = block.rows.size.coerceAtLeast(1)
            (rows * 36.dp.toPx() + 12.dp.toPx()).roundToInt()
        }
        is DocumentBlock.ThematicBreak -> 16.dp.toPx().roundToInt()
        is DocumentBlock.MathBlock -> 56.dp.toPx().roundToInt()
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

/**
 * Viewport-virtualized vertical Markdown block container powered by [SubcomposeLayout] and
 * [ContentViewport]. Keeps a single outer container (zero visual seams, full bubble/reveal
 * compatibility) while only composing & measuring blocks within the visible viewport + overscan.
 */
@Composable
fun VirtualizedMarkdownColumn(
    blocks: List<StableMarkdownBlock>,
    visibleCount: Int,
    gap: Dp,
    viewport: ContentViewport,
    modifier: Modifier = Modifier,
    overscanPx: Float = Float.NaN,
    onAboveViewportHeightDelta: ((Int) -> Unit)? = null,
    itemContent: @Composable (index: Int, block: StableMarkdownBlock) -> Unit,
) {
    val count = visibleCount.coerceIn(0, blocks.size)
    if (count == 0) {
        Spacer(modifier)
        return
    }

    val registry = remember { VirtualizedBlockRegistry() }
    val windowRevision = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val coroutineScope = rememberCoroutineScope()
    val cacheableContent = LocalCacheableContent.current && !LocalBodyStreaming.current

    SubcomposeLayout(
        modifier = modifier.onGloballyPositioned { coords ->
            val oy = coords.positionInWindow().y
            if (oy == registry.originY) return@onGloballyPositioned
            registry.originY = oy
            val fw = registry.fenwick
            if (fw.size > 0) {
                val win = viewport.boundsInWindow()
                val vpH = win?.height?.takeIf { it > 0f } ?: DefaultFallbackViewportPx
                val lt = if (win == null) 0f else win.top - oy
                val lb = if (win == null) vpH else win.bottom - oy
                val nextWin = computeVirtualizedBlockWindow(fw, lt, lb, registry.lastOverscanPx, registry.lastWindow)
                // 仅当可见+过扫滞回窗口真正切换时才推进版本号触发 SubcomposeLayout 重测，
                // 稳态滚动期间（20~40 帧滞回带内）做到零重测、零子组合、零重绘失效。
                if (nextWin != registry.lastWindow) {
                    windowRevision.intValue++
                }
            }
        },
    ) { constraints ->
        // 订阅窗口切换版本号（而非逐像素 originY），窗口未变时滚动不触发无效 measure。
        windowRevision.intValue
        val gapPx = gap.roundToPx()
        val widthPx = constraints.maxWidth.takeIf { it != Constraints.Infinity && it > 0 } ?: constraints.minWidth
        val widthChanged = widthPx > 0 && registry.lastWidthPx != widthPx
        val gapChanged = registry.lastGapPx != gapPx
        if (widthChanged) {
            if (!isLookingAhead) registry.measured.clear()
            registry.lastWidthPx = widthPx
        }
        if (gapChanged) {
            registry.lastGapPx = gapPx
        }

        fun resolveHeight(block: StableMarkdownBlock): Int =
            registry.measured[block.stableKey]?.takeIf { it.signature == block.signature }?.heightPx
                ?: estimateMarkdownBlockHeightPx(block, widthPx, this)

        val fenwick = registry.fenwick
        val cacheable = cacheableContent && !isLookingAhead && widthPx > 0
        if (widthChanged || gapChanged || fenwick.size == 0) {
            val cacheKey = if (cacheable) {
                VirtualizedBlockHeightCache.keyOf(blocks, count, widthPx, gapPx, this)
            } else null
            val cached = cacheKey?.let(VirtualizedBlockHeightCache::get)
            if (cached != null && cached.heights.size == count) {
                fenwick.reset(cached.heights, count, gapPx)
                registry.cacheEntry = cached
            } else {
                val initHeights = IntArray(count) { resolveHeight(blocks[it]) }
                fenwick.reset(initHeights, count, gapPx)
                if (cacheKey != null) {
                    val entry = VirtualizedBlockHeightCache.Entry(
                        heights = initHeights,
                        measuredSignatures = arrayOfNulls(count),
                    )
                    VirtualizedBlockHeightCache.put(cacheKey, entry)
                    registry.cacheEntry = entry
                } else {
                    registry.cacheEntry = null
                }
            }
            registry.lastBlocks = blocks
            registry.lastCount = count
        } else if (blocks !== registry.lastBlocks || count != registry.lastCount) {
            registry.cacheEntry = null
            val prevBlocks = registry.lastBlocks
            val prevCount = fenwick.size
            val shared = minOf(prevCount, count)
            if (count < prevCount) fenwick.truncate(count)
            for (i in 0 until shared) {
                if (i >= prevBlocks.size || blocks[i] !== prevBlocks[i]) {
                    fenwick.update(i, resolveHeight(blocks[i]))
                }
            }
            for (i in prevCount until count) {
                fenwick.append(resolveHeight(blocks[i]))
            }
            registry.lastBlocks = blocks
            registry.lastCount = count
        }

        val window = viewport.boundsInWindow()
        val oy = registry.originY
        val vpHeight = window?.height?.takeIf { it > 0f } ?: DefaultFallbackViewportPx
        // 首帧尚未拿到 onGloballyPositioned 真实坐标（oy = NaN，含预取帧与刚入屏帧）时，
        // 按外层滚动方向直接命中将要露出的那一端：向上滑回历史 → 命中消息尾端；向下滑 → 命中顶端，
        // 彻底消除“先盲目 subcompose 屏外顶端 20 块再整批扔掉重画尾端”的双倍首帧尖峰。
        val enteringFromTop = oy.isNaN() && viewport.scrollDirection < 0
        val totalHeightBeforeSubcompose = fenwick.totalHeight.toFloat()
        val localTop = when {
            window == null -> 0f
            oy.isNaN() -> if (enteringFromTop) (totalHeightBeforeSubcompose - vpHeight).coerceAtLeast(0f) else 0f
            else -> window.top - oy
        }
        val localBottom = when {
            window == null -> vpHeight
            oy.isNaN() -> if (enteringFromTop) totalHeightBeforeSubcompose else vpHeight
            else -> window.bottom - oy
        }
        val effectiveOverscan = if (overscanPx.isFinite()) {
            overscanPx.coerceAtLeast(0f)
        } else {
            (vpHeight * OverscanViewportRatio).coerceIn(MinOverscanPx, MaxOverscanPx)
        }
        registry.lastOverscanPx = effectiveOverscan

        val activeRange = computeVirtualizedBlockWindow(
            index = fenwick,
            localTop = localTop,
            localBottom = localBottom,
            overscanPx = effectiveOverscan,
            previous = registry.lastWindow,
        )
        if (!isLookingAhead) {
            registry.lastWindow = activeRange
        }

        val childConstraints = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val activeCount = if (activeRange.isEmpty()) 0 else activeRange.count()
        val placed = ArrayList<Pair<Int, List<Placeable>>>(activeCount)
        val seenSlots = HashSet<String>(activeCount * 2 + 1)
        var maxChildWidth = constraints.minWidth
        var aboveDelta = 0

        if (!activeRange.isEmpty()) {
            for (idx in activeRange) {
                val block = blocks[idx]
                val slotKey = if (seenSlots.add(block.stableKey)) block.stableKey else "${block.stableKey}#$idx"
                val measurables = subcompose(slotKey) { itemContent(idx, block) }
                val placeables = ArrayList<Placeable>(measurables.size)
                var measuredHeight = 0
                for (m in measurables) {
                    val p = m.measure(childConstraints)
                    placeables.add(p)
                    measuredHeight += p.height
                    if (p.width > maxChildWidth) maxChildWidth = p.width
                }
                placed.add(idx to placeables)

                val oldHeight = fenwick.heightAt(idx)
                val oldBottom = fenwick.offsetOf(idx) + oldHeight
                if (measuredHeight != oldHeight) {
                    fenwick.update(idx, measuredHeight)
                    if (!isLookingAhead && localTop > 0f && oldBottom <= localTop) {
                        aboveDelta += measuredHeight - oldHeight
                    }
                }
                if (!isLookingAhead) {
                    registry.measured[block.stableKey] = MeasuredBlockHeight(block.signature, measuredHeight)
                    val entry = registry.cacheEntry
                    if (entry != null && idx in entry.heights.indices) {
                        entry.heights[idx] = measuredHeight
                        entry.measuredSignatures[idx] = block.signature
                    }
                }
            }
        }

        val totalHeight = fenwick.totalHeight

        if (!isLookingAhead && aboveDelta != 0 && onAboveViewportHeightDelta != null) {
            val deltaToApply = aboveDelta
            coroutineScope.launch(Dispatchers.Main.immediate) {
                onAboveViewportHeightDelta(deltaToApply)
            }
        }

        val resolvedWidth = if (placed.isNotEmpty()) {
            if (!isLookingAhead) registry.lastLayoutWidth = maxChildWidth
            maxChildWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        } else {
            registry.lastLayoutWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        }
        val resolvedHeight = totalHeight.coerceIn(constraints.minHeight, constraints.maxHeight)

        layout(resolvedWidth, resolvedHeight) {
            for ((idx, placeables) in placed) {
                var y = fenwick.offsetOf(idx)
                for (p in placeables) {
                    p.placeRelative(0, y)
                    y += p.height
                }
            }
        }
    }
}
