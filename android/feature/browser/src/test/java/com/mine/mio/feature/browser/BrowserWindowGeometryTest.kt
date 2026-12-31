package com.mine.mio.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

// 紧凑默认比例、根坐标 1:1 跟手缩放、缩到最小不松手继续拉大不失控、松手结算收胶囊与全屏回归。
class BrowserWindowGeometryTest {
    private val phone = BrowserWindowSize(400f, 890f)
    private val initial = BrowserWindowGeometry.initial(phone, topMargin = 80f, endMargin = 12f)

    @Test fun `首次打开默认紧凑 2 比 3 右上角小窗而非细长 20 比 9，全屏铺满整屏`() {
        assertEquals(BrowserWindowMode.Floating, initial.mode)
        assertEquals(BrowserWindowAspect.Compact2x3, initial.aspect)
        val placed = initial.displayed(phone)
        assertEquals(1.5f, placed.height / placed.width, .01f, "高宽比应接近 1.5:1 系统小窗比例")
        assertTrue(placed.x > phone.width * .30f, "默认靠右停靠，不遮挡左侧聊天主区")
        assertInside(placed, phone)

        val maximized = initial.toggleMaximized()
        assertEquals(BrowserWindowMode.Maximized, maximized.mode)
        val fullPlaced = maximized.displayed(phone)
        assertEquals(1f, fullPlaced.scale, .001f)
        assertEquals(BrowserWindowBounds(0f, 0f, phone.width, phone.height), fullPlaced.bounds)
    }

    @Test fun `底边根坐标总位移 1 比 1 精确跟手且不改逻辑视口`() {
        val before = initial.displayed(phone)
        val grown = initial.resizeBottomFrom(120f, phone)
        assertEquals(initial.viewport, grown.viewport, "拖放缩放不得改逻辑视口（防止网页重排）")
        val after = grown.displayed(phone)
        assertEquals(before.height + 120f, after.height, .5f, "底边下移 120px 窗口高度必须精确增加 120px（1:1 跟手）")
        assertEquals(before.width / before.height, after.width / after.height, .005f)
        assertInside(after, phone)
    }

    @Test fun `缩破下限不松手继续往下拉顺滑放大不切最小化，松手才收胶囊`() {
        val shrunk = initial.resizeBottomFrom(-10_000f, phone)
        assertEquals(BrowserWindowMode.Floating, shrunk.mode, "拖动途中不强切最小化，防止手势中断")
        assertTrue(shrunk.pendingCollapse, "低于 30% 阈值进入待收起视觉反馈态")

        // 手指不松开直接往下滑回 +80px：从同一按下快照恢复大尺寸
        val recovered = initial.resizeBottomFrom(80f, phone)
        assertEquals(BrowserWindowMode.Floating, recovered.mode)
        assertFalse(recovered.pendingCollapse)
        assertEquals(initial.displayed(phone).height + 80f, recovered.displayed(phone).height, .5f)

        // 若在低于阈值时松手：结算收成胶囊，还原保持可用 30% 比例
        val settled = shrunk.settleResize(phone)
        assertEquals(BrowserWindowMode.Minimized, settled.mode)
        val restored = settled.restore()
        assertEquals(BrowserWindowMode.Floating, restored.mode)
        assertEquals(BrowserWindowGeometry.collapseScale, restored.scale, .001f)
        assertInside(restored.displayed(phone), phone)
    }

    @Test fun `拖动左下角与右下角均按等比缩放并落在宿主内`() {
        val leftGrown = initial.resizeCornerFrom(-40f, 80f, fromLeft = true, phone)
        assertEquals(initial.viewport, leftGrown.viewport)
        assertTrue(leftGrown.scale > initial.scale)
        assertInside(leftGrown.displayed(phone), phone)

        val rightShrunk = leftGrown.resizeCornerFrom(-30f, -60f, fromLeft = false, phone)
        assertEquals(initial.viewport, rightShrunk.viewport)
        assertTrue(rightShrunk.scale < leftGrown.scale)
        assertInside(rightShrunk.displayed(phone), phone)
    }

