package com.mine.minechat.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserWindowPlacementTest {
    private val full = BrowserWindowSize(400f, 800f)
    private val safe = browserSafeBounds(full, 20f, 30f, 20f, 40f)

    @Test fun `full screen page covers system bar backgrounds while controls stay inside safe area`() {
        val page = BrowserWindowGeometry.initial(full).bounds(full)
        assertEquals(BrowserWindowBounds(0f, 0f, 400f, 800f), page)
        val controls = browserControlBounds(page, safe, 48f, 8f)
        assertEquals(BrowserWindowBounds(28f, 38f, 344f, 714f), controls)
        assertInside(controls, safe)
    }

    @Test fun `thirty percent page keeps three nonoverlapping touch targets without increasing page size`() {
        val page = BrowserWindowBounds(0f, 0f, 120f, 240f)
        val controls = browserControlBounds(page, safe, 48f, 8f)
        assertTrue(controls.width >= 48f * 3f)
        assertInside(controls, safe)
        assertEquals(120f, page.width)
        assertEquals(240f, page.height)
    }

    @Test fun `controls avoid side cutout and keyboard at every window corner`() {
        val safe = BrowserWindowBounds(40f, 25f, 320f, 300f)
        for (x in listOf(0f, 280f)) for (y in listOf(0f, 560f)) {
            assertInside(browserControlBounds(BrowserWindowBounds(x, y, 120f, 240f), safe, 48f, 8f), safe)
        }
    }

    @Test fun `extremely small remaining area never creates negative bounds`() {
        val safe = BrowserWindowBounds(10f, 20f, 30f, 40f)
        val controls = browserControlBounds(BrowserWindowBounds(0f, 0f, 400f, 800f), safe, 48f, 8f)
        assertInside(controls, safe)
        assertTrue(controls.width >= 0f && controls.height >= 0f)
    }

    private fun assertInside(bounds: BrowserWindowBounds, safe: BrowserWindowBounds) {
        assertTrue(bounds.x >= safe.x && bounds.y >= safe.y)
        assertTrue(bounds.right <= safe.right && bounds.bottom <= safe.bottom)
    }
}
