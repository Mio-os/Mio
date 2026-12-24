package com.mine.mio.core.contentui.render

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow

/** The outer reading surface owns scrolling. Large children share its visible window. */
class ContentViewport {
    internal val bounds = mutableStateOf<Rect?>(null)

    /**
     * Last outer scroll direction (non-reactive so pixel scrolls never trigger recomposition):
     * `< 0` = scrolling up toward older history (new items enter from top edge -> tail visible first),
     * `> 0` = scrolling down toward newer tail (new items enter from bottom edge -> head visible first),
     * `0` = neutral / initial top-down layout.
     */
    @Volatile
    var scrollDirection: Int = 0
        private set

    /**
     * Active outer drag/fling state (non-reactive so scrolling never triggers recomposition).
     * Allows cold heavy leaves (e.g. cold tables) to defer off-thread during active fling.
     */
    @Volatile
    var isScrolling: Boolean = false
        private set

    fun update(coordinates: LayoutCoordinates) { bounds.value = coordinates.boundsInWindow() }
    fun updateBounds(rect: Rect?) { bounds.value = rect }
    fun boundsInWindow(): Rect? = bounds.value

    fun setScrolling(active: Boolean) {
        isScrolling = active
    }

    fun recordScrollDelta(deltaPx: Float) {
        if (deltaPx < -0.5f) scrollDirection = -1
        else if (deltaPx > 0.5f) scrollDirection = 1
    }

    /** Reset direction to neutral when switching sessions so prior upward scroll cannot poison the new session's first measure. */
    fun resetScrollDirection() {
        scrollDirection = 0
    }
}
val LocalContentViewport = compositionLocalOf<ContentViewport?> { null }

/** Available inner content width in pixels provided by virtualized hosts when known. */
internal val LocalAvailableContentWidthPx = compositionLocalOf { 0 }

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