    @Test fun `切换逻辑屏比例 2 比 3、3 比 4、9 比 16、16 比 9 均精确且不越界`() {
        var win = initial
        for (aspect in BrowserWindowAspect.entries) {
            win = win.setAspect(aspect, phone)
            assertEquals(BrowserWindowMode.Floating, win.mode)
            assertEquals(aspect, win.aspect)
            assertEquals(aspect.ratio, win.viewport.width / win.viewport.height, .01f)
            assertInside(win.displayed(phone), phone)
        }
    }

    @Test fun `键盘弹起时若小窗已在键盘上方则原地不动，被挡住才上移最小距离且不覆盖保存位姿`() {
        val before = initial.displayed(phone)
        // 小窗 bottom ≈ 80 + 372 = 452，键盘 300px 后可用高 590 > 452 → 必须原地一动不动
        val clear = initial.displayedForKeyboard(phone, keyboardPx = 300f, safeTop = 40f)
        assertEquals(before, clear, "小窗远高于键盘时不得被顶起或缩放")

        // 把小窗移到靠近底部被键盘挡住：只上移刚好避开键盘的最小距离，不缩小比例
        val low = initial.moveFrom(0f, 400f, phone)
        val lowBefore = low.displayed(phone)
        val shifted = low.displayedForKeyboard(phone, keyboardPx = 300f, safeTop = 40f)
        assertEquals(lowBefore.scale, shifted.scale, .001f, "上移能避开时不得缩小比例")
        assertEquals(phone.height - 300f, shifted.y + shifted.height, .5f)
        assertEquals(lowBefore, low.displayed(phone), "键盘收起后原保存位姿完好无损")
    }

    @Test fun `全屏拖动顶栏立即退回小窗并落在宿主内`() {
        val moved = initial.toggleMaximized().beginMove(phone)
        assertEquals(BrowserWindowMode.Floating, moved.mode)
        assertInside(moved.displayed(phone), phone)
    }

    @Test fun `顶部三点全屏隐藏_缩太小渐隐禁菜单_放大后随比例动态增长`() {
        val full = browserTopHandleVisual(scale = 1f, maximized = true)
        assertEquals(0f, full.alpha, 0.001f)
        assertFalse(full.menuAllowed)

        val mini = browserTopHandleVisual(scale = .36f, maximized = false)
        assertEquals(0f, mini.alpha, 0.001f)
        assertFalse(mini.menuAllowed)

        val mid = browserTopHandleVisual(scale = .50f, maximized = false)
        assertTrue(mid.alpha in 0.5f..0.9f)
        assertTrue(mid.menuAllowed)

        val large = browserTopHandleVisual(scale = .90f, maximized = false)
        assertEquals(1f, large.alpha, 0.001f)
        assertTrue(large.menuAllowed)
        assertTrue(large.dotRadiusDp > mid.dotRadiusDp)
        assertTrue(large.dotGapDp > mid.dotGapDp)
    }

    @Test fun `随机拖拽底边和角部缩放始终保合法尺寸并落在宿主内`() {
        val random = Random(42)
        var win = initial
        repeat(400) {
            val host = BrowserWindowSize(random.nextInt(220, 1200).toFloat(), random.nextInt(260, 2000).toFloat())
            if (win.mode == BrowserWindowMode.Minimized) win = win.restore()
            if (it % 15 == 0) win = win.setAspect(BrowserWindowAspect.entries[it % BrowserWindowAspect.entries.size], host)
            win = win.moveFrom(random.nextFloat() * 1200f - 600f, random.nextFloat() * 1200f - 600f, host)
            win = when (it % 3) {
                0 -> win.resizeBottomFrom(random.nextFloat() * 600f - 300f, host).settleResize(host)
                1 -> win.resizeCornerFrom(random.nextFloat() * 400f - 200f, random.nextFloat() * 400f - 200f, true, host).settleResize(host)
                else -> win.resizeCornerFrom(random.nextFloat() * 400f - 200f, random.nextFloat() * 400f - 200f, false, host).settleResize(host)
            }
            assertInside(win.displayed(host), host)
        }
    }

    private fun assertInside(placed: BrowserWindowPlacementState, host: BrowserWindowSize) {
        assertTrue(placed.width > 0f && placed.height > 0f)
        assertTrue(placed.x >= -0.01f && placed.y >= -0.01f)
        assertTrue(placed.x + placed.width <= host.width + 0.5f)
        assertTrue(placed.y + placed.height <= host.height + 0.5f)
    }
}
