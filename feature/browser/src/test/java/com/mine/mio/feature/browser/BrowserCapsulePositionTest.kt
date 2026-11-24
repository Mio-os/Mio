package com.mine.mio.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BrowserCapsulePositionTest {
    private val full = BrowserWindowSize(400f, 800f)
    private val safe = BrowserWindowBounds(20f, 30f, 360f, 730f)
    private val capsule = BrowserWindowSize(200f, 48f)
    private val opened = BrowserWindowGeometry.initial(full)

    @Test fun `capsule moves on both axes and remembers exact position across full screen cycles`() {
        val moved = opened.toggleMaximized().minimize(full).moveCapsule(70f, 200f, safe, capsule)
        val expected = BrowserWindowBounds(90f, 230f, 200f, 48f)
        assertEquals(expected, moved.capsuleBounds(safe, capsule))
        var window = moved
        repeat(5) {
            window = window.restore()
            assertEquals(BrowserWindowMode.Maximized, window.mode)
            window = window.minimize(full)
            assertEquals(expected, window.capsuleBounds(safe, capsule))
        }
    }

    @Test fun `capsule clamps all four edges to interactive safe bounds`() {
        val moved = opened.minimize(full).moveCapsule(10000f, 10000f, safe, capsule)
        assertEquals(BrowserWindowBounds(180f, 712f, 200f, 48f), moved.capsuleBounds(safe, capsule))
        val reversed = moved.moveCapsule(-10000f, -10000f, safe, capsule)
        assertEquals(BrowserWindowBounds(20f, 30f, 200f, 48f), reversed.capsuleBounds(safe, capsule))
        assertEquals(opened.floating, reversed.floating)
    }

    @Test fun `floating and capsule placement stay independent through maximize restore and resize collapse`() {
        val placed = opened.move(-60f, 100f, full).resize(-20f, -40f, full)
        val moved = placed.minimize(full).moveCapsule(-40f, 220f, safe, capsule)
        val maximized = moved.restore().toggleMaximized()
        assertEquals(placed.floating, maximized.toggleMaximized().floating)
        val collapsed = maximized.resize(-10000f, -10000f, full)
        assertEquals(moved.capsulePosition, collapsed.capsulePosition)
        assertEquals(moved.capsuleBounds(safe, capsule), collapsed.capsuleBounds(safe, capsule))
    }

    @Test fun `keyboard and rotated safe bounds project without overwriting either coordinate`() {
        val moved = opened.minimize(full).moveCapsule(150f, 600f, safe, capsule)
        val small = BrowserWindowBounds(40f, 30f, 240f, 250f)
        assertEquals(BrowserWindowBounds(80f, 232f, 200f, 48f), moved.capsuleBounds(small, capsule))
        val collapsed = moved.restore().minimize(BrowserWindowSize(280f, 280f))
        assertEquals(moved.capsuleBounds(safe, capsule), collapsed.capsuleBounds(safe, capsule))
        assertEquals(moved.capsulePosition, collapsed.capsulePosition)
    }

    @Test fun `capsule can move left again after reaching right edge`() {
        val right = opened.minimize(full).moveCapsule(10000f, 200f, safe, capsule)
        val atRight = right.capsuleBounds(safe, capsule)
        assertEquals(180f, atRight.x)
        val left = right.moveCapsule(-80f, -100f, safe, capsule)
        assertEquals(atRight.copy(x = 100f, y = atRight.y - 100f), left.capsuleBounds(safe, capsule))
    }
}
