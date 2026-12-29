package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.DesignSystemFakeBootstrapRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// ShortDoubleTapGestureLayer 三态手势回归：
// 覆盖极快双击（<40ms 不再被盲区吞掉）、常规双击、第二下微滑、单击与长按起止。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShortDoubleTapGestureLayerTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    private class Counts {
        var tap = 0
        var doubleTap = 0
        var longPress = 0
        var longPressEnd = 0
    }

    private fun mount(): Counts {
        val counts = Counts()
        compose.setContent {
            MioTheme {
                ShortDoubleTapGestureLayer(
                    onTap = { counts.tap++ },
                    onDoubleTap = { counts.doubleTap++ },
                    onLongPress = { counts.longPress++ },
                    onLongPressEnd = { counts.longPressEnd++ },
                    modifier = Modifier.size(128.dp, 47.dp).testTag("pill"),
                )
            }
        }
        return counts
    }

    @Test
    fun `极快双击 15ms 间隔稳定识别为双击而非单击`() {
        val counts = mount()
        compose.onNodeWithTag("pill").performTouchInput {
            down(center)
            advanceEventTime(30L)
            up()
            advanceEventTime(15L)
            down(center)
            advanceEventTime(30L)
            up()
        }
        compose.mainClock.advanceTimeBy(DoubleTapTimeoutMillis + 50L)
        compose.waitForIdle()
        assertEquals(1, counts.doubleTap)
        assertEquals(0, counts.tap)
        assertEquals(0, counts.longPress)
    }

    @Test
    fun `常规双击 200ms 间隔命中双击`() {
        val counts = mount()
        compose.onNodeWithTag("pill").performTouchInput {
            down(center)
            advanceEventTime(40L)
            up()
            advanceEventTime(200L)
            down(center)
            advanceEventTime(40L)
            up()
        }
        compose.mainClock.advanceTimeBy(DoubleTapTimeoutMillis + 50L)
        compose.waitForIdle()
        assertEquals(1, counts.doubleTap)
        assertEquals(0, counts.tap)
    }

    @Test
    fun `第二下带滑动也不回退成单击`() {
        val counts = mount()
        compose.onNodeWithTag("pill").performTouchInput {
            down(center)
            advanceEventTime(30L)
            up()
            advanceEventTime(60L)
            down(center)
            advanceEventTime(20L)
            moveTo(Offset(center.x, bottom + 80f))
            advanceEventTime(20L)
            up()
        }
        compose.mainClock.advanceTimeBy(DoubleTapTimeoutMillis + 50L)
        compose.waitForIdle()
        assertEquals(1, counts.doubleTap)
        assertEquals(0, counts.tap)
    }

    @Test
    fun `单击在双击窗口后正常触发`() {
        val counts = mount()
        compose.onNodeWithTag("pill").performTouchInput {
            down(center)
            advanceEventTime(50L)
            up()
        }
        compose.mainClock.advanceTimeBy(DoubleTapTimeoutMillis + 50L)
        compose.waitForIdle()
        assertEquals(1, counts.tap)
        assertEquals(0, counts.doubleTap)
    }

    @Test
    fun `长按到达阈值触发开始并在松手时触发结束`() {
        val counts = mount()
        compose.onNodeWithTag("pill").performTouchInput {
            down(center)
        }
        compose.mainClock.advanceTimeBy(LongPressTimeoutMillis + 40L)
        compose.waitForIdle()
        assertEquals(1, counts.longPress)
        assertEquals(0, counts.longPressEnd)

        compose.onNodeWithTag("pill").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(1, counts.longPressEnd)
        assertEquals(0, counts.tap)
        assertEquals(0, counts.doubleTap)
    }
}
