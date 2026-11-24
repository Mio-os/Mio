package com.mine.mio.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserInputTransformTest {
    @Test fun `half-size window maps a touch back to the original webpage point`() {
        assertPoint(300f, 480f, BrowserInputTransform(.5f, 0f, 0f, .5f).inverse().map(150f, 240f))
    }

    @Test fun `both fingers retain their logical pinch separation`() {
        val transform = BrowserInputTransform(.72f, 0f, 0f, .72f).inverse()
        assertPoint(100f, 200f, transform.map(72f, 144f))
        assertPoint(300f, 400f, transform.map(216f, 288f))
    }

    @Test fun `ancestor drawer transform is inverted along with browser scale`() {
        val transform = BrowserInputTransform(.9f * .7f, 0f, 0f, .9f * .7f)
        val screen = transform.map(123f, 456f)
        assertPoint(123f, 456f, transform.inverse().map(screen.first, screen.second))
    }

    @Test fun `degenerate zero matrix falls back to identity safely`() {
        val inv = BrowserInputTransform(0f, 0f, 0f, 0f).inverse()
        assertPoint(42f, 84f, inv.map(42f, 84f))
        assertTrue(inv.xx == 1f && inv.yy == 1f)
    }

    private fun assertPoint(x: Float, y: Float, point: Pair<Float, Float>) {
        assertEquals(x, point.first, .001f)
        assertEquals(y, point.second, .001f)
    }
}
