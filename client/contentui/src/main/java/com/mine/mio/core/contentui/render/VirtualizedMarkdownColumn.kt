package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReusableContent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import androidx.compose.ui.layout.SubcomposeSlotReusePolicy
import androidx.compose.ui.layout.onLayoutRectChanged
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import com.mine.mio.core.contentui.document.DocumentBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Minimum block count required before unconditionally engaging SubcomposeLayout viewport virtualization
 * (including during active streaming). Settled heavy messages below 48 blocks may also engage via
 * [shouldEngageVirtualization] when complexity weight >= 40 and estimated height > 1.5x viewport.
 */
const val VirtualizeMinBlocks = 48

internal const val MaxRetainedSlotsPerType = 6
private const val HysteresisExtraBlockAllowance = 12
private const val MinOverscanPx = 160f
private const val MaxOverscanPx = 1200f
private const val OverscanViewportRatio = 0.5f

internal enum class VirtualSlotType {
    ProseRun,
    Table,
    CodeFence,
    MathBlock,
    Other,
}

internal data class VirtualSlotId(
    val type: VirtualSlotType,
    val key: String,
)

internal fun MarkdownRenderSegment.virtualSlotType(): VirtualSlotType = when (this) {
    is MarkdownRenderSegment.ProseRun -> VirtualSlotType.ProseRun
    is MarkdownRenderSegment.Single -> when (block.block) {
        is DocumentBlock.Table -> VirtualSlotType.Table
        is DocumentBlock.CodeFence -> VirtualSlotType.CodeFence
        is DocumentBlock.MathBlock -> VirtualSlotType.MathBlock
        else -> VirtualSlotType.Other
    }
}

/**
 * Typed slot reuse policy for [VirtualizedMarkdownColumn] / [VirtualizedMarkdownSegmentsColumn].
 * Groups deactivated slots by [VirtualSlotType] and retains up to [maxSlotsPerType] per kind so
 * recycling during fling reuses LayoutNode trees in-place instead of tearing down and recreating slots.
 */
internal class TypedMarkdownSlotReusePolicy(
    private val maxSlotsPerType: Int = MaxRetainedSlotsPerType,
) : SubcomposeSlotReusePolicy {
    private val counts = IntArray(VirtualSlotType.entries.size)

    override fun getSlotsToRetain(slotIds: SubcomposeSlotReusePolicy.SlotIdsSet) {
        counts.fill(0)
        slotIds.retainAll { slotId -> shouldRetainNext(slotId) }
    }

    internal fun filterRetainedForTest(slotIds: List<Any?>): List<Any?> {
        counts.fill(0)
        return slotIds.filter { shouldRetainNext(it) }
    }

    private fun shouldRetainNext(slotId: Any?): Boolean {
        val type = (slotId as? VirtualSlotId)?.type ?: return false
        val ordinal = type.ordinal
        if (counts[ordinal] >= maxSlotsPerType) return false
        counts[ordinal]++
        return true
    }

    override fun areCompatible(slotId: Any?, reusableSlotId: Any?): Boolean {
        val target = slotId as? VirtualSlotId ?: return false
        val candidate = reusableSlotId as? VirtualSlotId ?: return false
        return target.type == candidate.type
    }
}

private data class MeasuredSegmentHeight(
    val signature: String,
    val heightPx: Int,
)

