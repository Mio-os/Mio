package com.mine.minechat.feature.browser

import kotlin.math.max
import kotlin.math.min

/** Insets constrain controls only. Page measurement and scale always use the full host. */
internal fun browserControlBounds(
    page: BrowserWindowBounds, safe: BrowserWindowBounds, touchSize: Float, edge: Float,
): BrowserWindowBounds {
    val margin = min(edge, min(safe.width, safe.height) / 4f)
    val left = safe.x + margin
    val top = safe.y + margin
    val right = safe.right - margin
    val bottom = safe.bottom - margin
    val width = (page.width - edge * 2f).coerceIn(min(touchSize * 3f, right - left), right - left)
    val minHeight = min(touchSize * 2f, bottom - top)
    val x = (page.x + (page.width - width) / 2f).coerceIn(left, right - width)
    val y = (page.y + edge).coerceIn(top, bottom - minHeight)
    val end = (page.bottom - edge).coerceIn(y + minHeight, bottom)
    return BrowserWindowBounds(x, y, width, end - y)
}

internal fun browserSafeBounds(
    full: BrowserWindowSize, left: Float, top: Float, right: Float, bottom: Float,
): BrowserWindowBounds = BrowserWindowBounds(
    left, top, max(0f, full.width - left - right), max(0f, full.height - top - bottom),
)
