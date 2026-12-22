package com.mine.mio.feature.browser

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.mine.mio.core.browser.BrowserStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Chrome 风格内置浏览器外壳单测：1A 网页防撞触锁、三点依次呼吸波浪顺序、网址清洗与地址栏位置持久化。 */
class BrowserChromeUiTest {

    @Test fun `方案 1A 网页防撞触锁仅在 AI 操控且未接管未点选时开启`() {
        assertTrue(isAiWebTouchLocked(BrowserStatus.Working, manual = false, picking = false))

        assertFalse(isAiWebTouchLocked(BrowserStatus.Working, manual = true, picking = false))
        assertFalse(isAiWebTouchLocked(BrowserStatus.Working, manual = false, picking = true))
        assertFalse(isAiWebTouchLocked(BrowserStatus.Ready, manual = false, picking = false))
        assertFalse(isAiWebTouchLocked(BrowserStatus.Loading, manual = false, picking = false))
        assertFalse(isAiWebTouchLocked(BrowserStatus.Manual, manual = true, picking = false))
        assertFalse(isAiWebTouchLocked(BrowserStatus.NeedsVisiblePage, manual = false, picking = false))
        assertFalse(isAiWebTouchLocked(BrowserStatus.Failed, manual = false, picking = false))
    }

    @Test fun `顶部三点 AI 呼吸按第 1 到第 2 到第 3 点依次错峰起伏且落在 0 到 1`() {
        val peakPhase = IntArray(3) { -1 }
        val peakVal = FloatArray(3) { -1f }
        for (step in 0 until 200) {
            val phase = step / 200f
            for (dot in 0..2) {
                val intensity = sequentialDotWaveIntensity(phase, dot)
                assertTrue(intensity in 0f..1f, "呼吸强度越界: dot=$dot phase=$phase val=$intensity")
                if (intensity > peakVal[dot]) {
                    peakVal[dot] = intensity
                    peakPhase[dot] = step
                }
            }
        }
        assertTrue(peakVal[0] > 0.98f && peakVal[1] > 0.98f && peakVal[2] > 0.98f)
        assertTrue(peakPhase[0] < peakPhase[1], "第 1 点应先于第 2 点达峰: ${peakPhase[0]} vs ${peakPhase[1]}")
        assertTrue(peakPhase[1] < peakPhase[2], "第 2 点应先于第 3 点达峰: ${peakPhase[1]} vs ${peakPhase[2]}")
    }

    @Test fun `地址栏精简展示去掉协议头、www 与查询参数并保留中文路径`() {
        assertEquals("", formatDisplayAddress(""))
        assertEquals("", formatDisplayAddress("   "))
        assertEquals("google.com", formatDisplayAddress("https://www.google.com/"))
        assertEquals("github.com/octocat/Hello-World", formatDisplayAddress("https://github.com/octocat/Hello-World?tab=1#top"))
        assertEquals("zh.wikipedia.org/wiki/浏览器", formatDisplayAddress("https://zh.wikipedia.org/wiki/浏览器"))
        assertEquals("127.0.0.1:8080/api", formatDisplayAddress("http://127.0.0.1:8080/api/"))
        assertEquals("about:blank", formatDisplayAddress("about:blank"))
    }

    @Test fun `地址栏默认顶部并可切换底部，经 Saver 往返恢复保持位置与默认折叠态`() {
        val phone = BrowserWindowSize(400f, 890f)
        val state = BrowserWindowState(BrowserWindowGeometry.initial(phone))
        assertEquals(BrowserBarPosition.Top, state.barPosition)

        state.barPosition = BrowserBarPosition.Bottom
        state.overflowMenuOpen = true
        state.targetsSheetOpen = true
        val saved = with(BrowserWindowState.Saver) { SaverScope { true }.save(state) }
        assertNotNull(saved)

        val restored = BrowserWindowState.Saver.restore(saved!!)
        assertNotNull(restored)
        assertEquals(BrowserBarPosition.Bottom, restored!!.barPosition)
        assertEquals(state.geometry.aspect, restored.geometry.aspect)
        assertEquals(state.geometry.mode, restored.geometry.mode)
        assertFalse(restored.overflowMenuOpen)
        assertFalse(restored.targetsSheetOpen)
    }

    @Test fun `切换标签页或收起浮层会互斥清理菜单、编辑与元素抽屉`() {
        val state = BrowserWindowState(BrowserWindowGeometry.initial(BrowserWindowSize(400f, 890f)))
        state.editingUrl = true
        state.topMenuExpanded = true
        state.overflowMenuOpen = true
        state.targetsSheetOpen = true

        state.togglePage(BrowserWindowPage.Tabs)
        assertEquals(BrowserWindowPage.Tabs, state.page)
        assertFalse(state.editingUrl)
        assertFalse(state.topMenuExpanded)
        assertFalse(state.overflowMenuOpen)
        assertFalse(state.targetsSheetOpen)

        state.togglePage(BrowserWindowPage.Tabs)
        assertEquals(BrowserWindowPage.Web, state.page)
    }

    @Test fun `紧凑徽标文字样式显式锁定行高等于字号并关闭字体留白以保绝对上下左右居中`() {
        val style = compactBadgeTextStyle(11.sp, Color.Black)
        assertEquals(11.sp, style.fontSize)
        assertEquals(11.sp, style.lineHeight)
        assertEquals(TextAlign.Center, style.textAlign)
        assertEquals(false, style.platformStyle?.paragraphStyle?.includeFontPadding)
        assertEquals(LineHeightStyle.Alignment.Center, style.lineHeightStyle?.alignment)
        assertEquals(LineHeightStyle.Trim.Both, style.lineHeightStyle?.trim)
    }
}
