package com.mine.minechat.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class BrowserWindowGeometryTest {
    private val area = BrowserWindowSize(400f, 800f)
    private val initial = BrowserWindowGeometry.initial(area).toggleMaximized()

    @Test fun `new browser fills the entire host and has a usable floating restore pose`() {
        val opened = BrowserWindowGeometry.initial(area)
        assertEquals(BrowserWindowMode.Maximized, opened.mode)
        assertEquals(BrowserWindowBounds(0f, 0f, 400f, 800f), opened.bounds(area))
        assertTrue(opened.toggleMaximized().bounds(area).width < area.width)
        assertEquals(area, opened.toggleMaximized().viewport)
    }

    @Test fun `moving does not alter the logical viewport or scale`() {
        val moved = initial.move(-25f, 100f, area)
        assertEquals(area, moved.viewport)
        assertEquals(initial.floating.scale, moved.floating.scale)
        assertInside(moved, area)
    }

    @Test fun `window scaling preserves the page aspect ratio and original viewport`() {
        val changed = initial.resize(-50f, -200f, area)
        assertEquals(area, changed.viewport)
        assertEquals(.5f, changed.bounds(area).width / changed.bounds(area).height, .0001f)
        assertTrue(changed.floating.scale < initial.floating.scale)
    }

    @Test fun `drag cannot move any window edge outside the full host`() {
        for (x in listOf(-10_000f, 10_000f)) for (y in listOf(-10_000f, 10_000f)) {
            assertInside(initial.move(x, y, area), area)
        }
    }

    @Test fun `resizing anchors the top left and clamps both bottom and right`() {
        val changed = initial.resize(10_000f, 10_000f, area)
        assertEquals(initial.floating.x, changed.floating.x)
        assertEquals(initial.floating.y, changed.floating.y)
        assertInside(changed, area)
    }

    @Test fun `window can shrink continuously below its initial size to thirty percent`() {
        var window = initial.move(-1000f, -1000f, area)
        for (scale in listOf(.65f, .5f, .4f, .31f)) {
            val delta = scale - window.floating.scale
            window = window.resize(delta * area.width, delta * area.height, area)
            assertEquals(BrowserWindowMode.Floating, window.mode)
            assertEquals(scale, window.floating.scale, .0001f)
            assertEquals(area, window.viewport)
        }
    }

    @Test fun `thirty percent remains visible but crossing it collapses and restores to thirty percent`() {
        val atThreshold = initial.copy(floating = BrowserWindowPose(40f, 80f, .3f))
        assertEquals(BrowserWindowMode.Floating, atThreshold.resize(0f, 0f, area).mode)
        val collapsed = atThreshold.resize(-1f, -2f, area)
        assertEquals(BrowserWindowMode.Minimized, collapsed.mode)
        assertEquals(BrowserWindowPose(40f, 80f, .3f), collapsed.restore().displayed(area))
        assertEquals(area, collapsed.viewport)
    }

    @Test fun `large inward resize collapses without storing a negative or invisible size`() {
        val collapsed = initial.toggleMaximized().resize(-10000f, -10000f, area)
        assertEquals(BrowserWindowMode.Minimized, collapsed.mode)
        assertEquals(.3f, collapsed.restore().floating.scale)
        assertInside(collapsed.restore(), area)
    }

    @Test fun `collapse threshold is a ratio independent of screen width and density`() {
        for (size in listOf(BrowserWindowSize(360f, 800f), BrowserWindowSize(1440f, 3200f))) {
            val opened = BrowserWindowGeometry.initial(size)
            val shrunk = opened.resize(-size.width * .65f, -size.height * .65f, size)
            assertEquals(BrowserWindowMode.Floating, shrunk.mode)
            assertEquals(.35f, shrunk.floating.scale, .0001f)
            assertEquals(BrowserWindowMode.Minimized, shrunk.resize(-size.width * .06f, -size.height * .06f, size).mode)
        }
    }

    @Test fun `maximize and restore recover the exact user pose`() {
        val placed = initial.move(-20f, 30f, area)
        val maximized = placed.toggleMaximized()
        assertEquals(1f, maximized.displayed(area).scale)
        assertEquals(placed, maximized.toggleMaximized())
    }

    @Test fun `minimizing and restoring does not replace the saved floating pose`() {
        val minimized = initial.minimize(area)
        assertEquals(initial.floating, minimized.floating)
        assertEquals(BrowserWindowMode.Minimized, minimized.mode)
        assertEquals(BrowserWindowMode.Floating, minimized.restore().mode)
        assertEquals(initial.floating, minimized.restore().floating)
    }

    @Test fun `minimizing a maximized window resumes maximized then restores previous size`() {
        val resumed = initial.toggleMaximized().minimize(area).restore()
        assertEquals(BrowserWindowMode.Maximized, resumed.mode)
        assertEquals(initial.floating, resumed.toggleMaximized().floating)
    }

    @Test fun `keyboard only projects into the remaining area and does not overwrite user placement`() {
        val before = initial.displayed(area)
        assertEquals(BrowserWindowMode.Floating, initial.mode)
        val keyboardArea = area.copy(height = 320f)
        assertInside(initial, keyboardArea)
        assertInside(initial, area.copy(height = 100f))
        assertEquals(BrowserWindowMode.Floating, initial.mode)
        assertEquals(area, initial.viewport)
        assertEquals(before, initial.displayed(area))
    }

    @Test fun `keyboard space below minimum size still fits without negative range`() {
        val tiny = BrowserWindowSize(120f, 80f)
        val resized = initial.resize(100f, -500f, tiny)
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

    @Test fun `random movement resize and host changes retain containment and viewport`() {
        val random = Random(91)
        var window = initial
        repeat(1000) {
            val host = BrowserWindowSize(random.nextInt(100, 1200).toFloat(), random.nextInt(60, 2000).toFloat())
            if (window.mode == BrowserWindowMode.Minimized) window = window.restore()
            window = window.move(random.nextFloat() * 2000f - 1000f, random.nextFloat() * 2000f - 1000f, host)
                .resize(random.nextFloat() * 1000f - 500f, random.nextFloat() * 1000f - 500f, host)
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
