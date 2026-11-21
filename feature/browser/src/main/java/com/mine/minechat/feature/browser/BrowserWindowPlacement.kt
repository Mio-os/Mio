package com.mine.minechat.feature.browser

import kotlin.math.max

/** Everything here is stated at the 100% basis — the fixed viewport's own pixels — and the page's single scale
 * multiplies it exactly once at draw time. A 30% window therefore sees 30% of the same gap and 30% of the same icon.
 *
 * [top] is the plain status-bar inset, deliberately not `safeContent`: that one also carries the system gesture
 * insets (30dp per side on a gesture-nav device, 12dp extra on top here), which inflated every side gap.
 * Gaps are measured from the visible circle's edge, not from the 48dp touch box: the box carries a dead ring of
 * [half] around the circle, and that ring must not be folded into a margin.
 */
internal data class BrowserPageInsets(
    val top: Float, val touch: Float, val mask: Float, val edge: Float,
) {
    /** Dead ring between touch box and visible circle: (48 − 36) / 2 = 6dp at 100%. */
    val half get() = (touch - mask) / 2f

    /** Circle-edge margin used on the three sides that are not the status bar: 8dp + 6dp = 14dp. */
    val gap get() = edge + half
}

/**
 * Control row rect at 100%:
 * - left / right / bottom share one gap of [BrowserPageInsets.gap] (14dp) — the value the bottom already used, so
 *   the resize handle reads symmetric against the corners;
 * - top = the status-bar inset alone, so the circle sits flush under it (one avoidance, never two).
 * Margins are stated for the circle, so the touch box is expanded outward by [BrowserPageInsets.half].
 */
internal fun browserControlArea(viewport: BrowserWindowSize, insets: BrowserPageInsets): BrowserWindowBounds {
    val x = insets.gap - insets.half
    val y = insets.top - insets.half
    val right = viewport.width - insets.gap + insets.half
    val bottom = viewport.height - insets.gap + insets.half
    return BrowserWindowBounds(x, y, max(0f, right - x), max(0f, bottom - y))
}

/** The collapsed capsule is a screen affordance, not page content, so it keeps host-space safe bounds. */
internal fun browserSafeBounds(
    full: BrowserWindowSize, left: Float, top: Float, right: Float, bottom: Float,
): BrowserWindowBounds = BrowserWindowBounds(
    left, top, max(0f, full.width - left - right), max(0f, full.height - top - bottom),
)
