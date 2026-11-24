package com.mine.mio.feature.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

// 浏览器真实尺寸重排几何与独立小窗比例（9:16 / 3:4 / 16:9）契约测试。
class BrowserWindowGeometryTest {
    // 典型 20:9 手机屏幕
    private val phone = BrowserWindowSize(400f, 890f)
    private val initial = BrowserWindowGeometry.initial(phone)

    @Test fun `新开浏览器默认独立 9 比 16 小窗，一键可切全屏铺满`() {
        val opened = BrowserWindowGeometry.initial(phone)
        assertEquals(BrowserWindowMode.Floating, opened.mode)
        val floating = opened.displayed(phone)
        assertTrue(floating.width < phone.width)
        val screenRatio = phone.width / phone.height
        val floatingRatio = floating.width / floating.height
        assertEquals(BrowserWindowAspect.Portrait9x16.ratio, floatingRatio, 0.01f)
        assertNotEquals(screenRatio, floatingRatio, 0.05f)

        val maximized = opened.toggleMaximized()
        assertEquals(BrowserWindowMode.Maximized, maximized.mode)
        assertEquals(BrowserWindowBounds(0f, 0f, 400f, 890f), maximized.displayed(phone))
    }

    @Test fun `切换小窗比例 9 比 16、3 比 4、16 比 9 均精确保持目标比例并落在宿主内`() {
        var win = initial
        for (aspect in BrowserWindowAspect.entries) {
            win = win.setAspect(aspect, phone)
            assertEquals(BrowserWindowMode.Floating, win.mode)
            assertEquals(aspect, win.aspect)
            val rect = win.displayed(phone)
            assertEquals(aspect.ratio, rect.width / rect.height, 0.01f)
            assertInside(rect, phone)
        }
    }

    @Test fun `拖动移动不改变小窗尺寸与比例且严禁越出宿主边界`() {
        val before = initial.displayed(phone)
        val moved = initial.move(-25f, 100f, phone)
        assertEquals(before.width, moved.displayed(phone).width, 0.01f)
        assertEquals(before.height, moved.displayed(phone).height, 0.01f)
        assertInside(moved.displayed(phone), phone)

        for (x in listOf(-10_000f, 10_000f)) for (y in listOf(-10_000f, 10_000f)) {
            assertInside(initial.move(x, y, phone).displayed(phone), phone)
        }
    }

    @Test fun `向内缩放破阈值自动收成胶囊，还原保持可用小窗尺寸`() {
        val collapsed = initial.resize(-10_000f, -10_000f, phone)
        assertEquals(BrowserWindowMode.Minimized, collapsed.mode)
        val restored = collapsed.restore()
        assertEquals(BrowserWindowMode.Floating, restored.mode)
        assertTrue(restored.displayed(phone).width >= BrowserWindowGeometry.collapseWidth(phone) - 1f)
        assertInside(restored.displayed(phone), phone)
    }

    @Test fun `最大化与还原精确恢复小窗位置和比例`() {
        val placed = initial.setAspect(BrowserWindowAspect.Landscape16x9, phone).move(-20f, 80f, phone)
        val maximized = placed.toggleMaximized()
        assertEquals(BrowserWindowBounds(0f, 0f, phone.width, phone.height), maximized.displayed(phone))
        assertEquals(placed, maximized.toggleMaximized())
    }

    @Test fun `键盘弹起仅临时投影避让，不覆盖用户保存的小窗位姿`() {
        val before = initial.displayed(phone)
        val keyboardArea = phone.copy(height = 360f)
        val projected = initial.displayed(keyboardArea)
        assertInside(projected, keyboardArea)
        assertEquals(before, initial.displayed(phone))
    }

    @Test fun `全屏拖动顶栏立即退回小窗并落在宿主内`() {
        val moved = initial.toggleMaximized().beginMove(phone)
        assertEquals(BrowserWindowMode.Floating, moved.mode)
        assertInside(moved.displayed(phone), phone)
    }

    @Test fun `随机拖拽缩放与宿主变化始终保持合法非负尺寸并落在宿主内`() {
        val random = Random(42)
        var win = initial
        repeat(500) {
            val host = BrowserWindowSize(random.nextInt(180, 1200).toFloat(), random.nextInt(180, 2000).toFloat())
            if (win.mode == BrowserWindowMode.Minimized) win = win.restore()
            if (it % 10 == 0) win = win.setAspect(BrowserWindowAspect.entries[it % 3], host)
            win = win.move(random.nextFloat() * 1600f - 800f, random.nextFloat() * 1600f - 800f, host)
                .resize(random.nextFloat() * 800f - 400f, random.nextFloat() * 800f - 400f, host)
            val rect = win.displayed(host)
            assertInside(rect, host)
        }
    }

    private fun assertInside(rect: BrowserWindowBounds, host: BrowserWindowSize) {
        assertTrue(rect.width > 0f && rect.height > 0f)
        assertTrue(rect.x >= 0f && rect.y >= 0f)
        assertTrue(rect.right <= host.width + 0.01f)
        assertTrue(rect.bottom <= host.height + 0.01f)
    }
}