private class VirtualizedSegmentRegistry {
    var lastWidthPx: Int = -1
    var lastGapPx: Int = -1
    var lastHtmlEnabled: Boolean = false
    var lastSegmentedMode: Boolean = false
    var lastLayoutWidth: Int = 0
    var lastWindow: IntRange = IntRange.EMPTY
    var lastSegments: List<MarkdownRenderSegment> = emptyList()
    var lastCount: Int = 0
    var originY: Float = Float.NaN
    var lastOverscanPx: Float = MinOverscanPx
    var lastScrollDirection: Int = 0
    var lastPrewarmEnv: PrewarmEnvironment? = null
    var lastCacheableContent: Boolean = false
    var cacheEntry: VirtualizedBlockHeightCache.Entry? = null
    val fenwick = FenwickHeightIndex()
    val measured = HashMap<String, MeasuredSegmentHeight>()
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
 * Viewport-virtualized vertical Markdown block container powered by [SubcomposeLayout] with
 * [TypedMarkdownSlotReusePolicy], [ContentViewport], and directional lookahead pre-warming.
 */
@Composable
fun VirtualizedMarkdownColumn(
    blocks: List<StableMarkdownBlock>,
    visibleCount: Int,
    gap: Dp,
    viewport: ContentViewport,
    modifier: Modifier = Modifier,
    overscanPx: Float = Float.NaN,
    htmlEnabled: Boolean = false,
    onAboveViewportHeightDelta: ((Int) -> Unit)? = null,
    itemContent: @Composable (index: Int, block: StableMarkdownBlock) -> Unit,
) {
    val count = visibleCount.coerceIn(0, blocks.size)
    if (count == 0) {
        Spacer(modifier)
        return
    }
    val segments = remember(blocks, count) {
        List(count) { idx -> MarkdownRenderSegment.Single(idx, blocks[idx]) }
    }
    VirtualizedMarkdownEngine(
        segments = segments,
        rawBlocksForCache = blocks,
        segmentedMode = false,
        gap = gap,
        viewport = viewport,
        htmlEnabled = htmlEnabled,
        modifier = modifier,
        overscanPx = overscanPx,
        onAboveViewportHeightDelta = onAboveViewportHeightDelta,
    ) { segment ->
        val single = segment as MarkdownRenderSegment.Single
        itemContent(single.index, single.block)
    }
}

/**
 * Segment-aware viewport-virtualized Markdown container supporting batched
 * [MarkdownRenderSegment.ProseRun] alongside [MarkdownRenderSegment.Single] blocks.
 */
@Composable
fun VirtualizedMarkdownSegmentsColumn(
    segments: List<MarkdownRenderSegment>,
    gap: Dp,
    viewport: ContentViewport,
    htmlEnabled: Boolean,
    modifier: Modifier = Modifier,
    visibleBlockCount: Int = Int.MAX_VALUE,
    overscanPx: Float = Float.NaN,
    onAboveViewportHeightDelta: ((Int) -> Unit)? = null,
    itemContent: @Composable (segment: MarkdownRenderSegment) -> Unit,
) {
    val effectiveSegments = remember(segments, visibleBlockCount) {
        if (visibleBlockCount == Int.MAX_VALUE) segments
        else sliceSegmentsByVisibleBlockCount(segments, visibleBlockCount)
    }
    if (effectiveSegments.isEmpty()) {
        Spacer(modifier)
        return
    }
    VirtualizedMarkdownEngine(
        segments = effectiveSegments,
        rawBlocksForCache = null,
        segmentedMode = true,
        gap = gap,
        viewport = viewport,
        htmlEnabled = htmlEnabled,
        modifier = modifier,
        overscanPx = overscanPx,
        onAboveViewportHeightDelta = onAboveViewportHeightDelta,
        itemContent = itemContent,
    )
}

@Composable
private fun VirtualizedMarkdownEngine(
    segments: List<MarkdownRenderSegment>,
    rawBlocksForCache: List<StableMarkdownBlock>?,
    segmentedMode: Boolean,
    gap: Dp,
    viewport: ContentViewport,
    htmlEnabled: Boolean,
    modifier: Modifier,
    overscanPx: Float,
    onAboveViewportHeightDelta: ((Int) -> Unit)?,
    itemContent: @Composable (segment: MarkdownRenderSegment) -> Unit,
) {
    val count = segments.size
    val registry = remember { VirtualizedSegmentRegistry() }
    val windowRevision = remember { mutableIntStateOf(0) }
    val subcomposeState = remember { SubcomposeLayoutState(TypedMarkdownSlotReusePolicy()) }
    val coroutineScope = rememberCoroutineScope()
    val prewarmer = remember(coroutineScope) { MarkdownPrewarmScheduler(coroutineScope) }
    DisposableEffect(prewarmer) { onDispose { prewarmer.cancelAll() } }

    val cacheableContent = LocalCacheableContent.current && !LocalBodyStreaming.current
    val prewarmEnv = rememberPrewarmEnvironment(htmlEnabled)
    registry.lastPrewarmEnv = prewarmEnv
    registry.lastCacheableContent = cacheableContent

    SubcomposeLayout(
        state = subcomposeState,
        modifier = modifier.onLayoutRectChanged(throttleMillis = 0, debounceMillis = 0) { rect ->
            val oy = rect.positionInWindow.y.toFloat()
            val dir = viewport.scrollDirection
            val dirChanged = dir != registry.lastScrollDirection
            if (oy == registry.originY && !dirChanged) return@onLayoutRectChanged
            val wasUnpositioned = registry.originY.isNaN()
            registry.originY = oy
            registry.cacheEntry?.lastOriginY = oy
            val fw = registry.fenwick
            if (fw.size > 0) {
                val win = viewport.boundsInWindow()
                val vpH = win?.height?.takeIf { it > 0f } ?: DefaultFallbackViewportPx
                val lt = if (win == null) 0f else win.top - oy
                val lb = if (win == null) vpH else win.bottom - oy
                val nextWin = computeVirtualizedBlockWindow(fw, lt, lb, registry.lastOverscanPx, registry.lastWindow)
                if (dirChanged) {
                    registry.lastScrollDirection = dir
                    val env = registry.lastPrewarmEnv
                    if (registry.lastCacheableContent && env != null && registry.lastWidthPx > 0 && registry.lastSegments.isNotEmpty()) {
                        val targets = computePrewarmIndices(fw, nextWin, lt, lb, vpH, dir)
                        prewarmer.schedule(registry.lastSegments, targets, registry.lastWidthPx, env)
                    }
                }
                // 首次落地（wasUnpositioned）若实际可见段已完整落在首测已挂载的 lastWindow 内，
                // 不因过扫边缘收窄而立刻触发第二次 SubcomposeLayout 重测；仅在缺失可见段或稳态跨越滞回带时重测。
                val skipInitialShrinkRemeasure = wasUnpositioned && !registry.lastWindow.isEmpty() && run {
                    val strictVis = computeVirtualizedBlockWindow(fw, lt, lb, overscanPx = 0f, previous = IntRange.EMPTY)
                    strictVis.isEmpty() ||
                        (strictVis.first >= registry.lastWindow.first && strictVis.last <= registry.lastWindow.last)
                }
                if (nextWin != registry.lastWindow && !skipInitialShrinkRemeasure) {
                    windowRevision.intValue++
                }
            }
        },
    ) { constraints ->
        windowRevision.intValue
        val gapPx = gap.roundToPx()
        val widthPx = constraints.maxWidth.takeIf { it != Constraints.Infinity && it > 0 } ?: constraints.minWidth
        val widthChanged = widthPx > 0 && registry.lastWidthPx != widthPx
        val gapChanged = registry.lastGapPx != gapPx
        val modeChanged = registry.lastHtmlEnabled != htmlEnabled || registry.lastSegmentedMode != segmentedMode
        if (!isLookingAhead) {
            if (widthChanged || modeChanged) {
                registry.measured.clear()
                registry.lastWidthPx = widthPx
                registry.lastHtmlEnabled = htmlEnabled
                registry.lastSegmentedMode = segmentedMode
            }
            if (gapChanged) {
                registry.lastGapPx = gapPx
            }
        }

        fun resolveHeight(segment: MarkdownRenderSegment): Int {
            val key = segment.stableSegmentKey()
            val sig = segment.segmentSignature()
            return registry.measured[key]?.takeIf { it.signature == sig }?.heightPx
                ?: estimateSegmentHeightPx(segment, widthPx, gapPx, this)
        }

        fun makeCacheKey(): VirtualizedBlockHeightCache.Key =
            if (!segmentedMode && rawBlocksForCache != null) {
                VirtualizedBlockHeightCache.keyOf(rawBlocksForCache, count, widthPx, gapPx, this, htmlEnabled)
            } else {
                VirtualizedBlockHeightCache.keyOfSegments(segments, widthPx, gapPx, this, htmlEnabled)
            }

        val fenwick = registry.fenwick
        val cacheable = cacheableContent && !isLookingAhead && widthPx > 0
        val needsCacheBind = cacheable && registry.cacheEntry == null
        val segmentsChanged = segments !== registry.lastSegments || count != registry.lastCount
        if (widthChanged || gapChanged || modeChanged || fenwick.size == 0 || needsCacheBind || (cacheable && segmentsChanged)) {
            val cacheKey = if (cacheable) makeCacheKey() else null
            val cached = cacheKey?.let(VirtualizedBlockHeightCache::get)
            if (cached != null && cached.heights.size == count) {
                // Validate per-index measuredSignatures so a mutated middle segment never reuses a stale height.
                val restored = IntArray(count) { i ->
                    val seg = segments[i]
                    val sig = seg.segmentSignature()
                    val cachedSig = cached.measuredSignatures[i]
                    if (cachedSig == null || cachedSig == sig) {
                        cached.heights[i]
                    } else {
                        val fresh = resolveHeight(seg)
                        cached.heights[i] = fresh
                        cached.measuredSignatures[i] = null
                        fresh
                    }
                }
                fenwick.reset(restored, count, gapPx)
                registry.cacheEntry = cached
                if (registry.originY.isNaN() && cached.lastOriginY.isFinite() && viewport.scrollDirection == 0) {
                    registry.originY = cached.lastOriginY
                }
            } else {
                val initHeights = IntArray(count)
                val initSigs = arrayOfNulls<String>(count)
                for (i in 0 until count) {
                    val seg = segments[i]
                    val baseKey = seg.stableSegmentKey()
                    val sig = seg.segmentSignature()
                    val known = registry.measured[baseKey]?.takeIf { it.signature == sig }
                    if (known != null) {
                        initHeights[i] = known.heightPx
                        initSigs[i] = sig
                    } else {
                        initHeights[i] = estimateSegmentHeightPx(seg, widthPx, gapPx, this)
                    }
                }
                fenwick.reset(initHeights, count, gapPx)
                if (cacheKey != null) {
                    val entry = VirtualizedBlockHeightCache.Entry(
                        heights = initHeights,
                        measuredSignatures = initSigs,
                    )
                    VirtualizedBlockHeightCache.put(cacheKey, entry)
                    registry.cacheEntry = entry
                } else if (!isLookingAhead) {
                    registry.cacheEntry = null
                }
            }
            if (!isLookingAhead) {
                registry.lastSegments = segments
                registry.lastCount = count
            }
        } else if (segmentsChanged) {
            if (!isLookingAhead) registry.cacheEntry = null
            val prevSegments = registry.lastSegments
            val prevCount = fenwick.size
            val shared = minOf(prevCount, count)
            if (count < prevCount) fenwick.truncate(count)
            for (i in 0 until shared) {
                if (i >= prevSegments.size || segments[i] !== prevSegments[i]) {
                    fenwick.update(i, resolveHeight(segments[i]))
                }
            }
            for (i in prevCount until count) {
                fenwick.append(resolveHeight(segments[i]))
            }
            if (!isLookingAhead) {
                registry.lastSegments = segments
                registry.lastCount = count
            }
        }

        val window = viewport.boundsInWindow()
        val oy = registry.originY
        val vpHeight = window?.height?.takeIf { it > 0f } ?: DefaultFallbackViewportPx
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
                val segment = segments[idx]
                val baseKey = segment.stableSegmentKey()
                val slotKey = if (seenSlots.add(baseKey)) baseKey else "$baseKey#$idx"
                val slotId = VirtualSlotId(type = segment.virtualSlotType(), key = slotKey)
                val measurables = subcompose(slotId) {
                    ReusableContent(slotKey) {
                        CompositionLocalProvider(LocalAvailableContentWidthPx provides widthPx) {
                            itemContent(segment)
                        }
                    }
                }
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
                    val sig = segment.segmentSignature()
                    registry.measured[baseKey] = MeasuredSegmentHeight(sig, measuredHeight)
                    val entry = registry.cacheEntry
                    if (entry != null && idx in entry.heights.indices) {
                        entry.heights[idx] = measuredHeight
                        entry.measuredSignatures[idx] = sig
                    }
                }
            }
        }

        if (!isLookingAhead && cacheableContent && widthPx > 0) {
            registry.lastScrollDirection = viewport.scrollDirection
            val prewarmTargets = computePrewarmIndices(
                index = fenwick,
                activeRange = activeRange,
                localTop = localTop,
                localBottom = localBottom,
                viewportHeightPx = vpHeight,
                scrollDirection = viewport.scrollDirection,
            )
            prewarmer.schedule(segments, prewarmTargets, widthPx, prewarmEnv)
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
