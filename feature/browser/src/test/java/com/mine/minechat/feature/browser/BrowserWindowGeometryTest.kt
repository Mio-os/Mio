package com.mine.minechat.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class BrowserWindowGeometryTest {
    private val area = BrowserWindowSize(400f, 800f)
    private val capsule = BrowserWindowSize(200f, 48f)
    private val initial = BrowserWindowGeometry.initial(area, 260f)

    @Test fun `moving does not alter the logical viewport or scale`() {
        val moved = initial.move(-25f, 100f, area)
        assertEquals(area, moved.viewport)
        assertEquals(initial.floating.scale, moved.floating.scale)
        assertInside(moved, area)
    }

    @Test fun `window scaling preserves the page aspect ratio and original viewport`() {
        val changed = initial.resize(-50f, -200f, area, 260f)
        assertEquals(area, changed.viewport)
        assertEquals(.5f, changed.bounds(area).width / changed.bounds(area).height, .0001f)
        assertTrue(changed.floating.scale < initial.floating.scale)
    }

    @Test fun `drag cannot move any window edge outside the safe host`() {
        for (x in listOf(-10_000f, 10_000f)) for (y in listOf(-10_000f, 10_000f)) {
            assertInside(initial.move(x, y, area), area)
        }
    }

    @Test fun `resizing anchors the top left and clamps both bottom and right`() {
        val changed = initial.resize(10_000f, 10_000f, area, 260f)
        assertEquals(initial.floating.x, changed.floating.x)
        assertEquals(initial.floating.y, changed.floating.y)
        assertInside(changed, area)
    }

    @Test fun `shrinking stops at minimum displayed width`() {
        val changed = initial.resize(-10_000f, -10_000f, area, 260f)
        assertEquals(260f, changed.bounds(area).width, .001f)
        assertEquals(area, changed.viewport)
    }

    @Test fun `maximize and restore recover the exact user pose`() {
        val placed = initial.move(-20f, 30f, area)
        val maximized = placed.toggleMaximized()
        assertEquals(1f, maximized.displayed(area).scale)
        assertEquals(placed, maximized.toggleMaximized())
    }

    @Test fun `minimizing and restoring does not replace the saved floating pose`() {
        val minimized = initial.minimize(area, capsule)
        assertEquals(initial.floating, minimized.floating)
        assertEquals(BrowserWindowMode.Minimized, minimized.mode)
        assertEquals(BrowserWindowMode.Floating, minimized.restore().mode)
        assertEquals(initial.floating, minimized.restore().floating)
    }

    @Test fun `minimizing a maximized window resumes maximized then restores previous size`() {
        val resumed = initial.toggleMaximized().minimize(area, capsule).restore()
        assertEquals(BrowserWindowMode.Maximized, resumed.mode)
        assertEquals(initial.floating, resumed.toggleMaximized().floating)
    }

    @Test fun `keyboard only projects into the remaining area and does not overwrite user placement`() {
        val before = initial.displayed(area)
        val keyboardArea = area.copy(height = 320f)
        assertInside(initial, keyboardArea)
        assertEquals(area, initial.viewport)
        assertEquals(before, initial.displayed(area))
    }

    @Test fun `keyboard space below minimum size still fits without negative range`() {
        val tiny = BrowserWindowSize(120f, 80f)
        val resized = initial.resize(100f, -500f, tiny, 260f)
        assertInside(resized, tiny)
        assertEquals(area, resized.viewport)
    }

    @Test fun `maximized portrait content fits a landscape host without reflow`() {
        val landscape = BrowserWindowSize(800f, 400f)
        val maximized = initial.toggleMaximized()
        assertEquals(BrowserWindowBounds(300f, 0f, 200f, 400f), maximized.bounds(landscape))
        assertEquals(area, maximized.viewport)
    }

    @Test fun `dragging a maximized window starts from restored scale`() {
        val moved = initial.toggleMaximized().beginMove(area)
        assertEquals(BrowserWindowMode.Floating, moved.mode)
        assertEquals(initial.floating.scale, moved.floating.scale)
        assertInside(moved, area)
    }

    @Test fun `capsule movement stays safe and does not move the stored full window`() {
        val minimized = initial.minimize(area, capsule).moveCapsule(10_000f, 10_000f, area, capsule)
        assertEquals(BrowserWindowBounds(200f, 752f, 200f, 48f), minimized.capsuleBounds(area, capsule))
        assertEquals(initial.floating, minimized.restore().floating)
    }

    @Test fun `random movement resize and host changes retain containment and viewport`() {
        val random = Random(91)
        var window = initial
        repeat(1000) {
            val host = BrowserWindowSize(random.nextInt(100, 1200).toFloat(), random.nextInt(60, 2000).toFloat())
            window = window.move(random.nextFloat() * 2000f - 1000f, random.nextFloat() * 2000f - 1000f, host)
                .resize(random.nextFloat() * 1000f - 500f, random.nextFloat() * 1000f - 500f, host, 260f)
            assertInside(window, host)
            assertEquals(area, window.viewport)
        }
    }

    private fun assertInside(window: BrowserWindowGeometry, host: BrowserWindowSize) {
        val bounds = window.bounds(host)
        assertTrue(bounds.width > 0 && bounds.height > 0)
        assertTrue(bounds.x >= 0 && bounds.y >= 0)
        assertTrue(bounds.x + bounds.width <= host.width + .001f)
        assertTrue(bounds.y + bounds.height <= host.height + .001f)
    }
}
