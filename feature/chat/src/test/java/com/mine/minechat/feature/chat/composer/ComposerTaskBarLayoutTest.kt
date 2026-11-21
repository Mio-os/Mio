package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerTaskBarLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun queueOnly() = replay(withGoal = false)

    @Test fun queueAndGoal() = replay(withGoal = true)

    private fun replay(withGoal: Boolean) {
        var selection by mutableStateOf<String?>(null)
        var height = -1
        var inputTop = Float.NaN
        val tasks = buildList {
            add(TaskItem("queue", "待发送 4") {
                repeat(4) { index -> Text("待发 ${index + 1}", Modifier.height(42.dp)) }
            })
            if (withGoal) add(TaskItem("goal", "目标") { Text("正在整理文件") })
        }
        compose.setContent {
            MineChatTheme {
                Box(Modifier.fillMaxSize().background(Color.Magenta), contentAlignment = Alignment.BottomStart) {
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.fillMaxWidth().onGloballyPositioned { height = it.size.height }) {
                            ComposerTaskBarContent("fixture", tasks, selection) { selection = it }
                        }
                        Box(Modifier.fillMaxWidth().height(48.dp)
                            .onGloballyPositioned { inputTop = it.positionInRoot().y })
                    }
                }
            }
        }
        compose.waitForIdle()
        val collapsed = height
        val originalInputTop = inputTop
        assertTrue(collapsed > 0 && originalInputTop.isFinite())
        val restingBottom = if (withGoal) null else readSurfaceBottom(inputTop).also {
            assertTrue("card bottom was not drawn", it >= 0)
            assertEquals(12f, originalInputTop - it - 1, 2f)
        }
        compose.mainClock.autoAdvance = false
        try {
            val drawnBottom = mutableListOf<Int>()
            val opening = frames(collapsed, change = { selection = "queue" }) {
                if (!withGoal) drawnBottom += readSurfaceBottom(inputTop)
                height
            }
            assertTrue("expand height: $opening", opening.last() > collapsed)
            val openingEdge = drawnBottom.toList()
            drawnBottom.clear()
            val closing = frames(opening.last(), change = { selection = null }) {
                if (!withGoal) drawnBottom += readSurfaceBottom(inputTop)
                height
            }
            if (restingBottom != null) {
                assertEdgePinned("expand", restingBottom, openingEdge)
                assertEdgePinned("collapse", restingBottom, drawnBottom)
            }
            assertMonotone(opening, growing = true)
            assertMonotone(closing, growing = false)
            assertEquals(collapsed, closing.last())
            assertEquals(originalInputTop, inputTop, 1f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun readSurfaceBottom(inputTop: Float): Int {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        // Sample the flat part of the card edge, away from its round corners and text.
        return (inputTop.toInt() - 1 downTo 0).firstOrNull { pixels[60, it].green > .25f } ?: -1
    }

    private fun assertEdgePinned(label: String, expected: Int, edges: List<Int>) {
        assertTrue("$label edge expected $expected, frames $edges", edges.all { abs(it - expected) <= 3 })
    }

    private fun frames(first: Int, change: () -> Unit, height: () -> Int): List<Int> = buildList {
        add(first)
        compose.runOnIdle(change)
        repeat(42) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            add(height())
        }
    }

    private fun assertMonotone(heights: List<Int>, growing: Boolean) {
        val deltas = heights.zipWithNext { previous, next -> next - previous }
        assertTrue("height sequence $heights", deltas.all {
            if (growing) it in -1..20 else it in -20..1
        })
    }
}
