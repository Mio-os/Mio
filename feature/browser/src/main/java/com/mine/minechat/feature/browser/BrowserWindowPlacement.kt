package com.mine.minechat.feature.browser

import kotlin.math.max

/** Margins in the page's own pixels (the fixed viewport = the 100% basis). The page's single scale draws them
 * once, so a shrunk window shrinks the avoidance together with the page instead of keeping screen-pixel offsets.
 */
internal data class BrowserPageInsets(
    val left: Float, val top: Float, val right: Float, val bottom: Float, val touch: Float, val edge: Float,
)

/** Control row rect, page-relative: system-bar insets counted once, plus one page edge on the sides.
 * Never clamped back to the screen's safe area — a scaled-down page keeps its controls inside itself.
 */
internal fun browserControlArea(viewport: BrowserWindowSize, insets: BrowserPageInsets): BrowserWindowBounds {
    val x = insets.left + insets.edge
    val y = insets.top
    return BrowserWindowBounds(
        x, y,
        max(0f, viewport.width - x - insets.right - insets.edge),
        max(0f, viewport.height - y - insets.bottom - insets.edge),
    )
}

/** The collapsed capsule is a screen affordance, not page content, so it keeps host-space safe bounds. */
internal fun browserSafeBounds(
    full: BrowserWindowSize, left: Float, top: Float, right: Float, bottom: Float,
): BrowserWindowBounds = BrowserWindowBounds(
    left, top, max(0f, full.width - left - right), max(0f, full.height - top - bottom),
)
