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
    fun boundsInWindow(): Rect? = bounds.value
}
val LocalContentViewport = compositionLocalOf<ContentViewport?> { null }

internal fun visibleTableRows(tops: IntArray, top: Float, bottom: Float): IntRange {
    if (tops.size < 2) return IntRange.EMPTY
    fun rowAt(y: Float): Int {
        var lo = 0
        var hi = tops.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (tops[mid] <= y) lo = mid else hi = mid - 1
        }
        return lo.coerceAtMost(tops.lastIndex - 1)
    }
    return (rowAt(top) - 1).coerceAtLeast(0)..(rowAt(bottom) + 1).coerceAtMost(tops.lastIndex - 1)
}
