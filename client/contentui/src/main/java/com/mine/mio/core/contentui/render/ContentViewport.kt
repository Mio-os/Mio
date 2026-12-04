package com.mine.mio.core.contentui.render

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow

/** The outer reading surface owns scrolling. Large children share its visible window. */
class ContentViewport {
    internal val bounds = mutableStateOf<Rect?>(null)
    fun update(coordinates: LayoutCoordinates) { bounds.value = coordinates.boundsInWindow() }
    fun updateBounds(rect: Rect?) { bounds.value = rect }
    fun boundsInWindow(): Rect? = bounds.value
}
val LocalContentViewport = compositionLocalOf<ContentViewport?> { null }

/**
 * Optional callback provided by the outer scroll container to keep on-screen text pixel-locked
 * when a virtualized child above the visible viewport corrects its estimated height.
 */
val LocalAboveViewportScrollAdjust = compositionLocalOf<((Int) -> Unit)?> { null }

internal fun visibleTableRows(tops: IntArray, top: Float, bottom: Float): IntRange =
    visibleTableAxisRange(tops, top, bottom)

internal fun visibleTableColumns(lefts: IntArray, left: Float, right: Float): IntRange =
    visibleTableAxisRange(lefts, left, right)

private fun visibleTableAxisRange(edges: IntArray, start: Float, end: Float): IntRange {
    if (edges.size < 2) return IntRange.EMPTY
    fun indexAt(pos: Float): Int {
        var lo = 0
        var hi = edges.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (edges[mid] <= pos) lo = mid else hi = mid - 1
        }
        return lo.coerceAtMost(edges.lastIndex - 1)
    }
    return (indexAt(start) - 1).coerceAtLeast(0)..(indexAt(end) + 1).coerceAtMost(edges.lastIndex - 1)
}
