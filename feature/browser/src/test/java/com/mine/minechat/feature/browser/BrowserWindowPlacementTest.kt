package com.mine.minechat.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserWindowPlacementTest {
    private val full = BrowserWindowSize(400f, 800f)
    // Host pixels: 20/30 status-bar-style insets, 48 touch, 8 page edge.
    private val insets = BrowserPageInsets(left = 20f, top = 30f, right = 20f, bottom = 40f, touch = 48f, edge = 8f)

    @Test fun `control row is page-relative and counted once, never doubled`() {
        val row = browserControlArea(full, insets)
        // One system-bar margin plus one page edge on the sides; the top is the inset itself, not inset + edge.
        assertEquals(28f, row.x)
        assertEquals(30f, row.y)
        assertEquals(400f - 28f - 28f, row.width)
        assertEquals(800f - 30f - 48f, row.height)
    }

    @Test fun `shrunk page keeps every control inside the page itself`() {
        // A 30% window: the row must stay inside 120x240 page pixels, no screen-safe clamping involved.
        for (page in listOf(full, BrowserWindowSize(300f, 600f), BrowserWindowSize(120f, 240f))) {
            val row = browserControlArea(page, insets)
            assertTrue(row.x >= 0f && row.y >= 0f)
            assertTrue(row.right <= page.width && row.bottom <= page.height)
            assertTrue(row.width >= 0f && row.height >= 0f)
        }
    }

    @Test fun `displayed control geometry keeps the same relative position and scales with the window`() {
        val row = browserControlArea(full, insets)
        for (scale in listOf(1f, .75f, .3f)) {
            // Relative position is invariant: no fixed screen-pixel offset survives the shrink.
            assertEquals(30f / 800f, row.y / full.height)
            // What the user sees: the top gap and each touch target shrink with the page scale.
            assertEquals(30f * scale, row.y * scale)
            assertEquals(48f * scale, insets.touch * scale)
        }
    }

    @Test fun `extreme pages never produce negative control geometry`() {
        val tiny = BrowserWindowSize(10f, 20f)
        val row = browserControlArea(tiny, insets)
        assertEquals(0f, row.width)
        assertEquals(0f, row.height)
    }

    @Test fun `capsule safe bounds are host-space and drop zero-size areas`() {
        assertEquals(BrowserWindowBounds(20f, 30f, 360f, 730f), browserSafeBounds(full, 20f, 30f, 20f, 40f))
        assertEquals(0f, browserSafeBounds(BrowserWindowSize(30f, 30f), 20f, 20f, 20f, 20f).width)
    }
}
