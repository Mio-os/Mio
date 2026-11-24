package com.mine.mio.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

// 两层封装外层自由小窗几何契约测试：固定逻辑视口永不随拖放缩放重排，全屏/小窗/底边缩放/下角缩放与键盘避让。
class BrowserWindowGeometryTest {
    private val phone = BrowserWindowSize(400f, 890f)
    private val chromeH = 34f
    private val initial = BrowserWindowGeometry.initial(phone, topMargin = 80f, endMargin = 12f)

    @Test fun `首次打开默认右上角等比小窗，逻辑视口保持完整手机尺寸，切全屏零重排铺满`() {
        assertEquals(BrowserWindowMode.Floating, initial.mode)
        assertEquals(phone, initial.viewport)
        assertEquals(BrowserWindowGeometry.initialFloatingScale, initial.scale, .001f)
        val placed = initial.displayed(phone, chromeH)
        assertTrue(placed.x > phone.width * .35f, "默认靠右停靠，不遮挡左侧聊天主区")
        assertInside(placed, phone, chromeH)

        val maximized = initial.toggleMaximized()
        assertEquals(BrowserWindowMode.Maximized, maximized.mode)
        assertEquals(phone, maximized.viewport, "全屏与小窗共用固定逻辑视口，零重排")
        val fullPlaced = maximized.displayed(phone, 0f)
        assertEquals(1f, fullPlaced.scale, .001f)
        assertEquals(BrowserWindowBounds(0f, 0f, phone.width, phone.height), fullPlaced.bounds)
    }

    @Test fun `拖动底边缩放只改变比例且逻辑视口严格不变，宽按中心对称缩放`() {
        val before = initial.displayed(phone, chromeH)
        val beforeCenterX = before.x + before.width / 2f
        val grown = initial.resizeBottom(120f, phone, chromeH)
        assertEquals(initial.viewport, grown.viewport, "拖动缩放不得改逻辑视口（防止网页重排）")
        val after = grown.displayed(phone, chromeH)
        assertTrue(after.scale > before.scale)
        assertEquals(before.width / before.height, after.width / after.height, .005f)
        assertInside(after, phone, chromeH)
        assertTrue(kotlin.math.abs((after.x + after.width / 2f) - beforeCenterX) <= phone.width * .2f)
    }

    @Test fun `拖动左下角与右下角均按等比缩放并落在宿主内`() {
        val leftGrown = initial.resizeCorner(-40f, 80f, fromLeft = true, phone, chromeH)
        assertEquals(initial.viewport, leftGrown.viewport)
        assertTrue(leftGrown.scale > initial.scale)
        assertInside(leftGrown.displayed(phone, chromeH), phone, chromeH)

        val rightShrunk = leftGrown.resizeCorner(-30f, -60f, fromLeft = false, phone, chromeH)
        assertEquals(initial.viewport, rightShrunk.viewport)
        assertTrue(rightShrunk.scale < leftGrown.scale)
        assertInside(rightShrunk.displayed(phone, chromeH), phone, chromeH)
    }

    @Test fun `缩破下限阈值自动收成胶囊，还原保持最小可用比例且逻辑视口不变`() {
        val collapsed = initial.resizeBottom(-10_000f, phone, chromeH)
        assertEquals(BrowserWindowMode.Minimized, collapsed.mode)
        val restored = collapsed.restore()
        assertEquals(BrowserWindowMode.Floating, restored.mode)
        assertEquals(BrowserWindowGeometry.collapseScale, restored.scale, .001f)
        assertEquals(initial.viewport, restored.viewport)
        assertInside(restored.displayed(phone, chromeH), phone, chromeH)
    }

    @Test fun `切换逻辑屏比例 手机、9 比 16、3 比 4、16 比 9 均合法且不越界`() {
        var win = initial
        for (aspect in BrowserWindowAspect.entries) {
            win = win.setAspect(aspect, phone, chromeH)
            assertEquals(BrowserWindowMode.Floating, win.mode)
            assertEquals(aspect, win.aspect)
            aspect.ratio?.let { expected ->
                assertEquals(expected, win.viewport.width / win.viewport.height, .01f)
            }
            assertInside(win.displayed(phone, chromeH), phone, chromeH)
        }
    }

    @Test fun `键盘弹起仅临时投影避让，不覆盖用户保存的小窗位姿与比例`() {
        val before = initial.displayed(phone, chromeH)
        val keyboardArea = phone.copy(height = 360f)
        val projected = initial.displayed(keyboardArea, chromeH)
        assertInside(projected, keyboardArea, chromeH)
        assertEquals(before, initial.displayed(phone, chromeH))
    }

    @Test fun `全屏拖动顶栏立即退回小窗并落在宿主内`() {
        val moved = initial.toggleMaximized().beginMove(phone, chromeH)
        assertEquals(BrowserWindowMode.Floating, moved.mode)
        assertInside(moved.displayed(phone, chromeH), phone, chromeH)
    }

    @Test fun `随机拖拽底边和角部缩放始终保合法尺寸并落在宿主内`() {
        val random = Random(42)
        var win = initial
        repeat(400) {
            val host = BrowserWindowSize(random.nextInt(220, 1200).toFloat(), random.nextInt(260, 2000).toFloat())
            if (win.mode == BrowserWindowMode.Minimized) win = win.restore()
            if (it % 15 == 0) win = win.setAspect(BrowserWindowAspect.entries[it % BrowserWindowAspect.entries.size], host, chromeH)
            win = win.move(random.nextFloat() * 1200f - 600f, random.nextFloat() * 1200f - 600f, host, chromeH)
            win = when (it % 3) {
                0 -> win.resizeBottom(random.nextFloat() * 600f - 300f, host, chromeH)
                1 -> win.resizeCorner(random.nextFloat() * 400f - 200f, random.nextFloat() * 400f - 200f, true, host, chromeH)
                else -> win.resizeCorner(random.nextFloat() * 400f - 200f, random.nextFloat() * 400f - 200f, false, host, chromeH)
            }
            assertInside(win.displayed(host, chromeH), host, chromeH)
        }
    }

    private fun assertInside(placed: BrowserWindowPlacementState, host: BrowserWindowSize, chromeHeight: Float) {
        assertTrue(placed.width > 0f && placed.height > 0f)
        assertTrue(placed.x >= -0.01f && placed.y >= -0.01f)
        assertTrue(placed.x + placed.width <= host.width + 0.5f)
        assertTrue(placed.y + placed.height + chromeHeight <= host.height + 0.5f)
    }
}
