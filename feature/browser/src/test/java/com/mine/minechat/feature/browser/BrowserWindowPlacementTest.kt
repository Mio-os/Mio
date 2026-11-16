package com.mine.minechat.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserWindowPlacementTest {
    private val full = BrowserWindowSize(400f, 800f)
    // Host pixels: status bar 30 top, nav 40 bottom, no side insets; bubble 36, touch 48, page edge 8.
    private val insets = BrowserPageInsets(
        left = 0f, top = 30f, right = 0f, bottom = 40f, touch = 48f, mask = 36f, edge = 8f,
    )

    @Test fun `side gap equals one bubble diameter, measured from the visible circle`() {
        val row = browserControlArea(full, insets)
        // Touch box sits half a dead ring inside the circle; the circle's own edge carries the 36dp gap.
        assertEquals(30f, row.x)
        assertEquals(full.width - 30f, row.right)
        assertEquals(36f, circleLeft(row))
        assertEquals(full.width - 36f, circleRight(row))
        assertEquals(insets.mask, circleLeft(row))
    }

    @Test fun `top gap is the status bar inset only, so the circle is flush under it`() {
        val row = browserControlArea(full, insets)
        assertEquals(insets.top, circleTop(row))
        assertEquals(30f - 6f, row.y)
    }

    @Test fun `bottom keeps its established gap of page edge plus dead ring`() {
        val row = browserControlArea(full, insets)
        // page edge 8 + dead ring 6 — unchanged from the version the user already accepted.
        assertEquals(14f, full.height - circleBottom(row))
    }

    @Test fun `every margin and bubble shrinks with the page scale instead of staying fixed`() {
        val row = browserControlArea(full, insets)
        for (scale in listOf(1f, .75f, .3f)) {
            assertEquals(36f * scale, circleLeft(row) * scale)
            assertEquals(insets.top * scale, circleTop(row) * scale)
            assertEquals(14f * scale, (full.height - circleBottom(row)) * scale)
        }
    }

    @Test fun `a scaled-down page keeps every control inside itself`() {
        for (page in listOf(full, BrowserWindowSize(300f, 600f), BrowserWindowSize(120f, 240f))) {
            val row = browserControlArea(page, insets)
            assertTrue(row.x >= 0f && row.y >= 0f)
            assertTrue(row.right <= page.width && row.bottom <= page.height)
            assertTrue(row.width >= 0f && row.height >= 0f)
        }
    }

    @Test fun `extreme pages never produce negative control geometry`() {
        val row = browserControlArea(BrowserWindowSize(10f, 20f), insets)
        assertEquals(0f, row.width)
        assertEquals(0f, row.height)
    }

    @Test fun `capsule safe bounds are host-space and drop zero-size areas`() {
        assertEquals(BrowserWindowBounds(20f, 30f, 360f, 730f), browserSafeBounds(full, 20f, 30f, 20f, 40f))
        assertEquals(0f, browserSafeBounds(BrowserWindowSize(30f, 30f), 20f, 20f, 20f, 20f).width)
    }

    // Gaps are defined for the visible circle, so read them off the touch box plus half its dead ring.
    private fun circleLeft(row: BrowserWindowBounds) = row.x + insets.half
    private fun circleRight(row: BrowserWindowBounds) = row.right - insets.half
    private fun circleTop(row: BrowserWindowBounds) = row.y + insets.half
    private fun circleBottom(row: BrowserWindowBounds) = row.bottom - insets.half
}
